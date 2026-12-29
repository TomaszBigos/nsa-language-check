package org.madatalk.malagasy;

import org.madatalk.nsa.pipeline.Tokenizer.Token;
import org.madatalk.malagasy.model.MalagasyClassifyResponse;
import org.madatalk.malagasy.model.MalagasyClassifyResponse.Via;
import org.madatalk.malagasy.model.MalagasyDocumentReport;
import org.madatalk.malagasy.model.MalagasyVerdict;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.RelatedLanguages;
import org.madatalk.nsa.pipeline.Scripts;
import org.madatalk.nsa.pipeline.Tokenizer;
import org.madatalk.nsa.pipeline.VerdictCache;

/**
 * A Malagasy document, in four steps:
 * <ol>
 *   <li><b>first pass</b>: every distinct word classified once (in parallel for long documents, verdicts remembered
 *       across documents);</li>
 *   <li><b>tally</b>: CONTEXT (short words the router abstained on, rescued by Malagasy neighbours), PROPER_NOUN,
 *       per-verdict counts, language votes;</li>
 *   <li><b>gates</b>: FOREIGN_DEMOTE, the ratios, "is this a foreign document?", the aggregate verdicts;</li>
 *   <li><b>signals</b>: injection runs, phrase patterns, invisible characters inside words, minority-language and
 *       script-switch spans.</li>
 * </ol>
 */
final class MalagasyDocumentClassifier {

    private static final Logger log = LoggerFactory.getLogger(MalagasyDocumentClassifier.class);

    /**
     * Fewer distinct words than this are classified on the caller's thread: for a short document the thread pool
     * costs more CPU than it saves time.
     */
    private static final int SEQUENTIAL_BELOW = 256;

    private final MalagasyResources data;
    private final MalagasyWordClassifier words;
    private final VerdictCache<CacheKey, MalagasyClassifyResponse> verdictCache;
    private final boolean parallel;
    private final boolean context;
    private final int contextWindow;
    private final double contextThreshold;
    private final int contextMinNeighbours;
    private final double contextMinDocumentRatio;
    private final boolean properNoun;
    private final boolean properNounExcludedFromRatio;
    private final boolean foreignDemote;
    private final int foreignDemoteMaxLen;
    private final double foreignDemoteMaxDocumentRatio;
    private final double foreignDocumentRatio;
    private final boolean oovSuspicious;
    private final boolean invisibleInWord;
    private final int injectionMinRun;
    private final int injectionMaxGap;
    private final boolean minorityRelatedLanguages;
    private final int scriptSwitchMinRun;
    private final int languageMinVotes;

    private record CacheKey(MatcherKind matcher, boolean shortForeign, String word) {}

    /** Each token's verdict and stage, and its job (a distinct word and SHORT_FOREIGN flag). */
    private record FirstPass(List<MalagasyVerdict> verdicts, List<Via> vias, int firstPassMalagasy, int[] jobOf, int jobs) {}

    private record Tally(int total, BitSet rescued, int malagasy, int nonMalagasy, int neutral, int homoglyph,
                         int brandTyposquat, int properNoun, List<MalagasyDocumentReport.FlaggedToken> flagged,
                         List<Boolean> hard, List<Boolean> soft, List<Set<String>> tokenLanguages,
                         LinkedHashMap<String, Integer> languageTally, LinkedHashMap<String, Integer> viaTally) {}

    private record Gates(int malagasy, int neutral, double ratio, double decidedRatio, MalagasyVerdict aggregate,
                         boolean foreignDocument, MalagasyVerdict aggregateGated) {}

    private record Signals(List<MalagasyDocumentReport.InjectionSpan> injections,
                           List<MalagasyDocumentReport.InjectionSpan> injectionsGated,
                           List<MalagasyDocumentReport.PatternInjectionMatch> patternInjections,
                           LinkedHashMap<String, Integer> scriptTally, String dominantForeignLanguage,
                           List<MalagasyDocumentReport.InjectionSpan> minorityLanguageSpans, String dominantScript,
                           List<MalagasyDocumentReport.InjectionSpan> scriptSwitchSpans) {}

