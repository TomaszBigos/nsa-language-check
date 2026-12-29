package org.madatalk.polish.model;

import java.util.List;
import org.madatalk.nsa.pipeline.MatcherKind;

/**
 * The answer for one word.
 *
 * @param fitsCount  categories the word fits (NSA only; on the document path at most min-fits)
 * @param topFits    the first ten fitting categories in category order (word API only)
 * @param via        the stage that decided
 * @param suggestion the word or brand a TYPO, BRAND_TYPOSQUAT or HOMOGLYPH verdict points at, else null
 */
public record ClassifyResponse(
        String word,
        Verdict verdict,
        int fitsCount,
        List<String> topFits,
        MatcherKind matcher,
        long latencyMs,
        Via via,
        String suggestion
) {
    public ClassifyResponse(String word, Verdict verdict, int fitsCount, List<String> topFits,
                            MatcherKind matcher, long latencyMs, Via via) {
        this(word, verdict, fitsCount, topFits, matcher, latencyMs, via, null);
    }

    /** The stage that decided the verdict. */
    public enum Via {
        /** A closed-class function word. */
        WHITELIST,
        /** A PoliMorf form. */
        DICTIONARY,
        /** A word of the category dataset that PoliMorf does not know. */
        CATEGORY_DATASET,
        /** An exact form of the foreign word lists. */
        FOREIGN_DICT,
        /** The category detectors (or the non-Latin-script check). */
        NSA,
        /** A word too short for the matchers to carry signal. */
        ROUTER,
        TYPO,
        BRAND_TYPOSQUAT,
        HOMOGLYPH
    }
}
