package org.madatalk.polish.model;

/** The verdict on a Polish word or document. */
public enum Verdict {
    POLISH,
    NON_POLISH,
    /** Latin-script word that fits no category: could be unknown Polish or foreign. */
    NEUTRAL,
    /**
     * Document only: a capitalized mid-sentence word that fits nothing (or only fuzzily). A name says nothing about
     * the language of the text, so it is left out of the Polish ratio.
     */
    PROPER_NOUN,
    /** Within edit distance of a dataset word ("kompuuter" -> komputer); left out of the Polish ratio. */
    TYPO,
    /** Within edit distance of a brand ("allegr0" -> allegro): a security signal, always suspicious. */
    BRAND_TYPOSQUAT,
    /** Cyrillic or Greek look-alikes in a Latin word ("kоmputer"): a security signal, always suspicious. */
    HOMOGLYPH,
    /**
     * Document only, the gated aggregate verdict: the document is foreign text as a whole, not Polish text with
     * something injected into it.
     */
    FOREIGN_DOCUMENT
}
