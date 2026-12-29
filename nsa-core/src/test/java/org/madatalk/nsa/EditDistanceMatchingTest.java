package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EditDistanceMatchingTest {

    // ── Identical strings ─────────────────────────────────────────────────────

    @Test
    void identicalStringsHaveZeroDistance() {
        assertTrue(new EditDistanceMatching(0).matches("abc", "abc"));
    }

    // ── Threshold boundary ────────────────────────────────────────────────────

    @Test
    void matchesWhenDistanceExactlyAtThreshold() {
        // "abc" → "axc": 1 substitution
        assertTrue(new EditDistanceMatching(1).matches("abc", "axc"));
    }

    @Test
    void noMatchWhenDistanceExceedsThreshold() {
        // "abc" → "xyz": 3 substitutions
        assertFalse(new EditDistanceMatching(2).matches("abc", "xyz"));
    }

    // ── Classic Levenshtein cases ─────────────────────────────────────────────

    @Test
    void kittenToSittingDistanceIsThree() {
        // levenshtein("kitten","sitting") = 3
        assertTrue(new EditDistanceMatching(3).matches("kitten", "sitting"));
        assertFalse(new EditDistanceMatching(2).matches("kitten", "sitting"));
    }

    @Test
    void saturdayToSundayDistanceIsThree() {
        // levenshtein("saturday","sunday") = 3
        assertTrue(new EditDistanceMatching(3).matches("saturday", "sunday"));
        assertFalse(new EditDistanceMatching(2).matches("saturday", "sunday"));
    }

    // ── Empty strings ─────────────────────────────────────────────────────────

    @Test
    void emptyToEmptyDistanceIsZero() {
        assertTrue(new EditDistanceMatching(0).matches("", ""));
    }

    @Test
    void emptyToStringDistanceIsStringLength() {
        // "" → "abc": 3 insertions
        assertTrue(new EditDistanceMatching(3).matches("", "abc"));
        assertFalse(new EditDistanceMatching(2).matches("", "abc"));
    }

    // ── Symmetry ─────────────────────────────────────────────────────────────

    @Test
    void distanceIsSymmetric() {
        var m = new EditDistanceMatching(4);
        // Levenshtein is symmetric, so matches(a,b) == matches(b,a)
        assertEquals(m.matches("kitten", "sitting"), m.matches("sitting", "kitten"));
        assertEquals(m.matches("abc", "xyz"), m.matches("xyz", "abc"));
    }

    // ── name() ───────────────────────────────────────────────────────────────

    @Test
    void nameContainsMaxDistance() {
        String name = new EditDistanceMatching(3).name();
        assertTrue(name.contains("3"), "name should mention threshold, got: " + name);
    }
}