package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RContiguousMatchingTest {

    // ── Basic match / no-match ────────────────────────────────────────────────

    @Test
    void matchesWhenSharedRGramExists() {
        // "hello" and "shell" share "hel" and "ell"
        assertTrue(new RContiguousMatching(3).matches("hello", "shell"));
    }

    @Test
    void noMatchWhenNoSharedRGram() {
        // "abc" vs "xyz" share no 2-gram
        assertFalse(new RContiguousMatching(2).matches("abc", "xyz"));
    }

    @Test
    void identicalStringsAlwaysMatch() {
        var m = new RContiguousMatching(4);
        assertTrue(m.matches("malagasy", "malagasy"));
    }

    // ── Length guard ─────────────────────────────────────────────────────────

    @Test
    void firstStringTooShortReturnsFalse() {
        // "ab" has no r=3 grams
        assertFalse(new RContiguousMatching(3).matches("ab", "xabcde"));
    }

    @Test
    void secondStringTooShortReturnsFalse() {
        assertFalse(new RContiguousMatching(3).matches("xabcde", "ab"));
    }

    @Test
    void bothStringsTooShortReturnsFalse() {
        assertFalse(new RContiguousMatching(5).matches("abc", "abc"));
    }

    // ── r = 1: single-character overlap ──────────────────────────────────────

    @Test
    void rOneMatchesOnSingleSharedChar() {
        assertTrue(new RContiguousMatching(1).matches("xyz", "avz"));  // share 'z'
    }

    @Test
    void rOneNoMatchWhenNoSharedChar() {
        assertFalse(new RContiguousMatching(1).matches("abc", "xyz"));
    }

    // ── Symmetry ──────────────────────────────────────────────────────────────
    // If s (length r) is a gram of a and appears in b, then s is also a gram of b
    // and appears in a — so matches(a,b) implies matches(b,a) and vice versa.

    @Test
    void matchingIsSymmetric() {
        var m = new RContiguousMatching(3);
        String a = "abcde";
        String b = "xabcz";
        // "abc" is a gram of a and appears in b → both directions must match
        assertEquals(m.matches(a, b), m.matches(b, a));
    }

    @Test
    void noMatchIsAlsoSymmetric() {
        var m = new RContiguousMatching(3);
        // "abc" and "xyz" share no 3-gram
        assertEquals(m.matches("abc", "xyz"), m.matches("xyz", "abc"));
    }

    // ── name() ───────────────────────────────────────────────────────────────

    @Test
    void nameContainsRValue() {
        String name = new RContiguousMatching(4).name();
        assertTrue(name.contains("4"), "name should mention r=4, got: " + name);
    }
}