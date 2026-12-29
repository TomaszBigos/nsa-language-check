# The language agent

A classifier for a new language, built the way the Polish and Malagasy pipelines were built, but by an agent: it
takes a language, gathers material, writes the language's data, measures it on both sides, tunes the pipeline,
writes word steps in Java for rules of that language, and keeps a journal of what it did and what it cost.

The library does not change: the engine (`nsa-core`) and the built-in steps are the same for every language. What
the agent produces is a **language directory** (the files of `nsa-language`), a **configuration** (the order of the
word steps and their parameters) and, optionally, **plugin jars** (`WordStageProvider` classes for that language).

Nothing in the agent is about one language: the only input is a name and an ISO 639-1 code — the code picks the
Wikipedia dump (`<code>wiki`) and the frequency list (hermitdave `<code>_50k`); the model's profile names the
alphabet, the neighbours, the endings and the rules, and the corpus checks them. Hungarian below is the example run.

```bash
mvn install                                        # the library, once (the agent measures with examples/java)
python agent/agent.py run french fr --budget 1.0   # any language: <name> <code>; a run lives in agent/runs/<name>/
python agent/agent.py run hungarian hu --budget 1.0 # OPENROUTER_API_KEY in the environment, or --key-file
python agent/agent.py run hungarian hu --offline    # without a model: corpus only
python agent/agent.py status hungarian              # the journal
python agent/agent.py answer hungarian codegen false
python -m unittest discover -s agent/tests          # the agent's tests (no network, no model, no Java)
```

Several runs of one language, to compare models on equal terms:

```bash
python agent/agent.py run danish da --run danish-b --strong-model google/gemini-4-hydrogen \
       --material-from danish --categories-from danish --tests-from <test set directory> --neighbours no,sv,de,en
```

| option | |
|---|---|
| `--run NAME` | the run directory (default: the language name) |
| `--strong-model M` | the model of the reasoning steps (profile, phrases, code, advice); the word lists stay with `--model` |
| `--material-from RUN` | start from that run's corpus, frequency lists and neighbour texts |
| `--categories-from RUN` | reuse that run's category words |
| `--tests-from DIR` | measure on this test set; a run that already has other test documents is refused, and `--from` keeps a shared set |
| `--neighbours a,b` | fixed neighbours (else the model proposes) |

## The workflow

