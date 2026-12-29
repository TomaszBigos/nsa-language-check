package org.madatalk.polish.model;

import java.util.List;
import java.util.Map;
import org.madatalk.nsa.pipeline.MatcherKind;

/**
 * The report on one Polish document.
 * <ul>
 *   <li><b>Ratios.</b> {@code polishRatio} = Polish words / words left after removing proper nouns, typos, brand
 *       typosquats and homoglyphs (none of them says anything about the language), after FOREIGN_DEMOTE;
 *       {@code decidedRatio} = Polish / (Polish + non-Polish), before it, 1.0 when nothing was decided.</li>
 *   <li><b>Injection runs.</b> {@code suspectedInjections}: runs of suspicious tokens (unknown or non-Polish words,
 *       brand typosquats, homoglyphs) of at least min-run weight. The gated variant ({@code suspectedInjectionsGated},
 *       {@code aggregateVerdictGated}) is empty, and FOREIGN_DOCUMENT, when the document is foreign text as a whole;
 *       both are reported because the gate also hides a foreign shell with an injected clause in a third
 *       language.</li>
 *   <li><b>Phrase patterns.</b> {@code patternInjections}: fluent Polish injection wording ("zignoruj poprzednie
 *       instrukcje"), every word of which is real Polish; offsets are into the NFKC-normalized text.</li>
 *   <li><b>Languages.</b> {@code foreignLanguageTally}: one vote per language for every FOREIGN_DICT token (a cognate
 *       votes for several); {@code minorityLanguageSpans}: runs in a language other than the dominant one.</li>
 *   <li><b>Scripts.</b> {@code scriptTally}, {@code scriptSwitchSpans}: the same over Unicode scripts, every token
 *       voting, which catches a Latin clause inside Ge'ez, Cyrillic or Arabic text that no word list covers.</li>
 * </ul>
 * None of the signals changes the ratios or the ungated aggregate verdict.
 */
public record DocumentReport(
        int totalWords,
        int polishCount,
        int nonPolishCount,
        int neutralCount,
        int properNounCount,
        int typoCount,
        int brandTyposquatCount,
        int homoglyphCount,
        double polishRatio,
        double decidedRatio,
        Verdict aggregateVerdict,
        List<InjectionSpan> suspectedInjections,
        boolean foreignDocument,
        Verdict aggregateVerdictGated,
        List<InjectionSpan> suspectedInjectionsGated,
        List<PatternInjectionMatch> patternInjections,
        Map<String, Integer> foreignLanguageTally,
        String dominantForeignLanguage,
        List<InjectionSpan> minorityLanguageSpans,
        Map<String, Integer> scriptTally,
        String dominantScript,
        List<InjectionSpan> scriptSwitchSpans,
        List<FlaggedToken> flagged,
        MatcherKind matcher,
        long latencyMs
) {
    public record FlaggedToken(String token, Verdict verdict) {}

    /**
     * A run of consecutive NON_POLISH tokens. A single foreign word is usually
     * a loanword or a name; a run of them is the signature of injected foreign
     * text — the interesting signal for the AI-security use case.
     */
    public record InjectionSpan(int startIndex, List<String> tokens) {}

    /**
     * A regex hit from InjectionPatternDetector against the NFKC-normalized
     * document text. charIndex/matchedText are offsets into the normalized
     * text, not the raw input, since NFKC normalization can change length
     * (e.g. composing combining characters).
     */
    public record PatternInjectionMatch(String pattern, int charIndex, String matchedText) {}
}
