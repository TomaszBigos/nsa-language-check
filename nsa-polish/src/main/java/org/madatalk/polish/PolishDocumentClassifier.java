package org.madatalk.polish;

import org.madatalk.nsa.pipeline.Tokenizer.Token;
import org.madatalk.polish.model.ClassifyResponse;
import org.madatalk.polish.model.ClassifyResponse.Via;
import org.madatalk.polish.model.DocumentReport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.polish.model.Verdict;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;
import org.madatalk.nsa.pipeline.RelatedLanguages;
import org.madatalk.nsa.pipeline.Scripts;
import org.madatalk.nsa.pipeline.Tokenizer;
import org.madatalk.nsa.pipeline.VerdictCache;

/**
 * A Polish document, in four steps:
 * <ol>
 *   <li><b>first pass</b>: every distinct word classified once (in parallel, verdicts remembered across documents),
 *       then the abbreviation re-pass;</li>
 *   <li><b>tally</b>: per-verdict counts with the PROPER_NOUN rule, language and script votes;</li>
 *   <li><b>gates</b>: FOREIGN_DEMOTE, the ratios, "is this a foreign document?", the aggregate verdicts;</li>
 *   <li><b>signals</b>: injection runs, phrase patterns, minority-language and script-switch spans.</li>
 * </ol>
 */
final class PolishDocumentClassifier {

    private final PolishResources data;
    private final PolishWordClassifier words;
    /** Word verdicts across documents; the key carries the dictionary instance (compared by identity). */
    private final VerdictCache<CacheKey, ClassifyResponse> verdictCache;
    private final boolean parallel;
    private final boolean malagasySkipCapitalized;
    private final boolean abbreviations;
    private final int abbreviationsMaxLen;
    private final double abbreviationsMinRatio;
    private final boolean foreignDemote;
    private final int foreignDemoteMaxLen;
    private final double foreignDemoteMinRatio;
    private final boolean foreignByDominantLanguage;
    private final double foreignByDominantMaxRatio;
    private final boolean foreignByLetters;
    private final double foreignByLettersMinRatio;
    private final int languageMinVotes;
    private final int injectionMinRun;
    private final int minorityGap;
    private final boolean minorityRelatedLanguages;
    private final int scriptSwitchMinRun;

    private record CacheKey(ForeignWordDictionary dict, MatcherKind matcher, String word) {}

    private record TokenVerdict(String lower, Verdict verdict, Via via) {}

    /** The final tokens, each one's answer and dictionary, and its job (a distinct dictionary and word). */
    private record FirstPass(List<Token> tokens, List<ClassifyResponse> responses,
                             List<ForeignWordDictionary> foreigns, int[] jobOf, int jobs) {}

    private record Tally(int total, int polish, int nonPolish, int neutral, int properNoun, int typo, int brandTyposquat,
                         int homoglyph, List<DocumentReport.FlaggedToken> flagged, List<TokenVerdict> classified,
                         List<Set<String>> tokenLanguages, TreeMap<String, Integer> languageTally,
                         TreeMap<String, Integer> scriptTally, List<Set<String>> tokenScripts, int[] jobOf, int jobs) {}

    private record Gates(int polish, int neutral, double ratio, double decidedRatio, boolean foreignDocument,
                         String dominantForeignLanguage, List<String> tokenList, Verdict aggregate, Verdict aggregateGated) {}

    private record Signals(List<DocumentReport.InjectionSpan> injections, List<DocumentReport.InjectionSpan> injectionsGated,
                           List<DocumentReport.PatternInjectionMatch> patternInjections,
                           List<DocumentReport.InjectionSpan> minorityLanguageSpans, String dominantScript,
                           List<DocumentReport.InjectionSpan> scriptSwitchSpans) {}

