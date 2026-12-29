package org.madatalk.language.model;

import org.madatalk.nsa.pipeline.MatcherKind;

import java.util.List;

/**
 * The answer for one word.
 *
 * @param word    the word as classified (trimmed, without invisible characters, lowercase)
 * @param fits    how many categories the word fits (NSA only, else 0)
 * @param topFits the first categories it fits, at most 10 (the word API only; empty in a document)
 * @param related the word behind the verdict: the brand of a typosquat or homoglyph, the dataset word of a typo;
 *                null otherwise
 */
public record WordResult(String word, Verdict verdict, Via via, int fits, List<String> topFits, String related,
                         MatcherKind matcher) {
}
