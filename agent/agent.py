"""The language agent, command line.

  python agent/agent.py run hungarian hu [--model anthropic/claude-haiku-5.5] [--budget 1.0] [--offline]
         [--lists-dir DIR] [--extra-test DIR ...] [--steps a,b] [--redo a,b] [--from STEP] [--key-file api.properties]
         [--shared-ledger FILE --shared-limit USD]
  python agent/agent.py watch [names] [--every 6]   check the published pipelines (quality, answers, JVM)
  python agent/agent.py review [--repo DIR] [--every 6] [--no-model]   review the Java code of a local clone
  python agent/agent.py status hungarian            the journal so far
  python agent/agent.py answer hungarian KEY VALUE  a decision for the next run (QUESTIONS.md lists them)

Run directory: agent/runs/<name>/ (JOURNAL.md, QUESTIONS.md, state.json, events.jsonl, ledger.jsonl, final/).
Needs the library built once (`mvn install` in the library root: the agent measures with examples/java).
The model is any OpenAI-compatible endpoint (OpenRouter by default, key in OPENROUTER_API_KEY or --key-file);
--offline runs without one (categories from corpus buckets, no phrases, no generated code).
"""
import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

from nsa_agent.llm import Ledger, OpenRouterLLM, read_key  # noqa: E402
from nsa_agent.pipeline import Agent  # noqa: E402

RUNS = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'runs')


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest='cmd', required=True)
    r = sub.add_parser('run')
    r.add_argument('name')
    r.add_argument('code', help='ISO 639-1 (Wikipedia and frequency-list code)')
    r.add_argument('--model', default='anthropic/claude-haiku-5.5')
    r.add_argument('--budget', type=float, default=1.0, help='hard limit of this run in USD')
    r.add_argument('--offline', action='store_true')
    r.add_argument('--key-file')
    r.add_argument('--shared-ledger')
    r.add_argument('--shared-limit', type=float)
    r.add_argument('--lists-dir', help='a directory with <code>_50k.txt lists (else downloaded)')
    r.add_argument('--extra-test', action='append', default=[], help='a directory of .txt in the language, test only')
    r.add_argument('--steps')
    r.add_argument('--redo', default='')
    r.add_argument('--from', dest='from_step', help='run again from this step on (later steps and, from baseline '
                                                     'back, the experiments are forgotten)')
    r.add_argument('--wiki-chars', type=int, default=3_000_000)
    r.add_argument('--codegen', type=int, default=3, help='attempts of the engineer')
    r.add_argument('--run', help='run directory name (default: the language name); several runs of one language')
    r.add_argument('--strong-model', help='model of the reasoning steps (profile, phrases, code, advice); '
                                          'default: --model')
    r.add_argument('--material-from', help='a run whose corpus, lists and neighbour texts this run starts from')
    r.add_argument('--categories-from', help='a run whose model category words this run reuses')
    r.add_argument('--tests-from', help='a test set directory (manifest.tsv) every compared run is measured on')
    r.add_argument('--neighbours', help='fixed neighbour codes, comma-separated (else the model proposes)')
    w = sub.add_parser('watch', help='check the published pipelines (quality, answers, JVM) now or every N hours')
    w.add_argument('names', nargs='*', help='run names (default: every run with final/)')
    w.add_argument('--every', type=float, help='hours between checks; without it: one check and exit')
    w.add_argument('--times', type=int, help='with --every: stop after this many rounds')
    v = sub.add_parser('review', help='review the Java code of a local clone (rules + model), now or every N hours')
    v.add_argument('--repo', default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                   help='the clone to review (default: the library this agent ships with)')
    v.add_argument('--every', type=float, help='hours between rounds; a round with no change costs nothing')
    v.add_argument('--times', type=int)
    v.add_argument('--no-model', action='store_true', help='static rules only (free)')
    v.add_argument('--model', default='anthropic/claude-haiku-5.5')
    v.add_argument('--budget', type=float, default=0.5)
    v.add_argument('--key-file')
    v.add_argument('--shared-ledger')
    v.add_argument('--shared-limit', type=float)
    v.add_argument('--max-files', type=int, help='files per round (a first round of a big repository in parts)')
    v.add_argument('--rules', help='a text file with the project\'s rules for the model (default: built in)')
    s = sub.add_parser('status')
    s.add_argument('name')
    a = sub.add_parser('answer')
    a.add_argument('name')
    a.add_argument('key')
    a.add_argument('value')
    args = ap.parse_args()
    if args.cmd == 'watch':
        sys.exit(watch_loop(args))
    if args.cmd == 'review':
        sys.exit(review_loop(args))
    run_dir = os.path.join(RUNS, (getattr(args, 'run', None) or args.name).lower())
    if args.cmd == 'status':
        print(open(os.path.join(run_dir, 'JOURNAL.md'), encoding='utf-8').read())
        return
    if args.cmd == 'answer':
        path = os.path.join(run_dir, 'answers.json')
        ans = json.load(open(path, encoding='utf-8')) if os.path.exists(path) else {}
        try:
            ans[args.key] = json.loads(args.value)
        except ValueError:
            ans[args.key] = args.value
        with open(path, 'w', encoding='utf-8') as f:
            json.dump(ans, f, ensure_ascii=False, indent=1)
        print('%s = %r (read by the next run)' % (args.key, ans[args.key]))
        return

    from nsa_agent import seed
    if args.material_from:
        seed.material_from(os.path.join(RUNS, args.material_from), run_dir)
    if args.categories_from:
        seed.categories_from(os.path.join(RUNS, args.categories_from), run_dir)
    if args.tests_from:
        seed.tests_from(args.tests_from, run_dir)
    if args.neighbours:
        seed.answer(run_dir, 'neighbours', [c.strip() for c in args.neighbours.split(',') if c.strip()])
    ledger = Ledger(os.path.join(run_dir, 'ledger.jsonl'), args.budget, args.shared_ledger, args.shared_limit)
    llm = strong = None
    if not args.offline:
        key = read_key(args.key_file)
        if not key:
            sys.exit('no OPENROUTER_API_KEY (or --key-file); use --offline to run without a model')
        label = 'agent-' + os.path.basename(run_dir)
        llm = OpenRouterLLM(args.model, key, ledger, label=label)
        if args.strong_model and args.strong_model != args.model:
            strong = OpenRouterLLM(args.strong_model, key, ledger, label=label)
    agent = Agent(run_dir, args.name, args.code, llm, ledger, args.lists_dir, args.extra_test,
                  model='offline' if args.offline else args.model, wiki_chars=args.wiki_chars,
                  max_codegen=args.codegen, strong=strong, strong_model=args.strong_model)
    if args.from_step:
        if args.from_step not in Agent.STEPS:
            sys.exit('unknown step %r; steps: %s' % (args.from_step, ', '.join(Agent.STEPS)))
        agent.reset_from(args.from_step)
    agent.run_all(only=set(args.steps.split(',')) if args.steps else None, redo=set(filter(None, args.redo.split(','))))
    print(open(os.path.join(run_dir, 'JOURNAL.md'), encoding='utf-8').read())


