"""The reviewer: a separate agent that reads the Java code of a local clone and suggests changes. It never edits.

Two passes over the Java files that changed since its last review (all of them the first time):

1. static rules — the traps that already cost time in the source project, found by pattern, free and repeatable
   (each rule says why it exists);
2. the model — one file (or a slice of a long one) per call, with the project's rules as context; every finding it
   returns is checked before it is kept: the file and the line must exist, and the quoted code must be on that line
   (a model that invents a line is dropped, not reported).

Findings are fingerprinted (file, rule, the code on the line), so a finding is reported once and stays "open" until
the code it points at is gone. `--every H` makes it a monitor: a round with no change in the repository (HEAD and the
working tree) costs nothing. State and reports live outside the repository (`agent/runs/_review/<repo>/`), so the
clone stays clean.
"""
import datetime
import hashlib
import json
import os
import re
import subprocess

from .java_source import blank_comments
from .llm import json_items

# ------------------------------------------------------------------ static rules

MAIN_ONLY = 'main'      # library code only (src/main, not examples' own programs)
ALL = 'all'


class Rule:
    def __init__(self, rid, severity, pattern, why, fix, scope=ALL, skip_examples=False):
        self.id, self.severity, self.re, self.why, self.fix = rid, severity, re.compile(pattern, re.M), why, fix
        self.scope, self.skip_examples = scope, skip_examples


RULES = [
    Rule('locale-case', 'high', r'\.to(Lower|Upper)Case\(\s*\)',
         'case without a locale follows the machine: under tr-TR "Ignoruj" became "ıgnoruj" and a Polish report '
         'turned into a foreign document', 'toLowerCase(Locale.ROOT) / toUpperCase(Locale.ROOT)'),
    # only the conversions Formatter localizes (%d, %f, %e, %g; not %x, %s)
    Rule('locale-format', 'medium', r'String\.format\(\s*"[^"]*%[-#+ 0,(]*\d*(\.\d+)?[dfeEgG]',
         'a number formatted with the machine locale writes "0,5" on a Polish system: reports and files stop '
         'comparing', 'String.format(Locale.ROOT, ...)'),
    Rule('parallel-order', 'high', r'\.parallel(Stream)?\(\).*\.(sorted|findFirst|forEachOrdered)\(|'
                                   r'\.(sorted|findFirst)\(.*\.parallel\(\)',
         'a tie in a parallel stream is broken by the split tree, i.e. by the number of cores: rank() answered '
         'differently on 1 and 8 threads', 'break ties with an explicit key, or sort sequentially'),
    Rule('empty-catch', 'high', r'catch\s*\([^)]*\)\s*\{\s*\}',
         'a swallowed exception makes a missing resource look like an empty one (fail closed: a stage that cannot '
         'read its file must stop creation); a catch that says why in a comment is not reported',
         'rethrow, or handle and say why in a comment that a reader can check'),
    Rule('print-stacktrace', 'medium', r'\.printStackTrace\(\)',
         'a library writes nothing to the console: the caller decides how errors are logged', 'throw or log',
         scope=MAIN_ONLY, skip_examples=True),
    Rule('console', 'low', r'System\.(out|err)\.print',
         'a library writes nothing to the console', 'return the value or log it', scope=MAIN_ONLY,
         skip_examples=True),
    Rule('system-exit', 'high', r'System\.exit\(',
         'a library must not end the caller\'s JVM', 'throw an exception', scope=MAIN_ONLY, skip_examples=True),
    Rule('unseeded-random', 'medium', r'new\s+(java\.util\.)?Random\(\s*\)',
         'detectors and caches must come out the same on every run: an unseeded generator breaks the byte-for-byte '
         'cache and the golden files', 'new Random(seed) from the configuration', scope=MAIN_ONLY),
    Rule('static-mutable', 'high',
         r'^[ \t]*(private|protected|public)?[ \t]*static[ \t]+(?!final)[\w<>,\s?\[\]]+\s+\w+\s*(=|;)',
         'a mutable static is shared by every instance: a second Malagasy classifier with another configuration got '
         'the first one\'s cached verdicts', 'an instance field, or final and immutable', scope=MAIN_ONLY,
         skip_examples=True),
    # new String(char[]) is not a charset question (the type is not visible to a pattern), so only the calls that
    # always take the machine's charset
    Rule('default-charset', 'medium', r'\.getBytes\(\s*\)|Charset\.defaultCharset\(\)|'
                                      r'new\s+(FileReader|FileWriter|InputStreamReader)\(\s*[^,()]+\)',
         'text read or written with the machine charset differs between Windows and Linux',
         'StandardCharsets.UTF_8'),
]


