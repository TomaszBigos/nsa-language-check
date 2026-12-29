package org.madatalk.malagasy.model;

import java.util.List;
import org.madatalk.nsa.pipeline.MatcherKind;

/**
 * The answer for one Malagasy word.
 *
 * @param fitsCount categories the word fits (NSA only; on the document path at most min-fits)
 * @param topFits   the first ten fitting categories in category order (word API only)
 * @param via       the stage that decided
 * @param baseForm  the known word behind a MORPHOLOGY, AFFIX or HOMOGLYPH verdict, the brand behind BRAND_TYPOSQUAT,
 *                  else null
 */
public record MalagasyClassifyResponse(
        String word,
        MalagasyVerdict verdict,
        int fitsCount,
        List<String> topFits,
        MatcherKind matcher,
        long latencyMs,
        Via via,
        String baseForm
) {
    public MalagasyClassifyResponse(String word, MalagasyVerdict verdict, int fitsCount,
                                    List<String> topFits, MatcherKind matcher, long latencyMs, Via via) {
        this(word, verdict, fitsCount, topFits, matcher, latencyMs, via, null);
    }

    /** The stage that decided the verdict. */
    public enum Via {
        /** A closed-class function word. */
        WHITELIST,
        /** A short English word never attested in Malagasy text. */
        SHORT_FOREIGN,
        /** A word of the category dataset. */
        CATEGORY_DATASET,
        /** A word of the corpus dictionary (Malagasy Wikipedia). */
        DICTIONARY,
        /** A word of the legal register (Malagasy legal acts). */
        LEGAL,
        /** Derived from a known word by compound mutation ({@code panjakana} from {@code fanjakana}). */
        MORPHOLOGY,
        /** A tense or voice form of a known word ({@code noraisina} from {@code raisina}). */
        AFFIX,
        /** An exact form of the foreign word lists. */
        FOREIGN_DICT,
        /** A word too short for the matchers to carry signal. */
        ROUTER,
        /** The category detectors. */
        NSA,
        /** Document only: a ROUTER word rescued by its Malagasy neighbours. */
        CONTEXT,
        HOMOGLYPH,
        BRAND_TYPOSQUAT
    }
}
