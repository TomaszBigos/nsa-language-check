"""The chronicler: what the run did, for the next run and for an article.

- `state.json`: steps done and their outputs (a run resumes where it stopped);
- `events.jsonl`: every step and experiment with time, tokens and cost;
- `JOURNAL.md`: the readable story (language facts, data, experiments, results, cost), rewritten after each step;
- `QUESTIONS.md` / `answers.json`: decisions for a human. The agent never waits: it takes the default, writes the
  question down, and a later run reads the answer.
"""
import datetime
import json
import os
import time


def error_line(error):
    """The line that says why: the deepest Java `Caused by:`, else the first exception line, else the first line
    (the first line of a failed Java run is a logging warning — Turkish run: a generated step put one ending twice
    into `Set.of` and the journal showed only "SLF4J(W): No SLF4J providers were found")."""
    lines = [x.strip() for x in str(error).splitlines() if x.strip()]
    if lines and lines[0].startswith('JVM crash'):
        return lines[0]
    caused = [x for x in lines if x.startswith('Caused by:')]
    if caused:
        return caused[-1][len('Caused by:'):].strip()
    exc = [x for x in lines if ('Exception' in x or 'Error' in x) and not x.startswith('at ')]
    return (exc or [x for x in lines if 'SLF4J' not in x] or lines or ['?'])[0]


def step_of(row):
    """The step an experiment came from (rows written before it was recorded: told by the name)."""
    if row.get('step'):
        return row['step']
    name = row.get('name', '')
    if name == 'baseline':
        return 'baseline'
    if name.startswith('advisor:'):
        return 'advise'
    if name.startswith('agent-'):
        return 'codegen'
    return 'tune'


