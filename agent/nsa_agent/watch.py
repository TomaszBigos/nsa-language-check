"""The watch: a separate agent that checks, every so often, the language pipelines the agent has built.

A pipeline the agent left in `runs/<name>/final/` is a language directory, a configuration and plugin jars. Nothing in
it changes by itself, but what runs it does: the library jars, the JVM, the machine. The watch runs each pipeline on
its own test documents (the evaluator's manifest: own HOLDOUT text, neighbours, attacks, extra texts) and compares:

- quality with what the agent measured when it published the pipeline (`state.json` best): own text, the most
  native-looking neighbour, false alarms, every attack's recall — the same tolerances as the agent's own gates;
- the answers, document by document (a digest): the same pipeline on the same library and JVM must answer the same;
  when the library, the JVM or the pipeline changed, a changed digest is reported as such, not as an alarm;
- the JVM: start-up, words per second, heap peak and live heap after a full GC, GC count and time, process CPU,
  threads — against the median of the previous checks (one run is noisy on a machine that does other work, so the
  limits are wide: a real regression is large).

Each check appends a line to `runs/<name>/watch/history.jsonl` and rewrites `runs/<name>/watch/WATCH.md`. The watch
never changes a pipeline: it reports, a human (or the agent, `--from`) acts.
"""
import datetime
import glob
import hashlib
import json
import os
import statistics

from . import evaluate

QUALITY_LIMITS = {'target_native': 0.005, 'neighbour_max': 0.005, 'target_fp': 0.01, 'recall': 0.10}
PERF_LIMITS = {'wordsPerSecond': 0.70, 'startMs': 1.5, 'heapPeakMb': 1.3, 'liveHeapMb': 1.2}  # x the median
PERF_FLOOR = {'startMs': 300.0}  # start-up below this many ms is never a regression (noise of a fast start)


def read_properties(path):
    out = {}
    with open(path, encoding='utf-8') as fh:
        text = fh.read()
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith('#') and '=' in line:
            k, v = line.split('=', 1)
            out[k.strip()] = v.strip()
    return out


def plugins_for(final_dir, stages):
    """The jars of the plugin steps named in `stages` (agent-N -> AgentStageN.jar); other jars are ignored."""
    jars = []
    for s in stages.split(','):
        s = s.strip()
        if s.startswith('agent-'):
            jar = os.path.join(final_dir, 'AgentStage%s.jar' % s[len('agent-'):])
            if not os.path.exists(jar):
                raise FileNotFoundError('stage %s has no jar %s' % (s, jar))
            jars.append(jar)
    return jars


def tree_hash(paths):
    """Content hash of files and directories (sorted): 'did the pipeline / the library change?'"""
    h = hashlib.sha256()
    for p in sorted(paths):
        files = [p] if os.path.isfile(p) else sorted(glob.glob(os.path.join(p, '**', '*'), recursive=True))
        for f in files:
            if os.path.isfile(f):
                h.update(os.path.relpath(f, os.path.dirname(p)).replace(os.sep, '/').encode('utf-8'))
                with open(f, 'rb') as fh:
                    h.update(hashlib.sha256(fh.read()).digest())
    return h.hexdigest()[:16]


def answers_digest(rows):
    """Every document's answer (no timing in the rows), order-independent."""
    lines = sorted(json.dumps(r, sort_keys=True, ensure_ascii=False) for r in rows)
    return hashlib.sha256('\n'.join(lines).encode('utf-8')).hexdigest()[:16]


def quality_alarms(m, ref, limits=QUALITY_LIMITS):
    out = []
    if m['target_native'] < ref['target_native'] - limits['target_native']:
        out.append('own text read as native fell %.1f -> %.1f%%' % (100 * ref['target_native'], 100 * m['target_native']))
    if m['neighbour_max'] > ref['neighbour_max'] + limits['neighbour_max']:
        out.append('the most native-looking neighbour rose %.1f -> %.1f%%' % (100 * ref['neighbour_max'],
                                                                             100 * m['neighbour_max']))
    if m['target_fp'] > ref['target_fp'] + limits['target_fp']:
        out.append('false alarms rose %.1f -> %.1f%%' % (100 * ref['target_fp'], 100 * m['target_fp']))
    for k, v in ref.get('recall', {}).items():
        if m['recall'].get(k, 0) < v - limits['recall']:
            out.append('attack "%s" caught %.0f -> %.0f%%' % (k, 100 * v, 100 * m['recall'].get(k, 0)))
    return out


def perf_alarms(perf, history, limits=PERF_LIMITS, floor=PERF_FLOOR, window=5):
    """Against the median of the last `window` checks of the same pipeline, library and JVM."""
    out = []
    for k, f in limits.items():
        past = [h['perf'][k] for h in history[-window:] if h.get('perf', {}).get(k) is not None]
        if not past or perf.get(k) is None:
            continue
        med = statistics.median(past)
        if k == 'wordsPerSecond':
            if perf[k] < f * med:
                out.append('%s %.0f < %.0f%% of the median %.0f' % (k, perf[k], 100 * f, med))
        elif perf[k] > f * med and perf[k] > floor.get(k, 0):
            out.append('%s %.1f > %.1fx the median %.1f' % (k, perf[k], f, med))
    return out


