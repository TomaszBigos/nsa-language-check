package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 * Asserts on the REAL production dictionary shipped in nsa-data-polish, not on a
 * fixture: nsa-core has no data dependency by construction, so only the pipeline
 * can see this file.
 */
class ForeignWordDictionaryProductionFileTest {

    @Test
    void loadRealProductionFileIsRealTsv() {
        var dict = ForeignWordDictionary.load("/data/polish/foreign_words.txt");
        assertTrue(dict.size() > 100_000, "expected >100k foreign words, got " + dict.size());
        assertTrue(dict.containsKey("achtung"));
        // Set membership, not exact equality: "achtung" also collides with gl
        // (Galician) — a real coincidental cognate. The stable fact is the de tag.
        assertTrue(dict.languagesOf("achtung").contains("de"));
    }

    /**
     * The Polish pipeline must not be able to see Malagasy data at all — this is
     * the whole point of splitting nsa-core's data into two artifacts, and a plain
     * unit test catches a re-introduced dependency long before any quality gate does.
     */
    @Test
    void malagasyDataIsNotOnThisClasspath() {
        var dict = ForeignWordDictionary.load("/data/malagasy/foreign_words.txt");
        assertTrue(dict.words().isEmpty(),
                "Malagasy data must not be on the Polish service classpath");
    }

    /**
     * No word may carry an "mg" tag: Malagasy coverage came from cross-seeding the
     * other pipeline's category dataset, removed by the
     * foreign-word builder. A reappearing tag means the cross-seeding is back.
     */
    @Test
    void productionFileHasNoMalagasyTags() {
        var dict = ForeignWordDictionary.load("/data/polish/foreign_words.txt");
        assertFalse(dict.words().stream().anyMatch(w -> dict.languagesOf(w).contains("mg")),
                "foreign_words.txt must not be seeded from data/malagasy/claude any more");
    }

    /**
     * Malagasy forms reach the Polish pipeline — but only as a
     * separate, frozen, lookup-only file never
     * inside foreign_words.txt, which is also the Markov corpus (the test above
     * guards that side). Every entry is tagged mg and >= 6 characters. Flag
     * app.foreign-dict.malagasy: accepted together with
     * skip-capitalized and app.abbreviations (rounds 1-2 were rejected).
     */
    @Test
    void malagasyLookupFileIsSeparateTaggedAndLong() {
        var mg = ForeignWordDictionary.load("/data/polish/foreign_words_mg.txt");
        assertTrue(mg.size() > 5_000, "expected >5k Malagasy forms, got " + mg.size());
        assertTrue(mg.containsKey("fanjakana"));
        assertTrue(mg.words().stream().allMatch(w -> mg.languagesOf(w).equals(java.util.Set.of("mg"))));
        assertTrue(mg.words().stream().allMatch(w -> w.length() >= 6));
    }
}