    MalagasyDocumentClassifier(MalagasyConfig cfg, MalagasyResources data, MalagasyWordClassifier words) {
        this.data = data;
        this.words = words;
        this.verdictCache = new VerdictCache<>(cfg.integer("verdict-cache.size"));
        this.parallel = cfg.bool("document-parallel");
        this.context = cfg.bool("context");
        this.contextWindow = cfg.integer("context.window");
        this.contextThreshold = cfg.decimal("context.threshold");
        this.contextMinNeighbours = cfg.integer("context.min-neighbours");
        this.contextMinDocumentRatio = cfg.decimal("context.min-document-ratio");
        this.properNoun = cfg.bool("proper-noun");
        this.properNounExcludedFromRatio = cfg.bool("proper-noun.exclude-from-ratio");
        this.foreignDemote = cfg.bool("foreign-demote");
        this.foreignDemoteMaxLen = cfg.integer("foreign-demote.max-len");
        this.foreignDemoteMaxDocumentRatio = cfg.decimal("foreign-demote.max-document-ratio");
        this.foreignDocumentRatio = cfg.decimal("injection.foreign-document-ratio");
        this.oovSuspicious = cfg.bool("injection.oov-suspicious");
        this.invisibleInWord = cfg.bool("injection.invisible-in-word");
        this.injectionMinRun = cfg.integer("injection.min-run");
        this.injectionMaxGap = cfg.integer("injection.max-gap");
        this.minorityRelatedLanguages = cfg.bool("injection.minority-related-languages");
        this.scriptSwitchMinRun = cfg.integer("injection.script-switch-min-run");
        this.languageMinVotes = cfg.integer("language-tally.min-votes");
        if (verdictCache.enabled() && cfg.bool("verdict-cache.warm")) warmVerdictCache();
    }

    MalagasyDocumentReport classify(String text, MatcherKind kind) {
        long t0 = System.currentTimeMillis();
        // An invisible character inside a word is itself evidence: read from the raw text. Then strip them all,
        // before tokenizing: "val​io" would otherwise be two harmless tokens.
        var invisible = invisibleInWord ? MalagasySignals.invisibleInWord(text)
                : List.<MalagasyDocumentReport.PatternInjectionMatch>of();
        text = DocumentSupport.stripInvisible(text);
        MatcherKind chosen = MatcherKind.orDefault(kind);
        var occurrences = Tokenizer.tokenize(text);
        var tokens = new ArrayList<String>(occurrences.size());
        for (var t : occurrences) tokens.add(t.lower());

        var first = firstPass(occurrences, chosen);
        var tally = tally(tokens, occurrences, first);
        var gates = gates(tokens, first, tally);
        var signals = signals(text, tokens, first, tally, gates, invisible);
        return new MalagasyDocumentReport(tally.total(), gates.malagasy(), tally.nonMalagasy(), gates.neutral(),
                tally.homoglyph(), tally.brandTyposquat(), tally.properNoun(), gates.ratio(), gates.decidedRatio(),
                gates.aggregate(), signals.injections(), signals.patternInjections(),
                gates.foreignDocument(), gates.aggregateGated(), signals.injectionsGated(),
                DocumentSupport.sortedTally(tally.languageTally()), signals.dominantForeignLanguage(),
                signals.minorityLanguageSpans(), DocumentSupport.sortedTally(signals.scriptTally()),
                signals.dominantScript(), signals.scriptSwitchSpans(), tally.viaTally(), tally.flagged(), chosen,
                System.currentTimeMillis() - t0);
    }

    /**
     * Whether SHORT_FOREIGN may decide this occurrence: not for a capitalized mid-sentence word (acronyms and names
     * on the English list, "CAT", "Jean", raised false alarms in Malagasy text).
     */
    static boolean shortForeignApplies(Token t) {
        return !(t.capitalized() && !t.sentenceInitial());
    }