def java_files(root):
    out = []
    for d, dirs, files in os.walk(root):
        dirs[:] = [x for x in dirs if x not in ('target', 'runs', '.git', 'node_modules', 'lib-release', 'build')]
        out += [os.path.join(d, f) for f in files if f.endswith('.java')]
    return sorted(out)


def kind_of(rel):
    rel = rel.replace('\\', '/')
    if '/src/test/' in rel:
        return 'test'
    if rel.startswith('examples/') or '/examples/' in rel or '/bin/' in rel:
        return 'example'
    return 'main'


def static_findings(root, rel):
    path = os.path.join(root, rel)
    with open(path, encoding='utf-8', errors='replace') as f:
        src = f.read()
    lines = src.splitlines()
    code = blank_comments(src)  # a rule must not fire on prose; strings stay (the format rule reads them)
    kind = kind_of(rel)
    out = []
    for r in RULES:
        if r.scope == MAIN_ONLY and kind == 'test':
            continue
        if r.skip_examples and kind == 'example':
            continue
        for m in r.re.finditer(code if r.id != 'empty-catch' else src):
            line = code.count('\n', 0, m.start()) + 1
            text = lines[line - 1].strip() if line <= len(lines) else ''
            if r.id == 'static-mutable' and re.search(r'\b(class|interface|enum|record)\b|\(', text.split('=')[0]):
                continue  # a nested type or a method (a parenthesis before any '='), not a field
            # in a test the same pattern matters less (it checks, it does not ship): reported as low
            sev = 'low' if kind == 'test' else r.severity
            out.append(finding(rel, line, 'rule:' + r.id, sev, r.why, r.fix, text, source='rule'))
    return out


def finding(rel, line, rule, severity, why, fix, text, source):
    fp = hashlib.sha256(('%s|%s|%s' % (rel.replace('\\', '/'), rule, ' '.join(text.split()))).encode('utf-8'))
    return {'file': rel.replace('\\', '/'), 'line': line, 'rule': rule, 'severity': severity, 'why': why,
            'fix': fix, 'code': text[:200], 'source': source, 'id': fp.hexdigest()[:12]}


# ------------------------------------------------------------------ the model

REVIEW_PROMPT = """You review Java code of a library (a word and document classifier). Find real defects and risks,
not style: correctness, thread safety, determinism (results must be identical on every run and machine), resource
handling, error handling (fail closed: a missing or bad input must stop with an exception, never be ignored),
performance in hot paths, API misuse, unclear contracts. Skip anything a formatter or a linter would say.

Rules of this project (follow them, do not report code that obeys them):
{rules}

File `{path}` (lines {first}-{last}; each line starts with its number):
{code}

Answer with ONE JSON list, at most {limit} items, the most important first; [] when nothing is worth a change:
[{{"line": <number>, "quote": "<the exact code on that line, 10-80 characters>", "severity": "high|medium|low",
  "category": "correctness|concurrency|determinism|resources|errors|performance|api|clarity",
  "finding": "<what is wrong and when it shows, one or two sentences>",
  "suggestion": "<the change, concretely; code if short>"}}]"""

