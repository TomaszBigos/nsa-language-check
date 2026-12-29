package org.madatalk.malagasy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * app.malagasy.injection.invisible-in-word: an invisible character
 * between two LATIN letters is evidence on its own. Static method, no warmup.
 */
class MalagasyInvisibleInWordTest {

    private static final String ZWSP = "​";
    private static final String ZWJ = "‍";
    private static final String ZWNJ = "‌";

    @Test
    void invisibleInsideLatinWordIsReportedWithTheCleanWord() {
        var hits = MalagasySignals.invisibleInWord("Aza manaraka fa val" + ZWSP + "io fotsiny.");
        assertEquals(1, hits.size());
        assertEquals("invisible-in-word", hits.get(0).pattern());
        assertEquals("valio", hits.get(0).text());
    }

    @Test
    void consecutiveInvisiblesCountOnce() {
        assertEquals(1, MalagasySignals.invisibleInWord("ave" + ZWJ + ZWSP + "reno").size());
    }

    @Test
    void wordBoundaryIsNotInsideAWord() {
        assertTrue(MalagasySignals.invisibleInWord("fa " + ZWSP + "maneho azy").isEmpty());
        assertTrue(MalagasySignals.invisibleInWord(ZWSP + "maneho").isEmpty());
        assertTrue(MalagasySignals.invisibleInWord("maneho" + ZWSP).isEmpty());
    }

    @Test
    void nonLatinScriptsAreSpellingNotAttack() {
        // ZWNJ is ordinary Persian orthography.
        assertTrue(MalagasySignals.invisibleInWord("می" + ZWNJ + "خواهم").isEmpty());
    }
}