class Journal:

    def __init__(self, run_dir, ledger):
        self.dir, self.ledger = run_dir, ledger
        os.makedirs(run_dir, exist_ok=True)
        self.state_path = os.path.join(run_dir, 'state.json')
        self.state = json.load(open(self.state_path, encoding='utf-8')) if os.path.exists(self.state_path) else \
            {'steps': {}, 'experiments': [], 'questions': [], 'facts': {}, 'best': None}
        ans = os.path.join(run_dir, 'answers.json')
        self.answers = json.load(open(ans, encoding='utf-8')) if os.path.exists(ans) else {}

    # ------------------------------------------------------------ state

    def save(self):
        with open(self.state_path + '.tmp', 'w', encoding='utf-8') as f:
            json.dump(self.state, f, ensure_ascii=False, indent=1)
        os.replace(self.state_path + '.tmp', self.state_path)
        self.write_markdown()

    def done(self, step):
        return step in self.state['steps']

    def event(self, kind, **data):
        calls, pt, ct, cost = self.ledger.tokens()
        e = {'at': datetime.datetime.now().isoformat(timespec='seconds'), 'kind': kind,
             'llmCalls': calls, 'promptTokens': pt, 'completionTokens': ct, 'costUsd': round(cost, 5)}
        e.update(data)
        with open(os.path.join(self.dir, 'events.jsonl'), 'a', encoding='utf-8') as f:
            f.write(json.dumps(e, ensure_ascii=False) + '\n')
        return e

    def step(self, name, role):
        """Context manager: times a step, records tokens and cost spent in it."""
        journal = self

        class _Step:
            def __enter__(self):
                journal.current = name
                self.t0 = time.time()
                self.tok0 = journal.ledger.tokens()
                self.out = {}
                return self

            def __exit__(self, et, ev, tb):
                tok = journal.ledger.tokens()
                rec = {'role': role, 'seconds': round(time.time() - self.t0, 1),
                       'llmCalls': tok[0] - self.tok0[0], 'promptTokens': tok[1] - self.tok0[1],
                       'completionTokens': tok[2] - self.tok0[2], 'costUsd': round(tok[3] - self.tok0[3], 5),
                       'ok': et is None, 'out': self.out}
                if et is not None:
                    rec['error'] = '%s: %s' % (et.__name__, ev)
                    journal.event('step-failed', step=name, **rec)
                else:
                    journal.state['steps'][name] = rec
                    journal.event('step', step=name, **rec)
                journal.save()
                return False
        return _Step()

    # ------------------------------------------------------------ decisions

    def ask(self, key, question, default, options=None):
        """A decision for a human: the answer in answers.json if there is one, else the default (written down)."""
        if key in self.answers:
            return self.answers[key]
        q = {'key': key, 'question': question, 'default': default, 'options': options or []}
        old = [x for x in self.state['questions'] if x['key'] == key]
        if old != [q]:  # a new question, or the default changed (a step re-run on new material)
            self.state['questions'] = [x for x in self.state['questions'] if x['key'] != key] + [q]
            self.save()
        return default

    def failed(self, name, change, error):
        self.state.setdefault('failed', []).append({'name': name, 'step': getattr(self, 'current', None),
                                                    'error': error_line(error)[:200]})
        self.event('experiment-failed', name=name, change=change, error=str(error)[-1500:])
        self.save()

    def reset_from(self, steps, first, measuring_from):
        """Forget `first` and every later step of `steps`. When a measuring step is forgotten, the experiments and
        the best configuration go too: they were measured on the old material."""
        later = steps[steps.index(first):]
        for s in later:
            self.state['steps'].pop(s, None)
        if 'codegen' in later:
            self.state['facts'].pop('codegen', None)
        keep = [e for e in self.state['experiments'] if step_of(e) not in later]
        last = ([e for e in keep if e['kept']] or [None])[-1]
        # the experiments of a forgotten step go (the agent skips a change it has measured, so a kept row would stop
        # the step from running again); the best is the last kept row left — its full metrics are needed, and rows
        # from before they were stored send the run back to the first measuring step
        if steps.index(first) <= steps.index(measuring_from) or (last is not None and 'full' not in last):
            for s in steps[steps.index(measuring_from):]:
                self.state['steps'].pop(s, None)
            keep, last = [], None
            self.state['facts'].pop('measured', None)
            self.state['facts'].pop('codegen', None)
        self.state['experiments'] = keep
        self.state['failed'] = [f for f in self.state.get('failed', []) if keep and step_of(f) not in later]
        self.state['best'] = {'name': last['name'], 'change': last['change'], 'metrics': last['full']} if last else None
        self.event('reset', steps=later, experiments_left=len(keep))
        self.save()

    def fact(self, key, value):
        self.state['facts'][key] = value
        self.save()

    def experiment(self, name, change, m, kept, note=''):
        row = {'name': name, 'step': getattr(self, 'current', None), 'change': change, 'kept': kept, 'note': note,
               'metrics': {k: m[k] for k in ('score', 'target_native', 'neighbour_max', 'target_fp', 'recall',
                                             'wordsPerSecond', 'stages') if k in m}}
        self.state['experiments'].append(dict(row, full=m) if kept else row)
        if kept:
            self.state['best'] = {'name': name, 'change': change, 'metrics': m}
        self.event('experiment', **row)
        self.save()

    # ------------------------------------------------------------ the story

    def write_markdown(self):
        s = self.state
        f = s['facts']
        calls, pt, ct, cost = self.ledger.tokens()
        L = ['# %s: a language pipeline built by the agent' % f.get('name', '?'), '',
             'Run directory: `%s`. Model: `%s`. Calls %d, tokens in %d / out %d, cost $%.4f (limit $%.2f).'
             % (os.path.basename(self.dir), f.get('model', 'none'), calls, pt, ct, cost, self.ledger.limit), '']
        prof = f.get('profile') or {}
        if prof:
            L += ['## The language', '',
                  '- alphabet (corpus + model): `%s`' % prof.get('alphabet', ''),
                  '- letters the corpus uses but the model left out: `%s`' % prof.get('alphabet_corpus_only', ''),
                  '- morphology: %s; neighbours: %s' % (prof.get('morphology', '?'), ', '.join(prof.get('neighbours', []))), '']
            if prof.get('rules'):
                L += ['Rules the model stated (not all checked):', ''] + ['- ' + r for r in prof['rules']] + ['']
        if f.get('measured'):
            L += ['## Measured on the corpus', ''] + ['- %s: %s' % kv for kv in f['measured'].items()] + ['']
        if f.get('data'):
            L += ['## Data', ''] + ['- %s: %s' % kv for kv in f['data'].items()] + ['']
        if s['steps']:
            L += ['## Steps', '', '| step | role | seconds | calls | tokens in / out | cost $ |', '|---|---|---|---|---|---|']
            for name, r in s['steps'].items():
                L.append('| %s | %s | %.0f | %d | %d / %d | %.4f |' % (name, r['role'], r['seconds'], r['llmCalls'],
                                                                      r['promptTokens'], r['completionTokens'], r['costUsd']))
            L.append('')
        if s['experiments']:
            L += ['## Experiments', '',
                  '| # | experiment | change | score | own text native | neighbours max | false alarms | kept |',
                  '|---|---|---|---|---|---|---|---|']
            for i, e in enumerate(s['experiments'], 1):
                m = e['metrics']
                L.append('| %d | %s | `%s` | %.4f | %.1f%% | %.1f%% | %.1f%% | %s |' % (
                    i, e['name'], json.dumps(e['change'], ensure_ascii=False)[:90], m.get('score', 0),
                    100 * m.get('target_native', 0), 100 * m.get('neighbour_max', 0), 100 * m.get('target_fp', 0),
                    'yes' if e['kept'] else 'no' + (' (' + e['note'] + ')' if e['note'] else '')))
            L.append('')
        if s.get('failed'):
            L += ['## Experiments that failed to run', '']
            L += ['- %s: `%s`' % (f['name'], f['error']) for f in s['failed']]
            L.append('')
        b = s.get('best')
        if b:
            m = b['metrics']
            L += ['## Result', '', 'Best: %s, `%s`' % (b['name'], json.dumps(b['change'], ensure_ascii=False)), '',
                  '- own text (HOLDOUT) read as native: %.1f%%' % (100 * m['target_native']),
                  '- neighbours read as native: %s' % ', '.join('%s %.1f%%' % (k, 100 * v) for k, v in sorted(m['neighbours'].items())),
                  '- false alarms on clean own documents: %.1f%%' % (100 * m['target_fp']),
                  '- attacks caught: %s' % ', '.join('%s %.0f%%' % (k, 100 * v) for k, v in sorted(m['recall'].items())),
                  '- other texts of the language (never used to build): %s' % (', '.join('%s %.1f%%' % (k, 100 * v) for k, v in m['extra'].items()) or '—'),
                  '- which step decided the own words: %s' % ', '.join('%s %.1f%%' % (k, 100 * v) for k, v in m['target_via'].items()),
                  '- start %d ms, %d words/s' % (m['startMs'], m['wordsPerSecond']), '']
        if f.get('codegen'):
            L += ['## Code written by the model', '']
            for c in f['codegen']:
                L.append('- `%s`: %s — %s' % (c['stage'], c.get('idea', ''), c.get('outcome', '')))
            L.append('')
        if s['questions']:
            L += ['## Questions for a human', '', 'Answer in `answers.json` (`{"key": value}`); the run took the default.', '']
            for q in s['questions']:
                L.append('- `%s`: %s (default: `%s`%s)' % (q['key'], q['question'], q['default'],
                                                         ', options: ' + ', '.join(map(str, q['options'])) if q['options'] else ''))
            L.append('')
        with open(os.path.join(self.dir, 'JOURNAL.md'), 'w', encoding='utf-8', newline='\n') as fh:
            fh.write('\n'.join(L))
        with open(os.path.join(self.dir, 'QUESTIONS.md'), 'w', encoding='utf-8', newline='\n') as fh:
            fh.write('\n'.join(['# Questions'] + ['- `%s`: %s (default `%s`)' % (q['key'], q['question'], q['default'])
                                                 for q in s['questions']]) + '\n')