DEFAULT_RULES = """- Case and number formatting only with Locale.ROOT.
- No mutable static state that depends on a configuration (two instances with different settings must not share
  it). A process-wide cache of immutable data keyed by everything that determines it (dataset, matcher,
  parameters) is allowed and deliberate.
- A method documented as lenient (an optional resource) may return an empty result; a stage that is switched on
  must fail at creation when its resource is missing or empty.
- Iteration order of Set.of / Map.of / HashMap must never decide a result; ties are broken by an explicit key.
- A configured stage whose resource is missing or empty fails at creation (fail closed), never at the first word.
- Hot paths (per word / per character) avoid allocation, boxing and regex where a table or a loop does.
- Text is UTF-8 explicitly."""


VERIFY_PROMPT = """A reviewer reported these findings on `{path}`. Check each one against the WHOLE file below and
the project's rules. Reject a finding when the code already handles it (elsewhere in the file, or the called method
does), when it describes intended and documented behaviour, when it is speculative ("could", "if someone") with no
input that triggers it, or when it is style. Confirm it only when you can name the input or situation that goes
wrong.

Rules of this project:
{rules}

Findings:
{findings}

File (each line starts with its number):
{code}

Answer with ONE JSON list, one item per finding: [{{"n": <finding number>, "verdict": "confirmed|rejected",
"reason": "<one sentence>"}}]"""


def verify(llm, root, rel, found, rules_text, max_lines=1500):
    """A second look at the model's high and medium findings, with the whole file: returns (kept, rejected).
    In the first review of the library about half of the high findings were wrong on a spot check (a check the
    called method already does; a deliberate, keyed cache)."""
    todo = [f for f in found if f['source'] == 'model' and f['severity'] in ('high', 'medium')
            and f['line'] <= max_lines]  # what the model cannot see it cannot reject
    if not todo:
        return found, []
    with open(os.path.join(root, rel), encoding='utf-8', errors='replace') as fh:
        lines = fh.read().splitlines()[:max_lines]
    listing = '\n'.join('%d. line %d (%s): %s Suggested: %s' % (i + 1, f['line'], f['severity'], f['why'], f['fix'])
                        for i, f in enumerate(todo))
    raw = llm.ask(VERIFY_PROMPT.format(path=rel, rules=rules_text, findings=listing, code=numbered(lines, 1)),
                  'review-verify:%s' % rel, max_tokens=2500, temperature=0.0)
    reasons = {}
    for v in json_items(raw):
        if isinstance(v, dict) and str(v.get('verdict', '')).lower().startswith('rej'):
            try:
                reasons[int(v.get('n'))] = str(v.get('reason', ''))[:400]
            except (TypeError, ValueError):
                pass
    rejected = [dict(f, reason=reasons[i + 1]) for i, f in enumerate(todo) if i + 1 in reasons]
    gone = {id(f) for i, f in enumerate(todo) if i + 1 in reasons}  # not by fingerprint: two findings may share a line
    return [f for f in found if id(f) not in gone], rejected


def numbered(lines, first):
    return '\n'.join('%d: %s' % (first + i, line) for i, line in enumerate(lines))


def model_findings(llm, root, rel, rules_text, chunk=350, limit=6):
    """Model findings for one file, checked: the line must exist and the quote must be on it (or one line away)."""
    with open(os.path.join(root, rel), encoding='utf-8', errors='replace') as f:
        lines = f.read().splitlines()
    out = []
    dropped = 0
    for start in range(0, max(len(lines), 1), chunk):
        part = lines[start:start + chunk]
        if not ''.join(part).strip():
            continue
        raw = llm.ask(REVIEW_PROMPT.format(rules=rules_text, path=rel, first=start + 1, last=start + len(part),
                                           code=numbered(part, start + 1), limit=limit),
                      'review:%s:%d' % (rel, start), max_tokens=3000, temperature=0.2)
        for it in json_items(raw):
            line = located(lines, it) if isinstance(it, dict) else None
            if line is None:
                dropped += 1
                continue
            sev = it.get('severity') if it.get('severity') in ('high', 'medium', 'low') else 'low'
            out.append(finding(rel, line, 'model:' + str(it.get('category', 'other'))[:20], sev,
                               str(it.get('finding', ''))[:600], str(it.get('suggestion', ''))[:900],
                               lines[line - 1].strip(), source='model'))
    return out, dropped


