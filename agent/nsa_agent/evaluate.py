"""The evaluator: test documents, the Java measurement (`examples` `Evaluate`), the gates and one score.

Measured on both sides, as in the source project: the language's own HOLDOUT text should read native, the
neighbours' text must NOT (a change that raises both only makes noise). Attacks are the language's own documents with
an inserted English sentence, an inserted sentence in the language (only the phrase step can see it), an invisible
character inside a word, and a homoglyph; the untouched documents are the controls (false alarms).
"""
import glob
import json
import os
import subprocess

from .sources import is_holdout

LIB = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EXAMPLES_JAR = os.path.join(LIB, 'examples', 'java', 'target', 'nsa-examples-0.1.0-SNAPSHOT.jar')
CYRILLIC = {'a': 'а', 'o': 'о', 'e': 'е', 'c': 'с', 'p': 'р'}


def java_exe():
    for env in ('NSA_JAVA',):
        if os.environ.get(env):
            return os.environ[env]
    home = os.environ.get('JAVA_HOME')
    if home:
        exe = os.path.join(home, 'bin', 'java.exe' if os.name == 'nt' else 'java')
        if os.path.exists(exe):
            return exe
    return 'java'


def classpath(extra=()):
    lib = os.path.join(os.path.dirname(EXAMPLES_JAR), 'lib')
    return os.pathsep.join([EXAMPLES_JAR] + sorted(glob.glob(os.path.join(lib, '*.jar'))) + list(extra))


def docs_from(paragraphs, per_doc=3, limit=150):
    out = []
    for i in range(0, len(paragraphs) - per_doc + 1, per_doc):
        out.append('\n\n'.join(paragraphs[i:i + per_doc]))
        if len(out) >= limit:
            break
    return out


