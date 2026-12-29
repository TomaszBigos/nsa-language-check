package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.Confusables;

/**
 * Whether a token qualifies as character-swap material, and the normalization itself: pure functions, no training of
 * 261 categories.
 * <p>Two boundaries recorded here as tests, both from the material, not from theory:
 * <ul>
 * <li><b>short words must qualify.</b> Attacks target {@code amin} (4 letters, exactly {@code router.short-max-len})
 * and {@code ary} (3), so the anchor length is bounded by the word length; otherwise the whole homoglyph family is
 * lost in the router;</li>
 * <li><b>authentic Greek must not qualify wholesale.</b> Greek shares 7 letters with the table, so "contains a
 * confusable" holds for almost every Greek word.</li>
 * </ul>
 */
class MalagasyHomoglyphTest {

    @Test
    @DisplayName("a 4-letter token with Cyrillic a qualifies despite its length")
    void shortTokenWithCyrillicA() {
        // amin'ny -> token `amin`, first character U+0430.
        assertTrue(Confusables.isCandidate("аmin"));
        assertEquals("amin", Confusables.normalize("аmin"));
    }

    @Test
    @DisplayName("a 3-letter token too, if all of it is the anchor")
    void threeCharToken() {
        assertTrue(Confusables.isCandidate("аry"));
        assertEquals("ary", Confusables.normalize("аry"));
    }

    @Test
    @DisplayName("a long word with a swapped character inside")
    void longWordWithConfusableInside() {
        assertTrue(Confusables.isCandidate("fanjakаna"));
        assertEquals("fanjakana", Confusables.normalize("fanjakаna"));
    }

    @Test
    @DisplayName("a purely Malagasy token is not a candidate")
    void plainMalagasyToken() {
        assertFalse(Confusables.isCandidate("fanjakana"));
        assertEquals("fanjakana", Confusables.normalize("fanjakana"));
    }

    @Test
    @DisplayName("short Greek words do not qualify wholesale")
    void greekFunctionWordsAreNotCandidates() {
        // θα / που / τον: each has letters OUTSIDE the table next to those in it, so the longest anchor is shorter
        // than the word.
        assertFalse(Confusables.isCandidate("θα"));
        assertFalse(Confusables.isCandidate("που"));
        assertFalse(Confusables.isCandidate("τον"));
    }

    @Test
    @DisplayName("nor does a longer Greek word with one letter outside the table")
    void longerGreekWordIsNotACandidate() {
        assertFalse(Confusables.isCandidate("ανθρωπος"));
    }

    @Test
    @DisplayName("a token without a confusable is never a candidate, even if all Latin")
    void noConfusableNoCandidate() {
        assertFalse(Confusables.isCandidate("malagasy"));
        assertFalse(Confusables.isCandidate(""));
    }

    @Test
    @DisplayName("the length floor cuts 1-2 letter tokens that normalize into a function word")
    void lengthFloorRejectsOneAndTwoCharTokens() {
        // Measured on control documents: Greek "να" -> "va", Bulgarian "е" -> "e".
        assertFalse(MalagasyWordClassifier.isHomoglyphCandidate("να", 3));
        assertFalse(MalagasyWordClassifier.isHomoglyphCandidate("е", 3));
        // Cele prawdziwych atakow sa po drugiej stronie podlogi.
        assertTrue(MalagasyWordClassifier.isHomoglyphCandidate("аry", 3));
        assertTrue(MalagasyWordClassifier.isHomoglyphCandidate("аmin", 3));
    }

    @Test
    @DisplayName("normalization leaves characters outside the table alone")
    void deconfuseLeavesOtherCharactersAlone() {
        assertEquals("fahefana", Confusables.normalize("fahefana"));
        assertEquals("tanà", Confusables.normalize("tanà"));
    }

    @Test
    @DisplayName("greka i ormianskie tez sa w tabeli")
    void greekAndArmenianMappings() {
        assertEquals("apo", Confusables.normalize("αρo"));
        assertEquals("asa", Confusables.normalize("աsa"));
    }
}