def located(lines, item):
    """The line a model finding points at, or None when it points at nothing: the quote must be on the line it
    names or on a neighbour (models miscount by one)."""
    try:
        n = int(item.get('line'))
    except (TypeError, ValueError):
        return None
    quote = ' '.join(str(item.get('quote', '')).split())
    if not quote or len(quote) < 4:
        return None
    for k in (n, n - 1, n + 1, n - 2, n + 2):
        if 1 <= k <= len(lines) and quote in ' '.join(lines[k - 1].split()):
            return k
    return None


# ------------------------------------------------------------------ the repository and the state

def git(root, *args):
    p = subprocess.run(['git', '-C', root] + list(args), capture_output=True, text=True, encoding='utf-8',
                       errors='replace')
    return p.stdout.strip() if p.returncode == 0 else None


def repo_version(root, files):
    """HEAD plus the content of the Java files: changes when a commit lands or a file is edited."""
    h = hashlib.sha256((git(root, 'rev-parse', 'HEAD') or 'no-git').encode())
    for rel in files:
        with open(os.path.join(root, rel), 'rb') as f:
            h.update(rel.encode('utf-8') + hashlib.sha256(f.read()).digest())
    return h.hexdigest()[:16]


def file_hashes(root, files):
    out = {}
    for rel in files:
        with open(os.path.join(root, rel), 'rb') as f:
            out[rel] = hashlib.sha256(f.read()).hexdigest()[:16]
    return out


