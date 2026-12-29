package org.madatalk.malagasy.model;

import java.util.List;
import java.util.Map;
import org.madatalk.nsa.pipeline.MatcherKind;

/**
 * The report on one Malagasy document.
 * <ul>
 *   <li><b>Ratios.</b> {@code malagasyRatio} = Malagasy words / (words - homoglyphs - brand typosquats), after
 *       FOREIGN_DEMOTE; {@code decidedRatio} = Malagasy / (Malagasy + non-Malagasy), before it, 1.0 when nothing was
 *       decided. {@code aggregateVerdict}: MALAGASY at a ratio &gt;= 0.80, NON_MALAGASY at &lt;= 0.20.</li>
 *   <li><b>Injection runs.</b> {@code suspectedInjections}: windows of non-Malagasy words, homoglyphs and brand
 *       typosquats, unknown words allowed in between, counted by token weight. The gated variant is empty, and the
 *       gated verdict FOREIGN_DOCUMENT, when the Malagasy share of all tokens is below
 *       {@code injection.foreign-document-ratio}.</li>
 *   <li><b>Phrase patterns.</b> {@code patternInjections}: injection wording in correct Malagasy, and zero-width
 *       characters inside words ({@code invisible-in-word}); not gated.</li>
 *   <li><b>Languages and scripts.</b> {@code foreignLanguageTally}, {@code minorityLanguageSpans}: runs in a foreign
 *       language other than the dominant one; {@code scriptTally}, {@code scriptSwitchSpans}: runs in another script
 *       (every token votes, weighted, so an unspaced Chinese clause counts); not gated.</li>
 *   <li>{@code viaTally}: tokens per deciding stage.</li>
 * </ul>
 */
public record MalagasyDocumentReport(
        int totalWords,
        int malagasyCount,
        int nonMalagasyCount,
        int neutralCount,
        int homoglyphCount,
        int brandTyposquatCount,
        int properNounCount,
        double malagasyRatio,
        double decidedRatio,
        MalagasyVerdict aggregateVerdict,
        List<InjectionSpan> suspectedInjections,
        List<PatternInjectionMatch> patternInjections,
        boolean foreignDocument,
        MalagasyVerdict aggregateVerdictGated,
        List<InjectionSpan> suspectedInjectionsGated,
        Map<String, Integer> foreignLanguageTally,
        String dominantForeignLanguage,
        List<InjectionSpan> minorityLanguageSpans,
        Map<String, Integer> scriptTally,
        String dominantScript,
        List<InjectionSpan> scriptSwitchSpans,
        Map<String, Integer> viaTally,
        List<FlaggedToken> flagged,
        MatcherKind matcher,
        long latencyMs
) {
    public record FlaggedToken(String token, MalagasyVerdict verdict) {}

    /** A run of tokens: the index of the first one and the tokens. */
    public record InjectionSpan(int startIndex, List<String> tokens) {}

    /** A phrase-pattern hit: the pattern, the character offset in the normalized text, the matched text. */
    public record PatternInjectionMatch(String pattern, int start, String text) {}
}