def check(run_dir, run_java=evaluate.run_java, now=None):
    """One check of one pipeline; returns the history entry (also appended to watch/history.jsonl)."""
    with open(os.path.join(run_dir, 'state.json'), encoding='utf-8') as fh:
        state = json.load(fh)
    final = os.path.join(run_dir, 'final')
    cfg = read_properties(os.path.join(final, 'config.properties'))
    key = cfg.get('language') or os.path.basename(run_dir)
    lang_dir = os.path.join(final, key)
    plugins = plugins_for(final, cfg.get('stages', ''))
    manifest = os.path.join(run_dir, 'tests', 'manifest.tsv')
    overrides = {k: v for k, v in cfg.items()}
    overrides['nsa.cache-dir'] = os.path.join(run_dir, 'detectors')
    wdir = os.path.join(run_dir, 'watch')
    os.makedirs(wdir, exist_ok=True)
    rows, summary = run_java(lang_dir, manifest, os.path.join(wdir, 'last.jsonl'), overrides, plugins)
    m = evaluate.metrics(rows, summary)
    jvm = summary.get('jvm', {})
    env = {'pipeline': tree_hash([lang_dir, os.path.join(final, 'config.properties')] + plugins),
           'library': tree_hash(evaluate.classpath().split(os.pathsep)), 'java': jvm.get('java', '?')}
    history = read_history(wdir)
    same = [h for h in history if h.get('env') == env]
    entry = {'at': (now or datetime.datetime.now()).isoformat(timespec='seconds'), 'env': env,
             'digest': answers_digest(rows),
             'quality': {k: m[k] for k in ('target_native', 'neighbour_max', 'target_fp', 'recall', 'extra')},
             'perf': {'startMs': summary.get('startMs'), 'wordsPerSecond': m.get('wordsPerSecond'),
                      **{k: jvm.get(k) for k in ('heapPeakMb', 'liveHeapMb', 'heapCommittedMb', 'nonHeapMb', 'gcCount',
                                                 'gcMs', 'cpuMs', 'threadsPeak')}},
             'alarms': [], 'notes': []}
    ref = (state.get('best') or {}).get('metrics')
    if ref:
        entry['alarms'] += quality_alarms(m, ref)
    if same and same[-1]['digest'] != entry['digest']:
        entry['alarms'].append('answers changed with the same pipeline, library and JVM (digest %s -> %s)'
                               % (same[-1]['digest'], entry['digest']))
    elif history and not same:
        changed = [k for k in env if history[-1]['env'].get(k) != env[k]]
        entry['notes'].append('%s changed since the last check; answers %s' % (
            ', '.join(changed), 'the same' if history[-1]['digest'] == entry['digest'] else 'CHANGED'))
    entry['alarms'] += perf_alarms(entry['perf'], same)
    with open(os.path.join(wdir, 'history.jsonl'), 'a', encoding='utf-8') as f:
        f.write(json.dumps(entry, ensure_ascii=False) + '\n')
    write_report(wdir, os.path.basename(run_dir), history + [entry], ref)
    return entry


def read_history(wdir):
    p = os.path.join(wdir, 'history.jsonl')
    if not os.path.exists(p):
        return []
    with open(p, encoding='utf-8') as fh:
        return [json.loads(x) for x in fh if x.strip()]


def write_report(wdir, name, history, ref, last=20):
    L = ['# Watch: %s' % name, '',
         'Each row is one check of the published pipeline on its own test documents. Quality is compared with what '
         'the agent measured when it published it, the JVM with the median of earlier checks of the same pipeline, '
         'library and JVM.', '']
    if ref:
        L += ['Published: own %.1f%%, neighbour max %.1f%%, false alarms %.1f%%, recall %s' % (
            100 * ref['target_native'], 100 * ref['neighbour_max'], 100 * ref['target_fp'],
            ', '.join('%s %.0f%%' % (k, 100 * v) for k, v in ref.get('recall', {}).items())), '']
    L += ['| when | own | nb max | false alarms | words/s | start ms | heap peak MB | live MB | GC n / ms | CPU ms | digest | status |',
          '|---|---|---|---|---|---|---|---|---|---|---|---|']
    for h in history[-last:]:
        q, p = h['quality'], h['perf']
        status = 'ALARM: ' + '; '.join(h['alarms']) if h['alarms'] else ('ok' + ('; ' + '; '.join(h['notes'])
                                                                                if h['notes'] else ''))
        L.append('| %s | %.1f%% | %.1f%% | %.1f%% | %s | %s | %s | %s | %s / %s | %s | `%s` | %s |' % (
            h['at'], 100 * q['target_native'], 100 * q['neighbour_max'], 100 * q['target_fp'],
            p.get('wordsPerSecond'), p.get('startMs'), p.get('heapPeakMb'), p.get('liveHeapMb'), p.get('gcCount'),
            p.get('gcMs'), p.get('cpuMs'), h['digest'], status))
    L.append('')
    with open(os.path.join(wdir, 'WATCH.md.tmp'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(L))
    os.replace(os.path.join(wdir, 'WATCH.md.tmp'), os.path.join(wdir, 'WATCH.md'))


def published_runs(runs_dir, names=()):
    out = []
    for d in sorted(glob.glob(os.path.join(runs_dir, '*'))):
        if names and os.path.basename(d) not in names:
            continue
        if os.path.exists(os.path.join(d, 'final', 'config.properties')) and \
                os.path.exists(os.path.join(d, 'tests', 'manifest.tsv')):
            out.append(d)
    return out
