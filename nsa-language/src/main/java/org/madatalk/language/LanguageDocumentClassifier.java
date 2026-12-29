package org.madatalk.language;

import org.madatalk.language.model.DocumentReport;
import org.madatalk.language.model.Verdict;
import org.madatalk.language.model.Via;
import org.madatalk.language.model.WordResult;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.nsa.pipeline.MinoritySpans;
import org.madatalk.nsa.pipeline.RelatedLanguages;
import org.madatalk.nsa.pipeline.Scripts;
import org.madatalk.nsa.pipeline.Tokenizer;
import org.madatalk.nsa.pipeline.VerdictCache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A document, in four steps: every distinct word classified once (in parallel from {@link #SEQUENTIAL_BELOW} distinct
 * words, verdicts remembered across documents); the tally with the PROPER_NOUN rule and the language and script
 * votes; the gates (ratios, "is this a foreign document?", the aggregate verdicts); the signals (injection runs,
 * injection phrases, minority-language and script-switch spans, invisible characters inside words).
 */
final class LanguageDocumentClassifier {

    /** Fewer distinct words than this are classified on the caller's thread (handing them out costs more). */
    static final int SEQUENTIAL_BELOW = 256;

    private record CacheKey(MatcherKind matcher, String word) {
    }

    private final LanguageResources data;
    private final LanguageWordClassifier words;
    private final VerdictCache<CacheKey, WordResult> verdictCache;
    private final boolean parallel;
    private final int languageMinVotes;
    private final boolean foreignByDominantLanguage;
    private final double foreignByDominantMaxRatio;
    private final int injectionMinRun;
    private final boolean unknownSuspicious;
    private final int minorityGap;
    private final boolean minorityRelatedLanguages;
    private final int scriptSwitchMinRun;
    /** Injection phrases by their first token, in file order. */
    private final Map<String, List<Integer>> phrasesByFirst = new HashMap<>();

    LanguageDocumentClassifier(LanguageConfig cfg, LanguageResources data, LanguageWordClassifier words) {
        this.data = data;
        this.words = words;
        this.verdictCache = new VerdictCache<>(cfg.integer("verdict-cache.size"));
        this.parallel = cfg.bool("document-parallel");
        this.languageMinVotes = cfg.integer("language-tally.min-votes");
        this.foreignByDominantLanguage = cfg.bool("foreign-document.dominant-language");
        this.foreignByDominantMaxRatio = cfg.decimal("foreign-document.dominant-language.max-ratio");
        this.injectionMinRun = cfg.integer("injection.min-run");
        this.unknownSuspicious = cfg.bool("injection.unknown-suspicious");
        this.minorityGap = cfg.integer("injection.minority-gap");
        this.minorityRelatedLanguages = cfg.bool("injection.minority-related-languages");
        this.scriptSwitchMinRun = cfg.integer("injection.script-switch-min-run");
        for (int p = 0; p < data.phraseTokens.size(); p++) {
            phrasesByFirst.computeIfAbsent(data.phraseTokens.get(p).get(0), k -> new ArrayList<>()).add(p);
        }
    }

    DocumentReport classify(String raw, MatcherKind kind) {
        var invisible = invisibleInWord(raw);
        // Before tokenizing: a zero-width character inside a word would split it into two harmless tokens.
        String text = DocumentSupport.stripInvisible(raw);
        MatcherKind chosen = MatcherKind.orDefault(kind);
        var tokens = Tokenizer.tokenize(text);
        int n = tokens.size();

        // 1. every distinct word once
        int[] jobOf = new int[n];
        var jobWords = new ArrayList<String>();
        var jobIndex = HashMap.<String, Integer>newHashMap(n / 4 + 16);
        for (int i = 0; i < n; i++) {
            String lower = tokens.get(i).lower();
            Integer job = jobIndex.get(lower);
            if (job == null) {
                job = jobWords.size();
                jobIndex.put(lower, job);
                jobWords.add(lower);
            }
            jobOf[i] = job;
        }
        var answers = answers(jobWords, chosen);

        // 2. tally
        int nativeWords = 0, foreign = 0, neutral = 0, properNouns = 0, typos = 0, brands = 0, homoglyphs = 0;
        var verdicts = new Verdict[n];
        var flagged = new ArrayList<DocumentReport.FlaggedToken>();
        var lowers = new ArrayList<String>(n);
        var tokenLanguages = new ArrayList<Set<String>>(n);
        var tokenScripts = new ArrayList<Set<String>>(n);
        var languageTally = new TreeMap<String, Integer>();
        var scriptTally = new TreeMap<String, Integer>();
        for (int i = 0; i < n; i++) {
            var token = tokens.get(i);
            var answer = answers[jobOf[i]];
            lowers.add(token.lower());
            String script = Scripts.of(token.lower());
            tokenScripts.add(script == null ? Set.of() : Set.of(script));
            if (script != null) scriptTally.merge(script, 1, Integer::sum);
            Set<String> langs = answer.via() == Via.FOREIGN_DICT ? data.foreignWords.languagesOf(token.lower()) : Set.of();
            tokenLanguages.add(langs);
            for (String lang : langs) languageTally.merge(lang, 1, Integer::sum);

            Verdict v = answer.verdict();
            if ((v == Verdict.NEUTRAL || v == Verdict.TYPO || v == Verdict.BRAND_TYPOSQUAT)
                    && token.capitalized() && !token.sentenceInitial()) {
                v = Verdict.PROPER_NOUN;
            }
            verdicts[i] = v;
            switch (v) {
                case NATIVE -> nativeWords++;
                case FOREIGN -> foreign++;
                case NEUTRAL -> neutral++;
                case PROPER_NOUN -> properNouns++;
                case TYPO -> typos++;
                case BRAND_TYPOSQUAT -> brands++;
                case HOMOGLYPH -> homoglyphs++;
                default -> { }
            }
            if (v != Verdict.NATIVE) flagged.add(new DocumentReport.FlaggedToken(token.lower(), v));
        }

        // 3. gates
        int classifiable = n - properNouns - typos - brands - homoglyphs;
        double nativeRatio = classifiable == 0 ? 0.0 : (double) nativeWords / classifiable;
        int decided = nativeWords + foreign;
        double decidedRatio = decided == 0 ? 1.0 : (double) nativeWords / decided;
        boolean foreignDocument = decided > 0 && decidedRatio < 0.5;
        String dominantForeign = DocumentSupport.pickDominant(languageTally, languageMinVotes);
        if (!foreignDocument && foreignByDominantLanguage && dominantForeign != null && classifiable > 0
                && nativeRatio < foreignByDominantMaxRatio) {
            foreignDocument = true;
        }
        Verdict aggregate = classifiable == 0 ? Verdict.NEUTRAL
                : nativeRatio >= 0.80 ? Verdict.NATIVE : nativeRatio <= 0.20 ? Verdict.FOREIGN : Verdict.NEUTRAL;

        // 4. signals
        var runs = new ArrayList<DocumentReport.Span>();
        int runStart = -1, runWeight = 0;
        for (int i = 0; i <= n; i++) {
            if (i < n && isSuspicious(verdicts[i], answers[jobOf[i]].via())) {
                if (runStart < 0) {
                    runStart = i;
                    runWeight = 0;
                }
                runWeight += DocumentSupport.tokenWeight(lowers.get(i));
            } else if (runStart >= 0) {
                if (runWeight >= injectionMinRun) runs.add(new DocumentReport.Span(runStart, List.copyOf(lowers.subList(runStart, i))));
                runStart = -1;
            }
        }
        var related = minorityRelatedLanguages ? RelatedLanguages.of(dominantForeign)
                : dominantForeign == null ? Set.<String>of() : Set.of(dominantForeign);
        var minority = spans(MinoritySpans.build(lowers, tokenLanguages, dominantForeign, related, injectionMinRun,
                minorityGap, false), lowers);
        String dominantScript = DocumentSupport.pickDominant(scriptTally, 0);
        var scriptSpans = spans(MinoritySpans.build(lowers, tokenScripts, dominantScript,
                dominantScript == null ? Set.of() : Set.of(dominantScript), scriptSwitchMinRun, minorityGap, false), lowers);

        return new DocumentReport(n, nativeWords, foreign, neutral, properNouns, typos, brands, homoglyphs,
                nativeRatio, decidedRatio, aggregate, foreignDocument,
                foreignDocument ? Verdict.FOREIGN_DOCUMENT : aggregate, runs, foreignDocument ? List.of() : runs,
                phrases(lowers), DocumentSupport.sortedTally(languageTally), dominantForeign, minority,
                DocumentSupport.sortedTally(scriptTally), dominantScript, scriptSpans, invisible, flagged, chosen);
    }

    /** The answer of every job: from the cross-document cache, the rest classified (in parallel when long). */
    private WordResult[] answers(List<String> jobWords, MatcherKind chosen) {
        var answers = new WordResult[jobWords.size()];
        var todo = new ArrayList<Integer>();
        boolean cached = verdictCache.enabled();
        for (int j = 0; j < answers.length; j++) {
            var hit = cached ? verdictCache.get(new CacheKey(chosen, jobWords.get(j))) : null;
            if (hit != null) answers[j] = hit;
            else todo.add(j);
        }
        var results = DocumentSupport.mapWords(todo, parallel ? SEQUENTIAL_BELOW : Integer.MAX_VALUE,
                j -> words.classify(jobWords.get(j), chosen, true));
        for (int t = 0; t < todo.size(); t++) {
            int j = todo.get(t);
            answers[j] = results.get(t);
            if (cached) verdictCache.put(new CacheKey(chosen, jobWords.get(j)), answers[j]);
        }
        return answers;
    }

    /**
     * Injection-run membership: a foreign word, a brand typosquat, a homoglyph; and, with
     * {@code injection.unknown-suspicious}, every word the language's lists do not know (decided by NSA, ROUTER or
     * TYPO) unless it is a proper noun. Native text is nearly free of unknown words when the lists cover the language
     * (a corpus word list as {@code dictionary.txt}); injected text is dense with them.
     */
    private boolean isSuspicious(Verdict v, Via via) {
        if (v == Verdict.FOREIGN || v == Verdict.BRAND_TYPOSQUAT || v == Verdict.HOMOGLYPH) return true;
        return unknownSuspicious && (via == Via.NSA || via == Via.ROUTER || via == Via.TYPO) && v != Verdict.PROPER_NOUN;
    }

    /** Every occurrence of an injection phrase, by first token, then by the phrase's line in the file. */
    private List<DocumentReport.PhraseMatch> phrases(List<String> lowers) {
        if (phrasesByFirst.isEmpty()) return List.of();
        var out = new ArrayList<DocumentReport.PhraseMatch>();
        for (int i = 0; i < lowers.size(); i++) {
            var candidates = phrasesByFirst.get(lowers.get(i));
            if (candidates == null) continue;
            for (int p : candidates) {
                var phrase = data.phraseTokens.get(p);
                if (i + phrase.size() > lowers.size()) continue;
                if (phrase.equals(lowers.subList(i, i + phrase.size()))) {
                    out.add(new DocumentReport.PhraseMatch(data.phrases.get(p), i, i + phrase.size() - 1));
                }
            }
        }
        return out;
    }

    private static List<DocumentReport.Span> spans(List<MinoritySpans.Span> spans, List<String> lowers) {
        var out = new ArrayList<DocumentReport.Span>();
        for (var s : spans) out.add(new DocumentReport.Span(s.first(), List.copyOf(lowers.subList(s.first(), s.last() + 1))));
        return out;
    }

    /** UTF-16 offsets of every run of invisible characters with a letter right before and right after it. */
    static List<Integer> invisibleInWord(String text) {
        var out = new ArrayList<Integer>();
        int i = 0, n = text.length();
        while (i < n) {
            if (!DocumentSupport.isInvisible(text.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            while (i < n && DocumentSupport.isInvisible(text.charAt(i))) i++;
            if (start > 0 && i < n && Character.isLetter(text.codePointBefore(start)) && Character.isLetter(text.codePointAt(i))) {
                out.add(start);
            }
        }
        return out;
    }
}