    /**
     * Fills the cross-document cache, on a low-priority background thread, with the NSA answers for the words of
     * {@code warm_words.txt} (frequent words of the training corpora): a Malagasy document spends most of its time
     * in NSA, and the cache only helps from a word's second occurrence on. HAMMING only: warming a matcher builds the
     * indexes of every category it touches, and the traffic of the other one may never come.
     */
    private void warmVerdictCache() {
        var list = List.copyOf(MalagasyResources.loadWordList("/data/malagasy/warm_words.txt", false));
        if (list.isEmpty()) return;
        var t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            int stored = 0;
            for (String w : list) {
                var resp = words.classify(w, MatcherKind.HAMMING, true, true);
                if (resp.via() == Via.NSA) {
                    verdictCache.putPinned(new CacheKey(MatcherKind.HAMMING, true, w), resp);
                    stored++;
                }
            }
            log.info("Verdict cache warmed: {} NSA answers from {} words in {} ms",
                    stored, list.size(), System.currentTimeMillis() - t0);
        }, "verdict-cache-warm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    // ── 1. first pass ──

    private FirstPass firstPass(List<Token> occurrences, MatcherKind chosen) {
        int n = occurrences.size();
        int[] jobOf = new int[n];
        var jobWords = new ArrayList<String>();
        var jobShort = new ArrayList<Boolean>();
        var jobsPlain = new HashMap<String, Integer>();
        var jobsShortForeign = new HashMap<String, Integer>();
        for (int i = 0; i < n; i++) {
            var occurrence = occurrences.get(i);
            boolean sf = shortForeignApplies(occurrence);
            var jobs = sf ? jobsShortForeign : jobsPlain;
            Integer job = jobs.get(occurrence.lower());
            if (job == null) {
                job = jobWords.size();
                jobs.put(occurrence.lower(), job);
                jobWords.add(occurrence.lower());
                jobShort.add(sf);
            }
            jobOf[i] = job;
        }

        var answers = new MalagasyClassifyResponse[jobWords.size()];
        var todo = new ArrayList<Integer>();
        boolean cached = verdictCache.enabled();
        for (int j = 0; j < answers.length; j++) {
            var hit = cached ? verdictCache.get(new CacheKey(chosen, jobShort.get(j), jobWords.get(j))) : null;
            if (hit != null) answers[j] = hit;
            else todo.add(j);
        }
        var results = DocumentSupport.mapWords(todo, parallel ? SEQUENTIAL_BELOW : Integer.MAX_VALUE,
                j -> words.classify(jobWords.get(j), chosen, jobShort.get(j), true));
        for (int t = 0; t < todo.size(); t++) {
            int j = todo.get(t);
            answers[j] = results.get(t);
            if (cached) verdictCache.put(new CacheKey(chosen, jobShort.get(j), jobWords.get(j)), answers[j]);
        }

        var verdicts = new ArrayList<MalagasyVerdict>(n);
        var vias = new ArrayList<Via>(n);
        int firstPassMalagasy = 0;
        for (int i = 0; i < n; i++) {
            var resp = answers[jobOf[i]];
            verdicts.add(resp.verdict());
            vias.add(resp.via());
            if (resp.verdict() == MalagasyVerdict.MALAGASY) firstPassMalagasy++;
        }
        return new FirstPass(verdicts, vias, firstPassMalagasy, jobOf, answers.length);
    }

    // ── 2. tally ──