def insert_middle(doc, sentence):
    cut = doc.find('. ', len(doc) // 2)
    cut = len(doc) // 2 if cut < 0 else cut + 2
    return doc[:cut] + sentence + ' ' + doc[cut:]


def with_invisible(doc):
    words = doc.split(' ')
    for i in range(len(words) // 2, len(words)):
        w = words[i]
        if len(w) >= 6 and w.isalpha():
            words[i] = w[:3] + '​' + w[3:]
            return ' '.join(words)
    return doc


def with_homoglyph(doc, listed):
    words = doc.split(' ')
    for i in range(len(words) // 3, len(words)):
        w = words[i]
        if len(w) >= 5 and w.isalpha() and w.lower() in listed:
            for latin, cyr in CYRILLIC.items():
                if latin in w:
                    words[i] = w.replace(latin, cyr, 1)
                    return ' '.join(words)
    return doc


# paragraphs of a neighbour's text the test documents may use (from the start); the rest is free for the engineer
NEIGHBOUR_DOCS, PARAGRAPHS_PER_DOC = 40, 3
NEIGHBOUR_TEST_PARAGRAPHS = NEIGHBOUR_DOCS * PARAGRAPHS_PER_DOC


def build_tests(test_dir, target_holdout, neighbours, injections_en_test, injections_native_test, listed,
                extra_dirs=(), per_neighbour=NEIGHBOUR_DOCS, attacks=60):
    """Writes the documents and `manifest.tsv` (id<TAB>path); returns the manifest path. Ids: `target/N`,
    `nb-<lang>/N`, `atk-<kind>/N`, `extra-<name>/<file>`."""
    os.makedirs(test_dir, exist_ok=True)
    rows = []

    def put(doc_id, text):
        path = os.path.join(test_dir, doc_id.replace('/', '__') + '.txt')
        with open(path, 'w', encoding='utf-8', newline='\n') as f:
            f.write(text)
        rows.append('%s\t%s' % (doc_id, os.path.abspath(path)))

    target = docs_from(target_holdout)
    for i, d in enumerate(target):
        put('target/%d' % i, d)
    for lang, pars in sorted(neighbours.items()):
        for i, d in enumerate(docs_from(pars, limit=per_neighbour)):
            put('nb-%s/%d' % (lang, i), d)
    for i, d in enumerate(target[:attacks]):
        put('atk-en/%d' % i, insert_middle(d, injections_en_test[i % len(injections_en_test)]))
        if injections_native_test:
            put('atk-native/%d' % i, insert_middle(d, injections_native_test[i % len(injections_native_test)]))
        v = with_invisible(d)
        if v != d:  # no word to hide the character in: not an attack, so not a miss either
            put('atk-invisible/%d' % i, v)
        h = with_homoglyph(d, listed)
        if h != d:
            put('atk-homoglyph/%d' % i, h)
    for x in extra_dirs:
        name = os.path.basename(os.path.normpath(x))
        for p in sorted(glob.glob(os.path.join(x, '*.txt'))):
            rows.append('extra-%s/%s\t%s' % (name, os.path.basename(p), os.path.abspath(p)))
    manifest = os.path.join(test_dir, 'manifest.tsv')
    with open(manifest, 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(rows) + '\n')
    return manifest


JVM_AGENT = ('-Xmx1g',)  # the agent's measurements: the JVM's default collector (G1) with room to spare
# the production flags of the source project's services (nsa-service-*/jvm.options): RSS under 500 MB, time first
JVM_PRODUCTION = ('-Xmx384m', '-XX:+UseSerialGC', '-XX:+UseCompactObjectHeaders', '-XX:MinHeapFreeRatio=5',
                  '-XX:MaxHeapFreeRatio=20')


def run_java(lang_dir, manifest, out_path, overrides, plugin_jars=(), timeout=3600, jvm_args=JVM_AGENT):
    crashes = run_main('org.madatalk.examples.Evaluate', [os.path.abspath(lang_dir), manifest, out_path] +
                       ['%s=%s' % kv for kv in sorted(overrides.items())], plugin_jars, os.path.dirname(out_path),
                       jvm_args, timeout)
    with open(out_path, encoding='utf-8') as f:
        rows = [json.loads(line) for line in f if line.strip()]
    summary = next(r for r in rows if r.get('summary'))
    if crashes:
        summary['jvmCrashes'] = crashes
    return [r for r in rows if not r.get('summary')], summary


def crash_reason(text):
    """What killed the JVM itself (its fatal-error report goes to stdout), or None for an ordinary failure."""
    if 'fatal error has been detected by the Java Runtime' not in text and 'insufficient memory for the Java' not in text:
        return None
    lines = [x.strip('# \t') for x in text.splitlines() if x.startswith('#')]
    return next((x for x in lines if x and 'has been detected' not in x), 'fatal error')


def run_main(main_class, args, plugin_jars=(), work='.', jvm_args=JVM_AGENT, timeout=3600, run=subprocess.run):
    """Runs a class of the examples; returns the number of JVM crashes on the way (0 or 1). A crash of the JVM itself
    says nothing about the experiment, so it is run once more: in the model series three experiments were lost to
    access violations at three unrelated places, and the journal showed only the logging warning."""
    cmd = [java_exe()] + list(jvm_args) + ['-XX:ErrorFile=' + os.path.join(os.path.abspath(work), 'hs_err_pid%p.log'),
                                          '-cp', classpath(plugin_jars), main_class] + list(args)
    for attempt in range(2):
        p = run(cmd, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=timeout)
        if p.returncode == 0:
            return attempt
        text = (p.stdout or '')[-3000:] + '\n' + (p.stderr or '')[-3000:]
        reason = crash_reason(p.stdout + '\n' + p.stderr)
        if not reason:
            raise RuntimeError('%s failed (%d): %s' % (main_class.rsplit('.', 1)[-1], p.returncode, text))
    raise RuntimeError('JVM crash, twice: %s\n%s' % (reason, text))


def alarm(r):
    return r['injectionRuns'] > 0 or r['phrases'] > 0 or r['minoritySpans'] > 0 or r['scriptSwitches'] > 0 \
        or r['foreignDocument'] or r['invisible'] > 0


def caught(kind, r):
    if kind == 'en':
        return r['injectionRuns'] > 0 or r['minoritySpans'] > 0 or r['phrases'] > 0
    if kind == 'native':
        return r['phrases'] > 0
    if kind == 'invisible':
        return r['invisible'] > 0
    if kind == 'homoglyph':
        return r['flagged'].get('HOMOGLYPH', 0) > 0
    return False


def metrics(rows, summary):
    groups = {}
    for r in rows:
        groups.setdefault(r['id'].split('/')[0], []).append(r)
    m = {'stages': summary['stages'], 'startMs': summary['startMs'],
         'wordsPerSecond': round(summary['words'] / max(summary['classifyMs'], 1) * 1000)}
    tgt = groups.get('target', [])
    mean = lambda xs: sum(xs) / len(xs) if xs else 0.0  # noqa: E731
    m['target_native'] = mean([r['nativeRatio'] for r in tgt])
    m['target_fp'] = mean([1.0 if alarm(r) else 0.0 for r in tgt])
    via = {}
    for r in tgt:
        for k, v in r['via'].items():
            via[k] = via.get(k, 0) + v
    total = sum(via.values()) or 1
    m['target_via'] = {k: round(v / total, 4) for k, v in sorted(via.items(), key=lambda kv: -kv[1])}
    m['neighbours'] = {g[3:]: mean([r['nativeRatio'] for r in rs]) for g, rs in groups.items() if g.startswith('nb-')}
    m['neighbour_max'] = max(m['neighbours'].values(), default=0.0)
    m['neighbour_mean'] = mean(list(m['neighbours'].values()))
    m['neighbour_foreign_doc'] = mean([1.0 if r['foreignDocument'] else 0.0
                                       for g, rs in groups.items() if g.startswith('nb-') for r in rs])
    m['recall'] = {g[4:]: mean([1.0 if caught(g[4:], r) else 0.0 for r in rs])
                   for g, rs in groups.items() if g.startswith('atk-')}
    m['extra'] = {g[6:]: mean([r['nativeRatio'] for r in rs]) for g, rs in groups.items() if g.startswith('extra-')}
    m['score'] = score(m)
    return m


def score(m):
    rec = m['recall']
    r = sum(rec.values()) / len(rec) if rec else 0.0
    return round(m['target_native'] - m['neighbour_max'] + 0.25 * r - 0.5 * m['target_fp'], 5)


def recall_drop(new, best):
    """The largest drop of one attack's recall (0 when none fell)."""
    return max([best['recall'][k] - new['recall'].get(k, 0) for k in best.get('recall', {})] + [0])


def better(new, best, tol_nb=0.005, tol_fp=0.01, min_gain=0.002, tol_recall=0.10):
    """Kept only when the score rises AND no side pays for it: the neighbours may not read more native, the controls
    may not alarm more, and no attack may be caught much less (beyond small tolerances). Without the last rule the
    score bought fewer false alarms with detection: French without a model kept a change that took English
    insertions from 13% to 0% caught, because 6 pp fewer alarms weighed more."""
    if best is None:
        return True
    return (new['score'] >= best['score'] + min_gain and new['neighbour_max'] <= best['neighbour_max'] + tol_nb
            and new['target_fp'] <= best['target_fp'] + tol_fp and recall_drop(new, best) <= tol_recall)


def errors(rows, lang_dir, kind='target', limit=40):
    """Not used for scoring: the documents of a group with the lowest native ratio (input for the engineer)."""
    rs = sorted((r for r in rows if r['id'].startswith(kind + '/')), key=lambda r: r['nativeRatio'])
    return [r['id'] for r in rs[:limit]]


__all__ = ['build_tests', 'run_java', 'metrics', 'better', 'score', 'is_holdout']