def review_loop(args):
    """Rounds of the reviewer; exit code 1 when the last round found something new of high severity."""
    import time
    from nsa_agent import review
    repo = os.path.abspath(args.repo)
    state_dir = os.path.join(RUNS, '_review', os.path.basename(repo.rstrip('\\/')) or 'repo')
    llm = None
    if not args.no_model:
        key = read_key(args.key_file)
        if not key:
            sys.exit('no OPENROUTER_API_KEY (or --key-file); use --no-model for the static rules only')
        ledger = Ledger(os.path.join(state_dir, 'ledger.jsonl'), args.budget, args.shared_ledger, args.shared_limit)
        llm = OpenRouterLLM(args.model, key, ledger, label='agent-review')
    rules = open(args.rules, encoding='utf-8').read() if args.rules else review.DEFAULT_RULES
    rv = review.Reviewer(repo, state_dir, llm, rules, max_files=args.max_files)
    rounds = 0
    while True:
        s = rv.round()
        if s.get('skipped'):
            print('%s review: %s' % (time.strftime('%Y-%m-%dT%H:%M:%S'), s['skipped']), flush=True)
            high = 0
        else:
            high = sum(1 for x in s['new'] if x['severity'] == 'high')
            print('%s review %s: %d files changed, %d reviewed, %d new (%d high), %d open, %d model findings dropped '
                  '(not on the quoted line) -> %s' % (s['at'], s['head'], s['changed'], s['reviewed'], len(s['new']),
                                                      high, s['open'], s['dropped_unverified'],
                                                      os.path.join(state_dir, 'REVIEW.md')), flush=True)
        rounds += 1
        if not args.every or (args.times and rounds >= args.times):
            return 1 if high else 0
        time.sleep(args.every * 3600)


def watch_loop(args):
    """One round = one check of every published pipeline; exit code 1 when the last round raised an alarm."""
    import time
    from nsa_agent import watch
    rounds = 0
    while True:
        runs = watch.published_runs(RUNS, args.names)
        if not runs:
            print('no published pipelines in %s' % RUNS)
            return 2
        alarms = 0
        for run in runs:
            try:
                e = watch.check(run)
                status = 'ALARM ' + '; '.join(e['alarms']) if e['alarms'] else 'ok' + (
                    ' (' + '; '.join(e['notes']) + ')' if e['notes'] else '')
                p = e['perf']
                print('%s %-16s %s | %s w/s, start %s ms, heap peak %s MB, live %s MB, GC %s/%s ms' % (
                    e['at'], os.path.basename(run), status, p['wordsPerSecond'], p['startMs'], p['heapPeakMb'],
                    p['liveHeapMb'], p['gcCount'], p['gcMs']), flush=True)
                alarms += bool(e['alarms'])
            except Exception as ex:  # one broken pipeline must not stop the watch of the others
                print('%s %-16s ALARM the check failed: %s' % (time.strftime('%Y-%m-%dT%H:%M:%S'),
                                                              os.path.basename(run), ex), flush=True)
                alarms += 1
        rounds += 1
        if not args.every or (args.times and rounds >= args.times):
            return 1 if alarms else 0
        time.sleep(args.every * 3600)


if __name__ == '__main__':
    main()