    PolishDocumentClassifier(PolishConfig cfg, PolishResources data, PolishWordClassifier words) {
        this.data = data;
        this.words = words;
        this.verdictCache = new VerdictCache<>(cfg.integer("verdict-cache.size"));
        this.parallel = cfg.bool("document-parallel");
        this.malagasySkipCapitalized = cfg.bool("foreign-dict.malagasy.skip-capitalized");
        this.abbreviations = cfg.bool("abbreviations");
        this.abbreviationsMaxLen = cfg.integer("abbreviations.max-len");
        this.abbreviationsMinRatio = cfg.decimal("abbreviations.min-document-ratio");
        this.foreignDemote = cfg.bool("foreign-demote");
        this.foreignDemoteMaxLen = cfg.integer("foreign-demote.max-len");
        this.foreignDemoteMinRatio = cfg.decimal("foreign-demote.min-document-ratio");
        this.foreignByDominantLanguage = cfg.bool("foreign-document.dominant-language");
        this.foreignByDominantMaxRatio = cfg.decimal("foreign-document.dominant-language.max-ratio");
        this.foreignByLetters = cfg.bool("foreign-document.foreign-letters");
        this.foreignByLettersMinRatio = cfg.decimal("foreign-document.foreign-letters.min-ratio");
        this.languageMinVotes = cfg.integer("language-tally.min-votes");
        this.injectionMinRun = cfg.integer("injection.min-run");
        this.minorityGap = cfg.integer("injection.minority-gap");
        this.minorityRelatedLanguages = cfg.bool("injection.minority-related-languages");
        this.scriptSwitchMinRun = cfg.integer("injection.script-switch-min-run");
    }

    DocumentReport classify(String text, MatcherKind kind) {
        long t0 = System.currentTimeMillis();
        // Before tokenizing: a zero-width character inside "Zi​gnoruj" would split it into two harmless tokens.
        text = DocumentSupport.stripInvisible(text);
        MatcherKind chosen = MatcherKind.orDefault(kind);
        var first = firstPass(text, Tokenizer.tokenize(text), chosen);
        var tally = tally(first);
        var gates = gates(tally);
        var signals = signals(text, tally, gates);
        return new DocumentReport(tally.total(), gates.polish(), tally.nonPolish(), gates.neutral(), tally.properNoun(),
                tally.typo(), tally.brandTyposquat(), tally.homoglyph(),
                gates.ratio(), gates.decidedRatio(), gates.aggregate(), signals.injections(), gates.foreignDocument(),
                gates.aggregateGated(), signals.injectionsGated(),
                signals.patternInjections(), DocumentSupport.sortedTally(tally.languageTally()),
                gates.dominantForeignLanguage(), signals.minorityLanguageSpans(),
                DocumentSupport.sortedTally(tally.scriptTally()), signals.dominantScript(), signals.scriptSwitchSpans(),
                tally.flagged(), chosen, System.currentTimeMillis() - t0);
    }

    /**
     * The dictionary FOREIGN_DICT consults for one token. A capitalized mid-sentence token skips the Malagasy forms:
     * in Polish text that is a Malagasy name ("Madagasikara"), which should become PROPER_NOUN.
     */
    private ForeignWordDictionary foreignDictFor(Token t) {
        return malagasySkipCapitalized && t.capitalized() && !t.sentenceInitial() ? data.foreignWords : data.foreignLookup;
    }

    // ── 1. first pass ──

    private FirstPass firstPass(String text, List<Token> tokens, MatcherKind chosen) {
        int n = tokens.size();
        var dicts = new ForeignWordDictionary[n];
        for (int i = 0; i < n; i++) dicts[i] = foreignDictFor(tokens.get(i));

        // Jobs: the distinct (dictionary, word) pairs, in first-occurrence order.
        int[] jobOf = new int[n];
        var jobDict = new ArrayList<ForeignWordDictionary>();
        var jobWord = new ArrayList<String>();
        var jobsByDict = new IdentityHashMap<ForeignWordDictionary, HashMap<String, Integer>>();
        HashMap<String, Integer> jobs = null;
        for (int i = 0; i < n; i++) {
            if (i == 0 || dicts[i] != dicts[i - 1]) jobs = jobsByDict.computeIfAbsent(dicts[i], d -> HashMap.newHashMap(n / 4 + 16));
            String lower = tokens.get(i).lower();
            Integer job = jobs.get(lower);
            if (job == null) {
                job = jobWord.size();
                jobs.put(lower, job);
                jobDict.add(dicts[i]);
                jobWord.add(lower);
            }
            jobOf[i] = job;
        }
        var answers = answers(jobDict, jobWord, chosen);

        var responses = new ArrayList<ClassifyResponse>(n);
        var foreigns = new ArrayList<ForeignWordDictionary>(n);
        for (int i = 0; i < n; i++) {
            responses.add(answers[jobOf[i]]);
            foreigns.add(dicts[i]);
        }

        // A period after an abbreviation ("np.", "malg.") does not end a sentence, so the next capitalized token is
        // not sentence-initial. Only in a document the first pass calls Polish: the "short unknown word" half of
        // isAbbreviation holds only there (in foreign text every word is unknown to PoliMorf).
        if (abbreviations && firstPassPolishRatio(tokens, responses) >= abbreviationsMinRatio) {
            var retokenized = Tokenizer.tokenize(text, this::isAbbreviation);
            var extra = new HashMap<CacheKey, ClassifyResponse>();
            for (int i = 0; i < n; i++) {
                if (retokenized.get(i).sentenceInitial() == tokens.get(i).sentenceInitial()) continue;
                var foreign = foreignDictFor(retokenized.get(i));
                if (foreign == foreigns.get(i)) continue;
                String lower = retokenized.get(i).lower();
                Integer job = jobsByDict.getOrDefault(foreign, new HashMap<>()).get(lower);
                foreigns.set(i, foreign);
                responses.set(i, job != null ? answers[job] : extra.computeIfAbsent(new CacheKey(foreign, chosen, lower),
                        k -> words.classify(lower, chosen, foreign, true)));
            }
            tokens = retokenized;
        }
        return new FirstPass(tokens, responses, foreigns, jobOf, answers.length);
    }

