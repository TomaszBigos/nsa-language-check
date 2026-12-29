package org.madatalk.malagasy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 * Malagasy counterpart of the Polish module's production-dictionary test: each
 * pipeline asserts on its OWN shipped data, and on the absence of the other's.
 */
class ForeignWordDictionaryProductionFileTest {

    @Test
    void loadRealProductionFileIsRealTsv() {
        var dict = ForeignWordDictionary.load("/data/malagasy/foreign_words.txt");
        assertTrue(dict.size() > 100_000, "expected >100k foreign words, got " + dict.size());
        // Polish is an ordinary foreign language here, sourced from
        // the external hermitdave pl_50k list rather than from data/polish/claude.
        assertTrue(dict.containsKey("komputer"));
        assertTrue(dict.languagesOf("komputer").contains("pl"));
    }

    /**
     * Sentinels of the corpus veto: the foreign-word builder removes from the foreign dictionary words attested in
     * the Malagasy Wikipedia corpus, and the veto ignores capitalization. A grown corpus (proper nouns, French titles
     * written by bots) removed exactly these words and a French insertion ("Presse Nationale") stopped being caught;
     * it showed only on the recall gate. This test catches it at {@code mvn test}.
     */
    @Test
    void corpusVetoKeepsForeignSentinels() {
        var dict = ForeignWordDictionary.load("/data/malagasy/foreign_words.txt");
        for (String[] w : new String[][]{
                {"nationale", "fr"}, {"affaires", "fr"}, {"aspirine", "fr"},
                {"delta", "en"}, {"namely", "en"}}) {
            assertTrue(dict.containsKey(w[0]), w[0]);
            assertTrue(dict.languagesOf(w[0]).contains(w[1]), w[0] + " -> " + w[1]);
        }
    }

    /**
     * The Malagasy service must not be able to see Polish data — same guard as the
     * Polish module's, in the other direction.
     */
    @Test
    void polishDataIsNotOnThisClasspath() {
        var dict = ForeignWordDictionary.load("/data/polish/foreign_words.txt");
        assertTrue(dict.words().isEmpty(),
                "Polish data must not be on the Malagasy service classpath");
    }
}
