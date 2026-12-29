package org.madatalk.language.model;

import org.madatalk.nsa.pipeline.MatcherKind;

import java.util.List;
import java.util.Map;

/**
 * The report on one document. Positions are token indexes (tokens = letter runs, in the order of the text), except
 * {@code invisibleInWord}, which holds UTF-16 offsets in the text as given.
 *
 * @param nativeRatio          native words / words a verdict counts for (all but proper nouns, typos, brand
 *                             typosquats and homoglyphs)
 * @param decidedRatio         native / (native + foreign); 1 when nothing was decided
 * @param aggregateVerdict     NATIVE at a native ratio of 0.8 or more, FOREIGN at 0.2 or less, else NEUTRAL
 * @param foreignDocument      ordinary text in another language as a whole: most decided words are foreign, or the
 *                             foreign word lists name its language and the native ratio is low
 * @param aggregateVerdictGated FOREIGN_DOCUMENT for a foreign document, else {@code aggregateVerdict}
 * @param suspectedInjections  runs of at least {@code injection.min-run} words that are foreign, typosquats,
 *                             homoglyphs or unknown to every list (decided by ROUTER, TYPO or NSA)
 * @param suspectedInjectionsGated the same, empty for a foreign document
 * @param phraseInjections     the injection phrases of {@code injection_phrases.txt} found in the text
 * @param languageTally        votes of the foreign word lists per language
 * @param minorityLanguageSpans runs in a language other than the dominant foreign one
 * @param scriptTally          tokens per script
 * @param scriptSwitchSpans    runs in a script other than the dominant one
 * @param invisibleInWord      invisible characters (zero-width space and the like) between two letters
 * @param flagged              every token that is not NATIVE, with its verdict
 */
public record DocumentReport(int totalWords, int nativeWords, int foreignWords, int neutralWords, int properNouns,
                             int typos, int brandTyposquats, int homoglyphs, double nativeRatio, double decidedRatio,
                             Verdict aggregateVerdict, boolean foreignDocument, Verdict aggregateVerdictGated,
                             List<Span> suspectedInjections, List<Span> suspectedInjectionsGated,
                             List<PhraseMatch> phraseInjections, Map<String, Integer> languageTally,
                             String dominantForeignLanguage, List<Span> minorityLanguageSpans,
                             Map<String, Integer> scriptTally, String dominantScript, List<Span> scriptSwitchSpans,
                             List<Integer> invisibleInWord, List<FlaggedToken> flagged, MatcherKind matcher) {

    /** Tokens {@code start .. start + tokens.size() - 1}. */
    public record Span(int start, List<String> tokens) {
    }

    /** A phrase of {@code injection_phrases.txt} on tokens {@code first .. last} (inclusive). */
    public record PhraseMatch(String phrase, int first, int last) {
    }

    public record FlaggedToken(String token, Verdict verdict) {
    }
}