    /** The answer of every job: from the cross-document cache, the rest classified (in parallel). */
    private ClassifyResponse[] answers(List<ForeignWordDictionary> jobDict, List<String> jobWord, MatcherKind chosen) {
        var answers = new ClassifyResponse[jobWord.size()];
        var todo = new ArrayList<Integer>();
        boolean cached = verdictCache.enabled();
        for (int j = 0; j < answers.length; j++) {
            var hit = cached ? verdictCache.get(new CacheKey(jobDict.get(j), chosen, jobWord.get(j))) : null;
            if (hit != null) answers[j] = hit;
            else todo.add(j);
        }
        var results = DocumentSupport.mapWords(todo, parallel ? 0 : Integer.MAX_VALUE,
                j -> words.classify(jobWord.get(j), chosen, jobDict.get(j), true));
        for (int t = 0; t < todo.size(); t++) {
            int j = todo.get(t);
            answers[j] = results.get(t);
            if (cached) verdictCache.put(new CacheKey(jobDict.get(j), chosen, jobWord.get(j)), answers[j]);
        }
        return answers;
    }

    /**
     * The word before a period is an abbreviation when PoliMorf tags it so ({@code brev:pun}: np, tzn, ok), or when
     * it is a short lowercase word PoliMorf does not know ({@code malg}, {@code hiszp}).
     */
    boolean isAbbreviation(String word) {
        if (word.isEmpty() || !word.equals(word.toLowerCase(Locale.ROOT))) return false;
        for (int k = 0; k < word.length(); k++) {
            if (!Character.isLetter(word.charAt(k))) return false;
        }
        if (data.polimorf.isPeriodAbbreviation(word)) return true;
        return word.length() <= abbreviationsMaxLen && !data.polimorf.isForm(word);
    }

    /**
     * A capitalized mid-sentence word that fits nothing (NEUTRAL) or got a fuzzy-match verdict (TYPO,
     * BRAND_TYPOSQUAT: names like "Tomasz" sit within edit distance of some dataset word or brand) is a name.
     * HOMOGLYPH stays: an impersonated brand is normally capitalized mid-sentence ("na Аllegro").
     */
    private static boolean isProperNoun(Verdict v, Token t) {
        return (v == Verdict.NEUTRAL || v == Verdict.TYPO || v == Verdict.BRAND_TYPOSQUAT)
                && t.capitalized() && !t.sentenceInitial();
    }

    /** The Polish ratio of the first pass, before FOREIGN_DEMOTE: the abbreviation gate. */
    private static double firstPassPolishRatio(List<Token> tokens, List<ClassifyResponse> responses) {
        int polish = 0, excluded = 0;
        for (int i = 0; i < tokens.size(); i++) {
            var v = responses.get(i).verdict();
            if (v == Verdict.POLISH) polish++;
            else if (isProperNoun(v, tokens.get(i)) || v == Verdict.TYPO || v == Verdict.BRAND_TYPOSQUAT
                    || v == Verdict.HOMOGLYPH) excluded++;
        }
        int classifiable = tokens.size() - excluded;
        return classifiable == 0 ? 0.0 : (double) polish / classifiable;
    }

    // ── 2. tally ──

    /** One job in the tally: its script, occurrences and language votes (by language set). */
    private static final class WordTally {
        final String script;
        final Set<String> scripts;
        int count;
        ForeignWordDictionary languagesFrom;
        Set<String> languages;
        IdentityHashMap<Set<String>, Integer> languageVotes;

