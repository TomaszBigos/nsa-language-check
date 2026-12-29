package org.madatalk.nsa;

import org.madatalk.nsa.data.LanguageDataset.Language;

/**
 * Alphabets for uniformly random detector candidates. Detectors must use the self set's letters (e.g. Polish ą, ć, ę,
 * ł, ń, ó, ś, ź, ż), or only the ASCII skeleton of each word would be classified.
 */
public final class Charsets {

    public static final char[] LATIN_LOWER =
            "abcdefghijklmnopqrstuvwxyz".toCharArray();

    public static final char[] POLISH =
            "aąbcćdeęfghijklłmnńoópqrsśtuvwxyzźż".toCharArray();

    private Charsets() {}

    /** Polish letters for Polish; the ASCII letters for every other language (detector candidates of other
     *  alphabets come from the Markov generator, trained on the language's foreign word lists). */
    public static char[] forLanguage(Language language) {
        return language == Language.POLISH ? POLISH : LATIN_LOWER;
    }
}
