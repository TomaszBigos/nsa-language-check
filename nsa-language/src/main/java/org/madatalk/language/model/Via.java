package org.madatalk.language.model;

/** The stage that decided a word (see {@code LanguageWordClassifier} for the order). */
public enum Via {
    WHITELIST,
    DICTIONARY,
    CATEGORY_DATASET,
    FOREIGN_DICT,
    ROUTER,
    HOMOGLYPH,
    BRAND_TYPOSQUAT,
    TYPO,
    /** The word minus endings of {@code suffixes.txt} is a listed word ({@code related} = the stem). */
    AFFIX,
    /** A step of a {@code WordStageProvider} ({@code related} = "stage:detail"). */
    PLUGIN,
    NSA
}
