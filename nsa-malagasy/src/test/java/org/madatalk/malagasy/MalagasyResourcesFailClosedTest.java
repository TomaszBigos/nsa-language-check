package org.madatalk.malagasy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 *(fail closed): a list read by an ENABLED stage must exist and must not be empty —
 * otherwise create() fails instead of starting a detector that silently detects nothing.
 */
class MalagasyResourcesFailClosedTest {

    @Test
    void requiredListMissingIsAStartupError() {
        assertThrows(IllegalStateException.class, () -> MalagasyResources.loadWordList("/data/malagasy/nie_ma.txt", true));
        assertTrue(MalagasyResources.loadWordList("/data/malagasy/nie_ma.txt", false).isEmpty(), "lenient load unchanged");
    }

    @Test
    void productionListsLoadInRequiredMode() {
        for (String list : java.util.List.of("function_words.txt", "dictionary.txt", "legal_words.txt", "brands.txt",
                "brands_leet.txt", "loanword_exclusions.txt")) {
            assertFalse(MalagasyResources.loadWordList("/data/malagasy/" + list, true).isEmpty(), list);
        }
        assertTrue(ForeignWordDictionary.loadRequired("/data/malagasy/short_foreign_words.txt").size() > 0);
        assertTrue(ForeignWordDictionary.loadRequired("/data/malagasy/foreign_words.txt").size() > 0);
    }
}
