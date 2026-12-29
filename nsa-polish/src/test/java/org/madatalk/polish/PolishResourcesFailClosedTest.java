package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 *(fail closed): a list read by an ENABLED stage must exist and must not be empty —
 * otherwise create() fails instead of starting a detector that silently detects nothing.
 */
class PolishResourcesFailClosedTest {

    @Test
    void requiredListMissingIsAStartupError() {
        assertThrows(IllegalStateException.class, () -> PolishResources.loadWordList("/data/polish/nie_ma.txt", true));
        assertTrue(PolishResources.loadWordList("/data/polish/nie_ma.txt", false).isEmpty(), "lenient load unchanged");
    }

    @Test
    void productionListsLoadInRequiredMode() {
        assertFalse(PolishResources.loadWordList("/data/polish/function_words.txt", true).isEmpty());
        assertFalse(PolishResources.loadWordList("/data/polish/brands.txt", true).isEmpty());
        assertTrue(ForeignWordDictionary.loadRequired("/data/polish/foreign_words.txt").size() > 0);
        assertTrue(ForeignWordDictionary.loadRequired("/data/polish/foreign_words_mg.txt").size() > 0);
    }
}
