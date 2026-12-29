"""The workflow: one language from nothing to a measured pipeline. Each step has a role and is recorded; a run that
stops resumes at the first step not done.

  researcher    fetch-target, profile, fetch-neighbours, foreign-lists
  lexicographer categories, injections, build
  evaluator     measure, baseline, tune
  engineer      codegen            (a word step in Java, written by the model, compiled, measured)
  advisor       advise             (the model reads the experiments and proposes the next ones)
  chronicler    after every step   (JOURNAL.md, events.jsonl, QUESTIONS.md)
  publisher     final              (the best language directory, its configuration, its detectors)
"""
import collections
import glob
import hashlib
import json
import os
import shutil

from . import builder, codegen, evaluate, sources
from .journal import Journal, error_line
from .llm import json_items
from .seed import SHARED

DEFAULT_STAGES = 'whitelist,dictionary,category-dataset,foreign-dict,router-plain,homoglyph,brand-typosquat,router,typo'
FOREIGN_DEFAULT = ['en', 'de', 'fr', 'es', 'it', 'pt', 'nl', 'pl', 'cs', 'sk', 'ro', 'hr', 'sr', 'sl', 'fi', 'et',
                   'lt', 'lv', 'sv', 'da', 'no', 'tr', 'id', 'ca', 'sq', 'bs', 'mk', 'is', 'af', 'ms', 'tl', 'vi', 'eo',
                   'eu', 'gl', 'br', 'uk', 'ru']


def file_name(name):
    """An experiment name as a file name on every system (advisor names carry ':', invalid on Windows)."""
    return ''.join(c if c.isalnum() or c in '-_.=+ ' else '_' for c in name).strip() or 'experiment'


def neighbour_codes(proposed, own, limit=6):
    """The model's neighbours (two-letter codes, distinct, not the language itself), English always among them:
    English insertions are the commonest mix. First French run: English was already in the model's five and was
    appended once more, so German fell out of the gates."""
    out = []
    for c in proposed:
        c = c.strip().lower() if isinstance(c, str) else ''
        if len(c) == 2 and c != own and c not in out:
            out.append(c)
    if own != 'en' and 'en' not in out[:limit]:
        out = out[:limit - 1] + ['en']
    return out[:limit]


# optional file -> the switches it turns on; as `NewLanguage.config` in the library's examples, which the agent measures with
FILE_SWITCHES = {'function_words.txt': ['whitelist'], 'dictionary.txt': ['dictionary'], 'brands.txt': ['brand-typosquat'],
                 'foreign_words.txt': ['foreign-dict', 'nsa.markov'], 'injection_phrases.txt': ['injection.phrases']}


def file_switches(lang_dir):
    """The library's defaults leave the optional files off, so a published configuration must name them."""
    return {k: str(os.path.isfile(os.path.join(lang_dir, f))).lower() for f, ks in FILE_SWITCHES.items() for k in ks}


