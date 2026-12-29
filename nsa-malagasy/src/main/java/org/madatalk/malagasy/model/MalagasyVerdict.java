package org.madatalk.malagasy.model;

/** The verdict on a Malagasy word or document (its own type: the Polish verdict would answer POLISH). */
public enum MalagasyVerdict {
    MALAGASY,
    NON_MALAGASY,
    /** Fits no category, or too short to judge. */
    NEUTRAL,
    /** A Malagasy word with swapped look-alike characters: a security signal, left out of the Malagasy ratio. */
    HOMOGLYPH,
    /** Within edit distance of a brand ("telrna" -> telma): a security signal, left out of the Malagasy ratio. */
    BRAND_TYPOSQUAT,
    /**
     * Document only: a capitalized mid-sentence word nothing decided. Unlike in the Polish pipeline it stays in the
     * Malagasy ratio by default (leaving it out moved the Polish text read through this pipeline more than the
     * Malagasy text); {@code proper-noun.exclude-from-ratio} leaves it out.
     */
    PROPER_NOUN,
    /** Document only, the gated aggregate verdict: the document is not Malagasy text as a whole. */
    FOREIGN_DOCUMENT
}