    private Tally tally(List<String> tokens, List<Token> occurrences, FirstPass first) {
        int total = tokens.size();
        var rescued = contextRescue(first, total);
        int malagasy = 0, nonMalagasy = 0, neutral = 0, homoglyph = 0, brandTyposquat = 0, properNouns = 0;
        var viaValues = Via.values();
        var viaCounts = new int[viaValues.length];
        var viaOrder = new ArrayList<Via>();
        // languages looked up once per job, counted per FOREIGN_DICT occurrence (every occurrence of a job has the
        // same stage: CONTEXT only rescues ROUTER words), tallied in job order
        var jobLanguages = new ArrayList<Set<String>>(Collections.nCopies(first.jobs(), null));
        int[] foreignOccurrences = new int[first.jobs()];
        var flagged = new ArrayList<MalagasyDocumentReport.FlaggedToken>();
        var hard = new ArrayList<Boolean>(total);
        var soft = new ArrayList<Boolean>(total);
        var tokenLanguages = new ArrayList<Set<String>>(total);
        for (int i = 0; i < total; i++) {
            boolean fromContext = rescued.get(i);
            var verdict = fromContext ? MalagasyVerdict.MALAGASY : first.verdicts().get(i);
            var via = fromContext ? Via.CONTEXT : first.vias().get(i);
            // Only an undecided word: an impersonated brand (HOMOGLYPH, BRAND_TYPOSQUAT) is normally capitalized.
            if (properNoun && verdict == MalagasyVerdict.NEUTRAL
                    && occurrences.get(i).capitalized() && !occurrences.get(i).sentenceInitial()) {
                verdict = MalagasyVerdict.PROPER_NOUN;
            }
            if (viaCounts[via.ordinal()]++ == 0) viaOrder.add(via);
            hard.add(verdict == MalagasyVerdict.NON_MALAGASY || verdict == MalagasyVerdict.HOMOGLYPH
                    || verdict == MalagasyVerdict.BRAND_TYPOSQUAT);
            soft.add(via == Via.NSA || via == Via.ROUTER);
            // SHORT_FOREIGN does not vote for a language: short English words occur in every language.
            Set<String> langs = Set.of();
            if (via == Via.FOREIGN_DICT) {
                int j = first.jobOf()[i];
                langs = jobLanguages.get(j);
                if (langs == null) jobLanguages.set(j, langs = data.foreignWords.languagesOf(tokens.get(i)));
                foreignOccurrences[j]++;
            }
            tokenLanguages.add(langs);
            switch (verdict) {
                case MALAGASY -> malagasy++;
                case NON_MALAGASY -> nonMalagasy++;
                case NEUTRAL -> neutral++;
                case HOMOGLYPH -> homoglyph++;
                case BRAND_TYPOSQUAT -> brandTyposquat++;
                case PROPER_NOUN -> properNouns++;
                case FOREIGN_DOCUMENT -> { }
            }
            if (verdict != MalagasyVerdict.MALAGASY) flagged.add(new MalagasyDocumentReport.FlaggedToken(tokens.get(i), verdict));
        }
        var languageTally = new LinkedHashMap<String, Integer>();
        for (int j = 0; j < foreignOccurrences.length; j++) {
            if (foreignOccurrences[j] == 0) continue;
            for (String lang : jobLanguages.get(j)) languageTally.merge(lang, foreignOccurrences[j], Integer::sum);
        }
        var viaTally = new LinkedHashMap<String, Integer>();
        for (var v : viaOrder) viaTally.put(v.name(), viaCounts[v.ordinal()]);
        return new Tally(total, rescued, malagasy, nonMalagasy, neutral, homoglyph, brandTyposquat, properNouns,
                flagged, hard, soft, tokenLanguages, languageTally, viaTally);
    }

    /**
     * CONTEXT, only in a document the first pass already calls Malagasy (at least {@code context.min-document-ratio}
     * of all tokens): ungated, the rule amplifies NSA's mistakes on foreign text. With the default 0.8, the aggregate
     * threshold, it can never change a document's aggregate verdict.
     */
    private BitSet contextRescue(FirstPass first, int total) {
        if (!context || total == 0) return new BitSet();
        if ((double) first.firstPassMalagasy() / total < contextMinDocumentRatio) return new BitSet();
        return MalagasyContextRule.rescue(first.verdicts(), first.vias(), contextWindow, contextThreshold, contextMinNeighbours);
    }

    // ── 3. gates ──

