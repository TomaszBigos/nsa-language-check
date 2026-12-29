package org.madatalk.language.model;

/** The verdict on a word or a document of the data-driven language pipeline. */
public enum Verdict {
    /** A word of the language (or a document mostly in it). */
    NATIVE,
    /** A word of another language or script (or a document mostly not in the language). */
    FOREIGN,
    /** Not decided: a short unknown word, a word no category fits, a mixed document. */
    NEUTRAL,
    /** Document only: a capitalized mid-sentence word nothing else decided (a name). */
    PROPER_NOUN,
    /** Within edit distance of a dataset word, so most likely a misspelled word of the language. */
    TYPO,
    /** Within edit distance of a brand, but not the brand itself ("allegr0"). */
    BRAND_TYPOSQUAT,
    /** Look-alike letters of another script inside a word ("kоnto" with a Cyrillic "о"). */
    HOMOGLYPH,
    /** Document only, gated verdict: ordinary text in another language as a whole. */
    FOREIGN_DOCUMENT
}