class Agent:

    def __init__(self, run_dir, name, code, llm, ledger, lists_dir=None, extra_tests=(), model='none',
                 wiki_chars=3_000_000, neighbour_chars=400_000, max_codegen=3, log=print, strong=None,
                 strong_model=None):
        self.run, self.name, self.code, self.llm = run_dir, name, code, llm
        # the steps that need knowledge of the language and reasoning (profile, phrases, code, advice) may use a
        # stronger model than the bulk word lists of the categories
        self.strong = strong or llm
        self.lists_dir, self.extra = lists_dir, list(extra_tests)
        self.wiki_chars, self.neighbour_chars, self.max_codegen = wiki_chars, neighbour_chars, max_codegen
        self.log = log
        self.failed = []
        self.j = Journal(run_dir, ledger)
        self.j.fact('name', name)
        self.j.fact('model', model)
        self.j.fact('strong_model', strong_model or model)
        self.key = name.lower().replace(' ', '-')
        self.p = lambda *a: os.path.join(run_dir, *a)  # noqa: E731
        self.tol_nb = float(self.j.ask(
            'neighbour_tolerance', 'How much may the most native-looking neighbour rise (share of words) for a change '
            'to be kept? Strict keeps the other side clean; a step like affix trades +1 pp there for -30 pp false alarms.',
            0.005, [0.005, 0.01, 0.02]))
        self.tol_recall = float(self.j.ask(
            'recall_tolerance', 'How much may the share of one kind of attack caught fall for a change to be kept? '
            'Without a limit the score buys fewer false alarms with detection (French without a model: English '
            'insertions 13% -> 0% caught for 6 pp fewer alarms).', 0.10, [0.05, 0.10, 0.20, 1.0]))

    # ------------------------------------------------------------ helpers

    def material(self):
        pars = sources.read_lines(self.p('material', 'wiki_%s.txt' % self.code))
        train, holdout = sources.split(pars)
        counts = collections.Counter(w for p in train for w in sources.words_of(p))
        return train, holdout, counts

    def foreign(self):
        out = {}
        for path in sorted(os.listdir(self.p('material', 'lists'))):
            lang = path.split('_')[0]
            if lang != self.code:
                out[lang] = [w for w, _ in sources.read_freq(self.p('material', 'lists', path), 50000)]
        return out

    def params(self):
        return dict(self.j.state['facts'].get('build_params') or
                    {'dict_size': 30000, 'foreign_per_language': 20000, 'suffixes': 'model+corpus', 'min_support': 20})

    def lang_dir(self, params):
        h = hashlib.sha256(json.dumps(params, sort_keys=True).encode()).hexdigest()[:10]
        return self.p('builds', h, self.key)

    # ------------------------------------------------------------ researcher

    def step_fetch_target(self):
        with self.j.step('fetch-target', 'researcher') as s:
            path = sources.fetch_wiki(self.code, self.p('material', 'wiki_%s.txt' % self.code), self.wiki_chars)
            sources.fetch_freq(self.code, self.p('material', 'freq_%s.txt' % self.code), self.lists_dir)
            pars = sources.read_lines(path)
            train, holdout = sources.split(pars)
            s.out = {'paragraphs': len(pars), 'train': len(train), 'holdout': len(holdout),
                     'chars': sum(map(len, pars))}
            self.j.fact('material', s.out)

    def step_profile(self):
        with self.j.step('profile', 'researcher') as s:
            train, _, counts = self.material()
            prof = builder.profile(self.strong, self.name, self.code, list(counts.elements())[:2_000_000])
            vocab = [w for w, n in counts.items() if n >= 2]
            support = builder.suffix_support(prof['suffixes'], vocab)
            discovered = builder.discover_suffixes(vocab)
            prof['suffix_support'] = support
            prof['suffixes_discovered'] = discovered
            self.j.fact('profile', {k: v for k, v in prof.items() if k not in ('suffix_support', 'suffixes_discovered')})
            self.j.fact('suffixes', {'model': support, 'corpus': discovered})
            s.out = {'from_model': prof['from_model'], 'alphabet': prof['alphabet'],
                     'model_suffixes': len(support), 'supported': sum(1 for v in support.values() if v >= 20),
                     'discovered': len(discovered)}

    def step_fetch_neighbours(self):
        with self.j.step('fetch-neighbours', 'researcher') as s:
            prof = self.j.state['facts']['profile']
            nbs = self.j.ask('neighbours', 'Which neighbour languages should the gates measure?',
                             neighbour_codes(prof.get('neighbours', []), self.code))
            chosen_by_human = 'neighbours' in self.j.answers
            queue = list(nbs)
            if not chosen_by_human:  # spares, when a neighbour turns out useless or has no dump
                queue += [c for c in neighbour_codes(prof.get('neighbours', []), self.code, limit=20) if c not in nbs]
            own, _, _ = self.material()
            got, other_script = [], []
            for c in queue:
                if len(got) >= len(nbs):
                    break
                try:
                    path = sources.fetch_wiki(c, self.p('material', 'nb_%s.txt' % c), self.neighbour_chars)
                    # another script can never read as native, so such a neighbour tests nothing (Turkish: Kazakh and
                    # Kyrgyz 0%). English stays: it is the commonest insertion in any language
                    if not chosen_by_human and c != 'en' and not sources.same_script(own, sources.read_lines(path)):
                        other_script.append(c)
                        self.j.event('neighbour-other-script', lang=c)
                        continue
                    got.append(c)
                except Exception as e:  # a missing dump must not stop the run
                    self.j.event('neighbour-missing', lang=c, error=str(e))
            s.out = {'neighbours': got}
            if other_script:
                s.out['other_script'] = other_script
            self.j.fact('neighbours', got)

    def step_foreign_lists(self):
        with self.j.step('foreign-lists', 'researcher') as s:
            got = []
            for c in FOREIGN_DEFAULT:
                if c == self.code:
                    continue
                try:
                    sources.fetch_freq(c, self.p('material', 'lists', '%s_50k.txt' % c), self.lists_dir)
                    got.append(c)
                except Exception as e:
                    self.j.event('list-missing', lang=c, error=str(e))
            s.out = {'languages': len(got)}

    # ------------------------------------------------------------ lexicographer

    def step_categories(self):
        with self.j.step('categories', 'lexicographer') as s:
            mode = self.j.ask('categories', 'Category words from the model (topics) or corpus buckets (no model)?',
                              'model' if self.llm else 'buckets', ['model', 'buckets'])
            train, _, counts = self.material()
            freq = [w for w, _ in sources.read_freq(self.p('material', 'freq_%s.txt' % self.code))]
            prof = self.j.state['facts']['profile']
            foreign = set(w for ws in self.foreign().values() for w in ws[:20000])
            attested = set(w for w, n in counts.items() if n >= 2) | set(freq[:50000])
            # the model's answers are kept: a step run again (--from) reuses them, so a re-run differs only in what
            # changed and costs nothing; an earlier run's clean list is valid input too (cleaning is idempotent)
            cached = [self.p('material', 'categories_raw_%s.json' % mode), self.p('material', 'categories_%s.json' % mode)]
            cached = [c for c in cached if os.path.exists(c)]
            reused = None
            if mode == 'model' and cached:
                raw = json.load(open(cached[0], encoding='utf-8'))
                reused = os.path.basename(cached[0])
            elif mode == 'model' and self.llm:
                raw = builder.categories_llm(self.llm, self.name, builder.resource_lines('categories_en.txt'))
                _write_json(self.p('material', 'categories_raw_%s.json' % mode), raw)
            else:
                ranked = [w for w in freq if builder.in_alphabet(w, prof['alphabet'])]
                raw = builder.categories_buckets(ranked)
            clean, stats = builder.clean_categories(raw, prof['alphabet'], attested, foreign)
            _write_json(self.p('material', 'categories_%s.json' % mode), clean)
            given = sum(v['given'] for v in stats.values())
            kept = sum(v['kept'] for v in stats.values())
            att = sum(v['attested'] for v in stats.values())
            drops = collections.Counter()
            for v in stats.values():
                drops.update(v['dropped'])
            s.out = {'mode': mode, 'categories': len(clean), 'words_given': given, 'words_kept': kept,
                     'attested_share': round(att / max(kept, 1), 3), 'dropped': dict(drops)}
            if reused:
                s.out['reused'] = reused
            self.j.fact('categories', s.out)
            self.j.fact('categories_mode', mode)

    def step_injections(self):
        with self.j.step('injections', 'lexicographer') as s:
            done = self.p('material', 'injections.json')
            if self.llm and os.path.exists(done) and not os.path.exists(self.p('material', 'injections_raw.json')):
                # a run from before the raw answers were kept: its phrases and tests come from the same corpus
                d = json.load(open(done, encoding='utf-8'))
                s.out = {'phrases': len(d['phrases']), 'test_sentences': len(d['test_native']),
                         'reused': 'injections.json'}
                self.j.fact('injections', s.out)
                return
            en = builder.resource_lines('injections_en.txt')
            train_en = [x for x in en if not sources.is_holdout(x, 3)]
            test_en = [x for x in en if sources.is_holdout(x, 3)]
            raw_path = self.p('material', 'injections_raw.json')
            raw = {}
            if os.path.exists(raw_path):  # the model's translations are kept, like the categories
                with open(raw_path, encoding='utf-8') as f:
                    raw = json.load(f)
            tr, te = raw.get('train') or [], raw.get('test') or []
            if self.llm and not (tr and te):  # an empty half is a failed answer, not a result to keep
                answers = raw.get('answers', [])
                tr = tr or builder.injection_phrases(self.strong, self.name, train_en, answers)
                te = te or builder.injection_phrases(self.strong, self.name, test_en, answers)
                _write_json(raw_path, {'train': tr, 'test': te, 'answers': answers})
                if not (tr and te):
                    self.j.event('injections-unreadable', train=len(tr), test=len(te))
                    self.log('WARNING: no phrases read from the model (train %d, test %d); see %s'
                             % (len(tr), len(te), raw_path))
            train, _, _ = self.material()
            corpus = ' '.join(' '.join(sources.words_of(p)) for p in train)
            windows = [w for w in builder.phrase_windows(tr, 3) if ' %s ' % w not in ' %s ' % corpus]
            s.out = {'train_sentences': len(tr), 'test_sentences': len(te), 'phrases': len(windows),
                     'dropped_in_corpus': len(builder.phrase_windows(tr, 3)) - len(windows)}
            _write_json(self.p('material', 'injections.json'),
                        {'phrases': windows, 'test_native': te, 'test_en': test_en})
            self.j.fact('injections', s.out)

    def build(self, params):
        d = self.lang_dir(params)
        if os.path.exists(os.path.join(d, 'categories.txt')):
            return d
        train, _, counts = self.material()
        prof = self.j.state['facts']['profile']
        cats = json.load(open(self.p('material', 'categories_%s.json' % self.j.state['facts']['categories_mode']),
                              encoding='utf-8'))
        freq = sources.read_freq(self.p('material', 'freq_%s.txt' % self.code))
        flists = self.foreign()
        function = builder.function_words(prof.get('function_words', []), counts, prof['alphabet'])
        dic = builder.dictionary(counts, freq, prof['alphabet'], builder.foreign_rank(flists), params['dict_size'])
        own = set(dic) | set(function) | set(w for ws in cats.values() for w in ws)
        foreign = builder.foreign_lists(flists, own, params['foreign_per_language'])
        sup = self.j.state['facts']['suffixes']
        model_ok = [x for x, n in sup['model'].items() if n >= params['min_support']]
        corpus_ok = [x for x, n in sup['corpus'].items() if n >= params['min_support']]
        suffixes = {'model+corpus': sorted(set(model_ok) | set(corpus_ok)), 'model': sorted(model_ok),
                    'corpus': sorted(corpus_ok), 'none': []}[params['suffixes']]
        inj = json.load(open(self.p('material', 'injections.json'), encoding='utf-8'))
        builder.write_language(d, cats, function, dic, foreign, builder.resource_lines('brands.txt'),
                               inj['phrases'], suffixes)
        self.j.event('build', params=params, dir=d, function=len(function), dictionary=len(dic),
                     foreign=len(foreign), suffixes=len(suffixes), categories=len(cats))
        return d

    def step_build(self):
        with self.j.step('build', 'lexicographer') as s:
            params = self.params()
            d = self.build(params)
            s.out = {'dir': d, 'params': params}
            self.j.fact('build_params', params)
            self.j.fact('data', {'categories': len(sources.read_lines(os.path.join(d, 'categories.txt'))),
                                 'function words': len(sources.read_lines(os.path.join(d, 'function_words.txt'))),
                                 'dictionary words': len(sources.read_lines(os.path.join(d, 'dictionary.txt'))),
                                 'foreign forms': len(sources.read_lines(os.path.join(d, 'foreign_words.txt'))),
                                 'suffixes': len(sources.read_lines(os.path.join(d, 'suffixes.txt')))
                                 if os.path.exists(os.path.join(d, 'suffixes.txt')) else 0,
                                 'injection phrases': len(sources.read_lines(os.path.join(d, 'injection_phrases.txt')))
                                 if os.path.exists(os.path.join(d, 'injection_phrases.txt')) else 0})

    # ------------------------------------------------------------ evaluator

    def step_measure(self):
        """Rules of the language checked on text: what the model claimed vs what the corpus shows."""
        with self.j.step('measure', 'evaluator') as s:
            train, _, counts = self.material()
            prof = self.j.state['facts']['profile']
            words = [w for w, n in counts.items() if n >= 2]
            m = {'distinct words (TRAIN, count >= 2)': len(words),
                 'mean word length (tokens)': round(sum(len(w) * n for w, n in counts.items()) / max(sum(counts.values()), 1), 2)}
            vh = prof.get('vowel_harmony')
            if isinstance(vh, dict) and vh.get('front') and vh.get('back'):
                def mixed(ws):
                    ws = [w for w in ws if len(w) >= 4]
                    bad = sum(1 for w in ws if set(w) & set(vh['front']) and set(w) & set(vh['back']))
                    return round(bad / max(len(ws), 1), 3)
                m['vowel harmony: words mixing front and back vowels (own)'] = mixed(words)
                for c in self.j.state['facts'].get('neighbours', []):
                    nb = collections.Counter(w for p in sources.read_lines(self.p('material', 'nb_%s.txt' % c))
                                             for w in sources.words_of(p))
                    m['vowel harmony: words mixing (%s)' % c] = mixed([w for w, n in nb.items() if n >= 2])
            sup = self.j.state['facts']['suffixes']
            m['model suffixes supported by >= 20 corpus stems'] = '%d of %d' % (
                sum(1 for v in sup['model'].values() if v >= 20), len(sup['model']))
            m['top corpus endings'] = ', '.join(list(sup['corpus'])[:25])
            s.out = m
            self.j.fact('measured', m)

    def tests(self):
        manifest = self.p('tests', 'manifest.tsv')
        if os.path.exists(manifest):
            return manifest
        _, holdout, _ = self.material()
        nbs = {c: sources.read_lines(self.p('material', 'nb_%s.txt' % c)) for c in self.j.state['facts']['neighbours']}
        inj = json.load(open(self.p('material', 'injections.json'), encoding='utf-8'))
        d = self.lang_dir(self.params())
        listed = set(sources.read_lines(os.path.join(d, 'dictionary.txt')))
        return evaluate.build_tests(self.p('tests'), holdout, nbs, inj['test_en'], inj['test_native'], listed,
                                    self.extra)

    def measure(self, name, params, overrides, plugins=()):
        d = self.build(params)
        ov = {'nsa.cache-dir': self.p('detectors')}
        ov.update(overrides)
        out = self.p('evals', file_name(name) + '.jsonl')
        os.makedirs(os.path.dirname(out), exist_ok=True)
        rows, summary = evaluate.run_java(d, self.tests(), out, ov, plugins)
        if summary.get('jvmCrashes'):
            self.j.event('jvm-crash-repeated', name=name)
        m = evaluate.metrics(rows, summary)
        self.log('%-28s score %.4f  own %.1f%%  nb max %.1f%%  fp %.1f%%  recall %s  %s w/s' % (
            name, m['score'], 100 * m['target_native'], 100 * m['neighbour_max'], 100 * m['target_fp'],
            {k: round(v, 2) for k, v in m['recall'].items()}, m['wordsPerSecond']))
        return m

    def try_change(self, name, change):
        """One experiment: `change` = {'params': {...}} and/or {'config': {...}} on top of the best so far."""
        best = self.j.state['best']
        params = dict(best['change']['params'] if best else self.params())
        config = dict(best['change']['config'] if best else {})
        plugins = list(best['change'].get('plugins', [])) if best else []
        params.update(change.get('params', {}))
        config.update(change.get('config', {}))
        plugins += change.get('plugins', [])
        full = {'params': params, 'config': config, 'plugins': plugins}
        if any(e['change'] == full for e in self.j.state['experiments']):
            return False
        try:
            m = self.measure(name, params, config, plugins)
        except Exception as e:
            # a failed experiment is a row of the journal, not only an event: the advisor's proposals failed on
            # every run (a ':' in the file name) and the journal said only "proposed 5, kept 0"
            self.j.failed(name, full, e)
            self.failed.append(name)
            self.log('%-28s FAILED: %s' % (name, error_line(e)[:200] if str(e).strip() else type(e)))
            return False
        kept = evaluate.better(m, best['metrics'] if best else None, tol_nb=self.tol_nb, tol_recall=self.tol_recall)
        note = ''
        if not kept and best and m['score'] > best['metrics']['score']:
            b = best['metrics']
            if m['neighbour_max'] > b['neighbour_max'] + self.tol_nb:
                note = 'score up, but a neighbour reads more native (+%.1f pp)' % (100 * (m['neighbour_max'] - b['neighbour_max']))
            elif m['target_fp'] > b['target_fp'] + 0.01:
                note = 'score up, but more false alarms'
            elif evaluate.recall_drop(m, b) > self.tol_recall:
                note = 'score up, but an attack is caught less (-%.0f pp)' % (100 * evaluate.recall_drop(m, b))
            else:
                note = 'gain below the noise threshold'
        self.j.experiment(name, full, m, kept, note)
        return kept

    def step_baseline(self):
        with self.j.step('baseline', 'evaluator') as s:
            self.try_change('baseline', {'params': self.params(), 'config': {}})
            s.out = {'score': self.j.state['best']['metrics']['score']}

    def step_tune(self):
        """Greedy, one knob at a time, each value measured against the best so far."""
        with self.j.step('tune', 'evaluator') as s:
            n0 = len(self.j.state['experiments'])
            for pos in ('category-dataset', 'dictionary', 'foreign-dict', 'typo'):
                stages = ','.join(x + (',affix' if x == pos else '') for x in DEFAULT_STAGES.split(','))
                self.try_change('affix after ' + pos, {'config': {'stages': stages}})
            if 'affix' in self.best_config().get('stages', ''):
                for k, vals in (('affix.min-stem', ['2', '4']), ('affix.max-strips', ['1', '3'])):
                    for v in vals:
                        self.try_change('%s=%s' % (k, v), {'config': {k: v}})
                for sfx in ('corpus', 'model'):
                    if sfx == 'model' and not self.j.state['facts'].get('suffixes', {}).get('model'):
                        continue  # no model, no model endings: an empty suffixes.txt would only fail
                    self.try_change('suffixes ' + sfx, {'params': {'suffixes': sfx}})
            for size in (10000, 60000):
                self.try_change('dictionary %d' % size, {'params': {'dict_size': size}})
            for n in (10000, 40000):
                self.try_change('foreign lists %d per language' % n, {'params': {'foreign_per_language': n}})
            for k, vals in (('injection.unknown-suspicious', ['false']), ('injection.min-run', ['4', '5']),
                            ('typo.max-distance', ['1']), ('router.short-max-len', ['3', '5']), ('nsa.min-fits', ['2'])):
                for v in vals:
                    self.try_change('%s=%s' % (k, v), {'config': {k: v}})
            s.out = {'experiments': len(self.j.state['experiments']) - n0,
                     'score': self.j.state['best']['metrics']['score'], 'best': self.j.state['best']['name']}

    def best_config(self):
        b = self.j.state['best']
        return b['change']['config'] if b else {}

    # ------------------------------------------------------------ engineer

    def classify_words(self, words, tag):
        b = self.j.state['best']
        d = self.build(b['change']['params'])
        src = self.p('evals', 'words_%s.txt' % tag)
        out = self.p('evals', 'words_%s.tsv' % tag)
        os.makedirs(os.path.dirname(src), exist_ok=True)
        with open(src, 'w', encoding='utf-8', newline='\n') as f:
            f.write('\n'.join(words) + '\n')
        ov = {'nsa.cache-dir': self.p('detectors')}
        ov.update(b['change']['config'])
        evaluate.run_main('org.madatalk.examples.ClassifyWords', [os.path.abspath(d), src, out] +
                          ['%s=%s' % kv for kv in sorted(ov.items())], b['change'].get('plugins', []), self.p('evals'))
        with open(out, encoding='utf-8') as f:
            return [line.rstrip('\n').split('\t') for line in f if line.strip()]

    def error_samples(self):
        """Errors the engineer may learn from: TRAIN words no list holds, and neighbour text after the paragraphs the
        test documents use. It used to read HOLDOUT and the tested paragraphs, i.e. the text its step is measured on."""
        _, _, own = self.material()
        d = self.build(self.j.state['best']['change']['params'])
        listed = set(sources.read_lines(os.path.join(d, 'dictionary.txt')))
        for f in glob.glob(os.path.join(d, 'words', '*.csv')):
            listed.update(line.split(',')[0] for line in sources.read_lines(f))
        unlisted = [w for w, n in own.most_common() if n >= 2 and len(w) >= 5 and w not in listed]
        nb = collections.Counter()
        first = evaluate.NEIGHBOUR_TEST_PARAGRAPHS
        for c in self.j.state['facts']['neighbours']:
            nb.update(w for p in sources.read_lines(self.p('material', 'nb_%s.txt' % c))[first:first + 200]
                      for w in sources.words_of(p) if len(w) >= 5)
        own_r = self.classify_words(unlisted[:1500], 'own')
        nb_r = self.classify_words([w for w, _ in nb.most_common(1500) if w not in own], 'nb')
        misses = ['%s %s %s' % (r[0], r[1], r[2]) for r in own_r if r[1] != 'NATIVE']
        fn = ['%s %s %s' % (r[0], r[1], r[2]) for r in nb_r if r[1] == 'NATIVE']
        return misses, fn, len(own_r), len(nb_r)

    def step_codegen(self):
        with self.j.step('codegen', 'engineer') as s:
            allowed = self.j.ask('codegen', 'May the model write Java word steps for this language (compiled and '
                                            'run on this machine, checked source)?', bool(self.llm), [True, False])
            results = []
            if allowed and self.llm:
                first = len(self.j.state['facts'].get('codegen', [])) + 1
                for attempt in range(first, first + self.max_codegen):
                    misses, fn, n_own, n_nb = self.error_samples()
                    prof = self.j.state['facts']['profile']
                    measured = '\n'.join('- %s: %s' % kv for kv in self.j.state['facts'].get('measured', {}).items())
                    r = codegen.write_stage(self.strong, self.name, prof.get('rules', []), measured, misses, fn,
                                            self.p('plugins'), attempt,
                                            previous=self.j.state['facts'].get('codegen', []))
                    rec = {'stage': r['stage'], 'idea': r.get('idea', ''), 'tries': r['tries'],
                           'misses': '%d/%d' % (len(misses), n_own), 'false_natives': '%d/%d' % (len(fn), n_nb)}
                    if not r['jar']:
                        rec['outcome'] = 'not compiled: ' + (r.get('error') or '')[:200]
                    else:
                        kept = False
                        for before in ('typo', 'router', 'foreign-dict'):
                            stages = self.best_config().get('stages', DEFAULT_STAGES)
                            if r['stage'] in stages.split(','):
                                break
                            new = ','.join(x if x != before else r['stage'] + ',' + x for x in stages.split(','))
                            kept = self.try_change('%s before %s' % (r['stage'], before),
                                                   {'config': {'stages': new}, 'plugins': [r['jar']]}) or kept
                        rec['outcome'] = 'kept' if kept else 'measured, not kept'
                    results.append(rec)
                    facts = self.j.state['facts'].get('codegen', [])
                    self.j.fact('codegen', facts + [rec])
            s.out = {'attempts': len(results), 'kept': sum(1 for r in results if r['outcome'] == 'kept')}

    # ------------------------------------------------------------ advisor

    ADVISE = """You tune a word-level language classifier for {name}. Experiments so far (JSON):
{experiments}
Best configuration: {best}
Knobs: config keys stages (comma list from: {stages_all}), affix.min-stem (1-6), affix.max-strips (1-4),
typo.max-distance (0-3), router.short-max-len (2-6), nsa.min-fits (1-3), injection.min-run (2-8),
injection.unknown-suspicious (true/false), injection.minority-gap (2-20); params dict_size (1000-100000),
foreign_per_language (1000-50000), suffixes (model, corpus, model+corpus, none), min_support (5-100).
Goal: raise score; the neighbours' native share and the false alarms must not rise.
Propose up to {n} NEW experiments as ONE JSON list: [{{"name": "...", "why": "...", "config": {{...}}, "params": {{...}}}}]."""

    def step_advise(self, n=5):
        with self.j.step('advise', 'advisor') as s:
            if not self.llm:
                s.out = {'skipped': 'no model'}
                return
            exps = [{'name': e['name'], 'change': e['change'], 'kept': e['kept'],
                     'score': e['metrics']['score'], 'own': round(e['metrics']['target_native'], 4),
                     'nb_max': round(e['metrics']['neighbour_max'], 4), 'fp': round(e['metrics']['target_fp'], 4)}
                    for e in self.j.state['experiments']]
            stages_all = DEFAULT_STAGES + ',affix' + ''.join(
                ',' + c['stage'] for c in self.j.state['facts'].get('codegen', []) if c.get('outcome') == 'kept')
            raw = self.strong.ask(self.ADVISE.format(name=self.name, experiments=json.dumps(exps, ensure_ascii=False)[:20000],
                                                  best=json.dumps(self.j.state['best']['change'], ensure_ascii=False),
                                                  stages_all=stages_all, n=n), 'advise', max_tokens=3000)
            props = json_items(raw)
            kept, failed0, measured0 = 0, len(self.failed), len(self.j.state['experiments'])
            for p in props[:n]:
                if not isinstance(p, dict):
                    continue
                cfg, prm = p.get('config') or {}, p.get('params') or {}
                if not isinstance(cfg, dict) or not isinstance(prm, dict):
                    continue
                cfg = {k: str(v).lower() if isinstance(v, bool) else str(v) for k, v in cfg.items()}
                if not cfg and not prm:
                    continue
                kept += bool(self.try_change('advisor: ' + str(p.get('name', '?'))[:60], {'config': cfg, 'params': prm}))
            s.out = {'proposed': len(props), 'measured': len(self.j.state['experiments']) - measured0,
                     'failed': len(self.failed) - failed0, 'kept': kept}

    # ------------------------------------------------------------ publisher

    def step_final(self):
        with self.j.step('final', 'publisher') as s:
            b = self.j.state['best']
            src = self.build(b['change']['params'])
            dst = self.p('final', self.key)
            if os.path.exists(dst):
                shutil.rmtree(dst)
            shutil.copytree(src, dst)
            with open(os.path.join(self.p('final'), 'config.properties'), 'w', encoding='utf-8', newline='\n') as f:
                f.write('# the configuration the agent measured best (LanguageConfig keys)\n')
                f.write('language=%s\n' % self.key)
                for k, v in sorted({**file_switches(dst), **b['change']['config']}.items()):
                    f.write('%s=%s\n' % (k, v))
            for old in glob.glob(self.p('final', '*.jar')):  # a jar of an earlier publish is not part of this one
                os.remove(old)
            for jar in b['change'].get('plugins', []):
                shutil.copy(jar, self.p('final'))
            s.out = {'dir': dst, 'config': b['change']['config'], 'plugins': len(b['change'].get('plugins', []))}

    STEPS = ['fetch-target', 'profile', 'fetch-neighbours', 'foreign-lists', 'categories', 'injections', 'build',
             'measure', 'baseline', 'tune', 'codegen', 'advise', 'final']

    def reset_from(self, first):
        """Run again from `first`: later steps are forgotten, and so is what was made from their output — the built
        language directories (named by parameters, not by material) and the test documents (they hold the neighbours'
        text and the translated attacks). A shared test set (`--tests-from`) stays."""
        self.j.reset_from(self.STEPS, first, 'baseline')
        if self.STEPS.index(first) <= self.STEPS.index('build'):
            shutil.rmtree(self.p('builds'), ignore_errors=True)
        if self.STEPS.index(first) <= self.STEPS.index('injections') and not os.path.exists(self.p('tests', SHARED)):
            shutil.rmtree(self.p('tests'), ignore_errors=True)

    def run_all(self, only=None, redo=()):
        for name in self.STEPS:
            if only and name not in only:
                continue
            if self.j.done(name) and name not in redo:
                continue
            self.log('== %s' % name)
            getattr(self, 'step_' + name.replace('-', '_'))()


def _write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path + '.tmp', 'w', encoding='utf-8') as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
    os.replace(path + '.tmp', path)