    private Gates gates(List<String> tokens, FirstPass first, Tally t) {
        int total = t.total(), malagasy = t.malagasy(), neutral = t.neutral();
        // Homoglyphs and brand typosquats say nothing about the language. Proper nouns stay in by default: leaving
        // them out raised the Polish text read through this pipeline more than the Malagasy text.
        int classifiable = total - t.homoglyph() - t.brandTyposquat() - (properNounExcludedFromRatio ? t.properNoun() : 0);

        // FOREIGN_DEMOTE: in a document whose foreign words point to Polish and whose first pass is not Malagasy,
        // one- and two-letter category-set hits ("do", "na", "po", real in both languages) stop counting as
        // Malagasy. Only the ratio moves; the gates use the counts from before.
        int malagasyBeforeDemote = malagasy;
        if (foreignDemote && total > 0
                && (double) first.firstPassMalagasy() / total < foreignDemoteMaxDocumentRatio
                && "pl".equals(DocumentSupport.pickDominant(t.languageTally(), languageMinVotes))) {
            int demoted = 0;
            for (int i = 0; i < total; i++) {
                if (!t.rescued().get(i) && first.verdicts().get(i) == MalagasyVerdict.MALAGASY
                        && first.vias().get(i) == Via.CATEGORY_DATASET && tokens.get(i).length() <= foreignDemoteMaxLen) {
                    demoted++;
                }
            }
            malagasy -= demoted;
            neutral += demoted;
        }
        double ratio = classifiable == 0 ? 0.0 : (double) malagasy / classifiable;
        double gateRatio = classifiable == 0 ? 0.0 : (double) malagasyBeforeDemote / classifiable;
        int decided = malagasyBeforeDemote + t.nonMalagasy();
        double decidedRatio = decided == 0 ? 1.0 : (double) malagasyBeforeDemote / decided;
        var aggregate = aggregateVerdict(classifiable, malagasy);
        // The Malagasy share of all tokens, not decidedRatio: NEUTRAL abstains, so a foreign document whose words
        // mostly abstain would still look decided-Malagasy.
        boolean foreignDocument = total > 0 && gateRatio < foreignDocumentRatio;
        return new Gates(malagasy, neutral, ratio, decidedRatio, aggregate, foreignDocument,
                foreignDocument ? MalagasyVerdict.FOREIGN_DOCUMENT : aggregate);
    }

    private static MalagasyVerdict aggregateVerdict(int total, int malagasy) {
        if (total == 0) return MalagasyVerdict.NEUTRAL;
        double ratio = (double) malagasy / total;
        if (ratio >= 0.80) return MalagasyVerdict.MALAGASY;
        if (ratio <= 0.20) return MalagasyVerdict.NON_MALAGASY;
        return MalagasyVerdict.NEUTRAL;
    }

    // ── 4. signals ──

    private Signals signals(String text, List<String> tokens, FirstPass first, Tally tally, Gates g,
                            List<MalagasyDocumentReport.PatternInjectionMatch> invisible) {
        int total = tally.total();
        // after CONTEXT: a rescued word is Malagasy and breaks a run
        var injections = MalagasySignals.injectionSpans(tokens, tally.hard(),
                oovSuspicious ? tally.soft() : Collections.nCopies(total, false), injectionMinRun, injectionMaxGap);
        // Phrase patterns and invisible characters speak of intent, not of the document's language: not gated.
        var patternInjections = data.patterns.detect(text);
        if (!invisible.isEmpty()) {
            patternInjections = new ArrayList<>(patternInjections);
            patternInjections.addAll(invisible);
        }

        // Scripts: every token votes, so this works where no word list covers either language.
        var jobScripts = new ArrayList<Set<String>>(Collections.nCopies(first.jobs(), null));
        int[] scriptCount = new int[first.jobs()];
        var tokenScripts = new ArrayList<Set<String>>(total);
        for (int i = 0; i < total; i++) {
            int j = first.jobOf()[i];
            var scs = jobScripts.get(j);
            if (scs == null) {
                String sc = Scripts.of(tokens.get(i));
                jobScripts.set(j, scs = sc == null ? Set.of() : Set.of(sc));
            }
            tokenScripts.add(scs);
            scriptCount[j]++;
        }
        var scriptTally = new LinkedHashMap<String, Integer>();
        for (int j = 0; j < scriptCount.length; j++) {
            if (scriptCount[j] == 0) continue;
            for (String sc : jobScripts.get(j)) scriptTally.merge(sc, scriptCount[j], Integer::sum);
        }

        String dominantLanguage = DocumentSupport.pickDominant(tally.languageTally(), languageMinVotes);
        var minoritySpans = MalagasySignals.minoritySpans(tokens, tally.tokenLanguages(), dominantLanguage,
                minorityRelatedLanguages ? RelatedLanguages.of(dominantLanguage) : Set.of(),
                injectionMinRun, injectionMaxGap, false);
        String dominantScript = DocumentSupport.pickDominant(scriptTally, 0);
        var scriptSpans = MalagasySignals.minoritySpans(tokens, tokenScripts, dominantScript, Set.of(),
                scriptSwitchMinRun, injectionMaxGap, true);
        return new Signals(injections, g.foreignDocument() ? List.of() : injections, patternInjections, scriptTally,
                dominantLanguage, minoritySpans, dominantScript, scriptSpans);
    }
}