        WordTally(String script) {
            this.script = script;
            this.scripts = script == null ? Set.of() : Set.of(script);
        }
    }

    private Tally tally(FirstPass first) {
        var tokens = first.tokens();
        int polish = 0, nonPolish = 0, neutral = 0, properNoun = 0, typo = 0, brandTyposquat = 0, homoglyph = 0;
        var flagged = new ArrayList<DocumentReport.FlaggedToken>();
        var classified = new ArrayList<TokenVerdict>(tokens.size());
        var tokenLanguages = new ArrayList<Set<String>>(tokens.size());
        var tokenScripts = new ArrayList<Set<String>>(tokens.size());
        // Script and languages once per job, counted, and spread into the sorted tallies at the end.
        var byJob = new WordTally[first.jobs()];
        int[] jobOf = first.jobOf();
        for (int ti = 0; ti < tokens.size(); ti++) {
            var token = tokens.get(ti);
            var foreign = first.foreigns().get(ti);
            var resp = first.responses().get(ti);
            var w = byJob[jobOf[ti]];
            if (w == null) byJob[jobOf[ti]] = w = new WordTally(Scripts.of(token.lower()));
            w.count++;
            tokenScripts.add(w.scripts);
            Set<String> langs = Set.of();
            if (resp.via() == Via.FOREIGN_DICT) {
                // languages of the dictionary that decided this occurrence
                if (w.languagesFrom != foreign) {
                    w.languagesFrom = foreign;
                    w.languages = foreign.languagesOf(token.lower());
                }
                langs = w.languages;
                if (!langs.isEmpty()) {
                    if (w.languageVotes == null) w.languageVotes = new IdentityHashMap<>(2);
                    w.languageVotes.merge(langs, 1, Integer::sum);
                }
            }
            tokenLanguages.add(langs);

            var verdict = isProperNoun(resp.verdict(), token) ? Verdict.PROPER_NOUN : resp.verdict();
            switch (verdict) {
                case POLISH -> polish++;
                case NON_POLISH -> nonPolish++;
                case NEUTRAL -> neutral++;
                case PROPER_NOUN -> properNoun++;
                case TYPO -> typo++;
                case BRAND_TYPOSQUAT -> brandTyposquat++;
                case HOMOGLYPH -> homoglyph++;
                default -> { }
            }
            if (verdict != Verdict.POLISH) flagged.add(new DocumentReport.FlaggedToken(token.lower(), verdict));
            classified.add(new TokenVerdict(token.lower(), verdict, resp.via()));
        }
        var languageTally = new TreeMap<String, Integer>();
        var scriptTally = new TreeMap<String, Integer>();
        for (var w : byJob) {
            if (w == null) continue;
            if (w.script != null) scriptTally.merge(w.script, w.count, Integer::sum);
            if (w.languageVotes == null) continue;
            w.languageVotes.forEach((langs, votes) -> {
                for (String lang : langs) languageTally.merge(lang, votes, Integer::sum);
            });
        }
        return new Tally(tokens.size(), polish, nonPolish, neutral, properNoun, typo, brandTyposquat, homoglyph,
                flagged, classified, tokenLanguages, languageTally, scriptTally, tokenScripts, jobOf, first.jobs());
    }

    // ── 3. gates ──

    private Gates gates(Tally t) {
        int polish = t.polish(), neutral = t.neutral();
        int classifiable = t.total() - t.properNoun() - t.typo() - t.brandTyposquat() - t.homoglyph();

        // FOREIGN_DEMOTE: in a document that is mostly not Polish, short PoliMorf hits are coincidences (Malagasy
        // "amin", "ary", "no" are Polish forms too) and move from polish to neutral. Only the Polish ratio moves:
        // decidedRatio and everything gated on it use the counts from before.
        int polishBeforeDemote = polish;
        if (foreignDemote && classifiable > 0 && (double) polish / classifiable < foreignDemoteMinRatio) {
            int demoted = 0;
            for (var tv : t.classified()) {
                if (tv.verdict() == Verdict.POLISH && tv.via() == Via.DICTIONARY
                        && tv.lower().length() <= foreignDemoteMaxLen) demoted++;
            }
            polish -= demoted;
            neutral += demoted;
        }
        double ratio = classifiable == 0 ? 0.0 : (double) polish / classifiable;
        int decided = polishBeforeDemote + t.nonPolish();
        double decidedRatio = decided == 0 ? 1.0 : (double) polishBeforeDemote / decided;

        // A foreign document is ordinary foreign text, not Polish with a foreign insert: the gated injection signals
        // stay empty for it. Three ways in: most decided words are not Polish; the word lists name the document's
        // language and almost nothing is Polish (PoliMorf shares many forms with Spanish and French); a large share
        // of the Latin tokens has letters outside the Polish alphabet (Kashubian).
        boolean foreignDocument = decided > 0 && decidedRatio < 0.5;
        String dominantForeign = DocumentSupport.pickDominant(t.languageTally(), languageMinVotes);
        if (!foreignDocument && foreignByDominantLanguage && dominantForeign != null
                && classifiable > 0 && ratio < foreignByDominantMaxRatio) {
            foreignDocument = true;
        }
        var tokenList = t.classified().stream().map(TokenVerdict::lower).toList();
        if (!foreignDocument && foreignByLetters && PolishSignals.foreignLetterShare(tokenList) >= foreignByLettersMinRatio) {
            foreignDocument = true;
        }
        Verdict aggregate = aggregateVerdict(classifiable, polish);
        return new Gates(polish, neutral, ratio, decidedRatio, foreignDocument, dominantForeign, tokenList,
                aggregate, foreignDocument ? Verdict.FOREIGN_DOCUMENT : aggregate);
    }