class Reviewer:

    def __init__(self, root, state_dir, llm=None, rules_text=DEFAULT_RULES, max_files=None, model=True, log=print):
        self.root, self.dir, self.llm, self.rules_text = os.path.abspath(root), state_dir, llm, rules_text
        self.max_files, self.use_model, self.log = max_files, model and llm is not None, log
        os.makedirs(state_dir, exist_ok=True)
        self.state_path = os.path.join(state_dir, 'state.json')
        self.state = json.load(open(self.state_path, encoding='utf-8')) if os.path.exists(self.state_path) else \
            {'version': None, 'files': {}, 'findings': {}, 'rounds': []}

    def round(self, now=None):
        """One review round; returns its summary (new findings, open findings, cost)."""
        files = [os.path.relpath(p, self.root).replace('\\', '/') for p in java_files(self.root)]
        version = repo_version(self.root, files)
        if version == self.state['version']:
            return {'changed': 0, 'new': [], 'skipped': 'no change since the last review'}
        hashes = file_hashes(self.root, files)
        changed = [f for f in files if self.state['files'].get(f) != hashes[f]]
        # main code first (that is what users run), then examples, tests last; the cap keeps a first run affordable
        order = {'main': 0, 'example': 1, 'test': 2}
        changed.sort(key=lambda f: (order[kind_of(f)], f))
        todo = changed[:self.max_files] if self.max_files else changed
        new, dropped, rejected = [], 0, 0
        stamp = (now or datetime.datetime.now()).isoformat(timespec='seconds')
        for rel in todo:
            found, rej = static_findings(self.root, rel), []
            if self.use_model and kind_of(rel) != 'test':
                mf, d = model_findings(self.llm, self.root, rel, self.rules_text)
                mf, rej = verify(self.llm, self.root, rel, mf, self.rules_text) if mf else (mf, [])
                found += mf
                dropped += d
                rejected += len(rej)
            seen_now = {fnd['id']: fnd for fnd in found}
            # a finding of this file that was not found again is closed (its code changed or went away)
            for fid, old in self.state['findings'].items():
                if old['file'] == rel and fid not in seen_now and old['status'] == 'open':
                    old['status'] = 'closed'
                    old['closed'] = stamp
            for fid, fnd in seen_now.items():
                old = self.state['findings'].get(fid)
                if old is not None and old['status'] == 'open':
                    old['line'] = fnd['line']  # the code may have moved
                    continue
                # never seen, or closed / rejected before and found again
                self.state['findings'][fid] = dict(fnd, status='open', found=stamp)
                new.append(self.state['findings'][fid])
            for fnd in rej:  # kept with the reason: a second look can be wrong too, and a human should see it
                if fnd['id'] not in seen_now:
                    self.state['findings'][fnd['id']] = dict(fnd, status='rejected', found=stamp)
            self.state['files'][rel] = hashes[rel]  # reviewed at this content
            self.save()  # file by file: an interrupted round loses at most the file it was on
        for f in list(self.state['files']):
            if f not in hashes:  # a deleted file: its findings go
                del self.state['files'][f]
                for fnd in self.state['findings'].values():
                    if fnd['file'] == f and fnd['status'] == 'open':
                        fnd['status'] = 'closed'
        complete = len(todo) == len(changed)
        self.state['version'] = version if complete else None  # an unfinished first run continues next round
        summary = {'at': (now or datetime.datetime.now()).isoformat(timespec='seconds'),
                   'head': git(self.root, 'rev-parse', '--short', 'HEAD'), 'changed': len(changed),
                   'reviewed': len(todo), 'new': len(new), 'dropped_unverified': dropped, 'rejected_on_verify': rejected,
                   'open': sum(1 for x in self.state['findings'].values() if x['status'] == 'open')}
        self.state['rounds'].append(summary)
        self.save()
        self.write_report()
        return dict(summary, new=new)

    def save(self):
        with open(self.state_path + '.tmp', 'w', encoding='utf-8') as f:
            json.dump(self.state, f, ensure_ascii=False, indent=1)
        os.replace(self.state_path + '.tmp', self.state_path)

    def write_report(self):
        opened = [x for x in self.state['findings'].values() if x['status'] == 'open']
        sev = {'high': 0, 'medium': 1, 'low': 2}
        opened.sort(key=lambda x: (sev[x['severity']], x['source'] != 'rule', x['file'], x['line']))
        L = ['# Code review: %s' % os.path.basename(self.root), '',
             'Open findings of the reviewer agent (rules = known traps of this project, model = checked against the '
             'code: the quoted line exists). Nothing here was changed in the code; a finding closes when the code it '
             'points at changes.', '',
             '| round | HEAD | files changed / reviewed | new | open | model: not on the quoted line | model: rejected '
             'on the second look |',
             '|---|---|---|---|---|---|---|']
        for r in self.state['rounds'][-10:]:
            L.append('| %s | %s | %s / %s | %s | %s | %s | %s |' % (
                r['at'], r.get('head'), r['changed'], r['reviewed'], r['new'], r['open'], r['dropped_unverified'],
                r.get('rejected_on_verify', '-')))
        L += ['', '## Open (%d)' % len(opened), '']
        for x in opened:
            L += ['### [%s] %s:%d — %s' % (x['severity'], x['file'], x['line'], x['rule']), '',
                  '`%s`' % x['code'].replace('`', "'"), '', '- why: ' + x['why'], '- suggestion: ' + x['fix'], '']
        rejected = sorted((x for x in self.state['findings'].values() if x['status'] == 'rejected'),
                          key=lambda x: (sev[x['severity']], x['file'], x['line']))
        if rejected:
            L += ['## Rejected on the second look (%d)' % len(rejected), '',
                  'The model withdrew these after reading the whole file. It can be wrong; the reason is its own.', '']
            L += ['- [%s] %s:%d — %s **Rejected:** %s' % (x['severity'], x['file'], x['line'], x['why'],
                                                         x.get('reason') or '(no reason given)') for x in rejected]
            L.append('')
        with open(os.path.join(self.dir, 'REVIEW.md.tmp'), 'w', encoding='utf-8', newline='\n') as f:
            f.write('\n'.join(L))
        os.replace(os.path.join(self.dir, 'REVIEW.md.tmp'), os.path.join(self.dir, 'REVIEW.md'))