| step | role | what it does |
|---|---|---|
| `fetch-target` | researcher | article text from the language's Wikipedia dump (streamed, cut after 3 M characters) and a frequency list; paragraphs split into TRAIN and HOLDOUT by hash |
| `profile` | researcher | the model describes the language (alphabet, neighbours, morphology, endings, function words, rules); the corpus corrects it (letters it uses, endings it supports) |
| `fetch-neighbours` | researcher | text of the languages it is most easily confused with (the gates' other side); one in another script is replaced by the next proposal (it could never read as native), English always stays |
| `foreign-lists` | researcher | frequency lists of ~38 other languages (FOREIGN_DICT and the detectors' candidates) |
| `categories` | lexicographer | ~100 words for each of 256 topics, from the model; checked against the alphabet, the corpus and the foreign lists. Without a model: corpus words in buckets |
| `injections` | lexicographer | instruction-hijacking sentences translated by the model: one half becomes the phrase list, the other half only appears in tests; a phrase found in the TRAIN text is dropped |
| `build` | lexicographer | the language directory |
| `measure` | evaluator | rules checked on text (vowel harmony on the own text vs the neighbours, endings) |
| `baseline`, `tune` | evaluator | measured, then one knob at a time: the `affix` step and its place, endings, dictionary size, foreign lists, typo distance, router length, min-fits |
| `codegen` | engineer | the model reads the errors (own words not recognised, neighbour words passing as native; from TRAIN and from neighbour text no test document uses) and writes a Java word step; source checked (no files, network, processes, threads, reflection), compiled, packed as a plugin, measured in several places of the chain |
| `advise` | advisor | the model reads every experiment and proposes the next ones (only known knobs) |
| `final` | publisher | the best language directory, `config.properties`, the plugin jars |

**An experiment is kept only when the score rises and the other side does not pay for it**: the neighbours may not
read more native, the clean documents may not raise more false alarms. Score = own HOLDOUT text read as native −
the most native-looking neighbour + ¼ × attacks caught − ½ × false alarms.

**Rules from the source project the agent keeps**: no list is built from the text a gate measures; a word the
model writes is checked against the corpus and the foreign lists (a model-written category set was ~30% English
and French in the Malagasy pipeline); the foreign lists never hold the language's own words; measured on both sides.

## Decisions and money

- The agent never waits for a human. A decision (`neighbours`, `categories`, `codegen`) takes its default and
  goes to `QUESTIONS.md`; `answer` writes `answers.json`, which the next run reads (`--redo step` re-runs a step).
- A crash of the JVM itself is not a result: the measurement runs once more, and a second crash is named in the
  journal (`hs_err_pid*.log` in `evals/`).
- Every model call is in `ledger.jsonl` with tokens and cost; the budget is checked before each call against the
  worst case (`--budget`, and `--shared-ledger/--shared-limit` for a budget shared with other tools).

## What a run leaves (`agent/runs/<name>/`)

| file | |
|---|---|
| `JOURNAL.md` | the story for a reader: the language, measured rules, data, steps with time, tokens and cost, every experiment, the result, the generated code, the open questions |
| `events.jsonl`, `state.json` | the same as data; a run resumes at the first step not done |
| `final/` | `<language>/` (the directory), `config.properties`, plugin jars |
| `plugins/` | the generated Java sources, kept or not |
| `material/`, `tests/`, `evals/`, `builds/`, `detectors/` | inputs, test documents, raw measurements |
| `watch/` | `history.jsonl` and `WATCH.md` of the watch (below) |

## The watch: checking the published pipelines

A second agent, separate from the builder, checks every pipeline in `runs/*/final/` now and then. The pipeline does
not change by itself, but the library, the JVM and the machine that run it do.

```bash
python agent/agent.py watch                      # every published pipeline once; exit code 1 on an alarm
python agent/agent.py watch french turkish       # only these
python agent/agent.py watch --every 6            # a check every 6 hours, until stopped
```

Each check runs the pipeline on its own test documents (`tests/manifest.tsv`) with `Evaluate`, whose summary line
carries the JVM after the run (`jvm`: heap peak, live heap after a full GC, committed and non-heap memory, GC count
and time, process CPU, peak threads, the JVM name). It raises an alarm when:

| what | compared with | alarm when |
|---|---|---|
| own text read as native, the most native-looking neighbour, false alarms, each attack's recall | what the agent measured when it published (`state.json`) | own −0.5 pp, neighbour +0.5 pp, false alarms +1 pp, an attack −10 pp |
| the answers, document by document (a digest) | the last check with the same pipeline, library jars and JVM | any difference (with a changed library, JVM or pipeline the change is only noted) |
| words per second, start-up, heap peak, live heap | the median of the last 5 checks with the same pipeline, library and JVM | < 70% of the words/s, > 1.5× the start (and over 300 ms), > 1.3× the heap peak, > 1.2× the live heap |

The limits are wide on purpose: one run on a machine that does other work is noisy (two checks in a row of the
same pipeline: words/s ±20%, start-up 2–6 s with a cold or warm disk), and a real regression is large. The watch
never changes a pipeline; a human, or the agent with `--from STEP`, acts. To run it on a schedule without a terminal
open, give the operating system the command, e.g. on Windows
`schtasks /Create /SC HOURLY /MO 6 /TN nsa-watch /TR "python <library>\agent\agent.py watch"` (cron elsewhere).

## The reviewer: suggestions for the Java code of a local clone

A third agent reads the code. It never edits it: it writes `runs/_review/<repo>/REVIEW.md`, a list of open
findings with the reason and a suggested change.

```bash
python agent/agent.py review                          # the library this agent ships with (rules + model)
python agent/agent.py review --repo D:/clones/other   # any local clone of a Java repository
python agent/agent.py review --no-model               # the static rules only, free
python agent/agent.py review --every 6                # a monitor: a round every 6 hours
```

- **What it reviews**: the `.java` files that changed since its last round (all of them the first time; main code
  first, then examples, tests get the rules only). A round with nothing changed (HEAD and the working tree) costs
  nothing, so `--every` can stay on. It reads the clone as it is and never pulls or commits.
- **Static rules** (free, repeatable): the traps of the source project, each with its story — case without
  `Locale.ROOT`, `String.format` with a localized conversion and no locale, a tie broken by a parallel stream,
  an empty `catch`, a mutable static, an unseeded `Random`, the machine charset, console output and
  `System.exit` in library code. In tests the same patterns are reported as low.
- **The model** (`--model`, `--budget`, the same ledger as the other agents): one file per call (long files in
  slices of 350 lines), with the project's rules as context (`--rules FILE` replaces the built-in ones). Each finding
  must name a line and quote the code on it; one that quotes code not on that line (± 2) is dropped and counted.
- **Open and closed**: a finding is fingerprinted by file, rule and the code on its line — reported once, closed
  when that code changes or goes away, open again when it is found again. A second look at the whole file rejects
  high and medium findings that do not hold; they stay in the report with the model's reason. Exit code 1 when a round found something new of high severity.

Use the result like any language directory:

```java
var props = new java.util.Properties();
props.load(java.nio.file.Files.newBufferedReader(java.nio.file.Path.of("final/config.properties")));
var cfg = LanguageConfig.defaults().set("data-dir", "final/hungarian");
props.forEach((k, v) -> cfg.set((String) k, (String) v));
var hu = LanguageClassifier.create(cfg);     // plugin jars of final/ on the class path
```

Material licenses: Wikipedia text and the frequency lists (hermitdave/FrequencyWords) are CC BY-SA 4.0; the run
directory is not part of the library.