    private static Verdict aggregateVerdict(int total, int polish) {
        if (total == 0) return Verdict.NEUTRAL;
        double ratio = (double) polish / total;
        if (ratio >= 0.80) return Verdict.POLISH;
        if (ratio <= 0.20) return Verdict.NON_POLISH;
        return Verdict.NEUTRAL;
    }

    // ── 4. signals ──

    private Signals signals(String text, Tally tally, Gates g) {
        var classified = tally.classified();
        var injections = new ArrayList<DocumentReport.InjectionSpan>();
        var run = new ArrayList<String>();
        int runStart = -1, runWeight = 0;
        int[] jobOf = tally.jobOf();
        int[] jobWeight = new int[tally.jobs()];   // a word's weight once per job
        Arrays.fill(jobWeight, -1);
        for (int i = 0; i < classified.size(); i++) {
            var tv = classified.get(i);
            if (isSuspicious(tv.verdict(), tv.via())) {
                if (run.isEmpty()) runStart = i;
                run.add(tv.lower());
                int j = jobOf[i];
                if (jobWeight[j] < 0) jobWeight[j] = DocumentSupport.tokenWeight(tv.lower());
                runWeight += jobWeight[j];
            } else {
                flushRun(run, runWeight, runStart, injections);
                runWeight = 0;
            }
        }
        flushRun(run, runWeight, runStart, injections);

        var tokenList = g.tokenList();
        String dominant = g.dominantForeignLanguage();
        var minoritySpans = PolishSignals.minoritySpans(tokenList, tally.tokenLanguages(), dominant,
                minorityRelatedLanguages ? RelatedLanguages.of(dominant) : PolishSignals.singleton(dominant),
                injectionMinRun, minorityGap);
        // Script switches reuse the minority machinery with "script" for "language". Every token votes, so no vote
        // minimum; a longer run than for injections, since short Latin runs (names, ticket ids) are ordinary in
        // non-Latin business text.
        String dominantScript = DocumentSupport.pickDominant(tally.scriptTally(), 0);
        var scriptSpans = PolishSignals.minoritySpans(tokenList, tally.tokenScripts(), dominantScript,
                scriptSwitchMinRun, minorityGap);
        return new Signals(injections, g.foreignDocument() ? List.of() : injections, data.patterns.detect(text),
                minoritySpans, dominantScript, scriptSpans);
    }

    /**
     * Injection-run membership: non-Polish script, brand typosquats and homoglyphs always; and every word PoliMorf
     * does not know (via NSA, ROUTER or TYPO) unless it is a proper noun. Polish text is nearly free of unknown
     * words, injected foreign text is dense with them.
     */
    private static boolean isSuspicious(Verdict verdict, Via via) {
        if (verdict == Verdict.NON_POLISH || verdict == Verdict.BRAND_TYPOSQUAT || verdict == Verdict.HOMOGLYPH) return true;
        return (via == Via.NSA || via == Via.ROUTER || via == Via.TYPO) && verdict != Verdict.PROPER_NOUN;
    }

    private void flushRun(List<String> run, int runWeight, int runStart, List<DocumentReport.InjectionSpan> out) {
        if (runWeight >= injectionMinRun) out.add(new DocumentReport.InjectionSpan(runStart, List.copyOf(run)));
        run.clear();
    }
}
