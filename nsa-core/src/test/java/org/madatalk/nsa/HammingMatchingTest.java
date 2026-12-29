package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HammingMatchingTest {

    // ── Identical strings ─────────────────────────────────────────────────────

    @Test
    void identicalStringsDistanceIsZero() {
        assertTrue(new HammingMatching(0, 5).matches("hello", "hello"));
    }

    // ── Threshold boundary ────────────────────────────────────────────────────

    @Test
    void matchesWhenDiffsExactlyAtThreshold() {
        // "hello" vs "hells": 1 diff at position 4
        assertTrue(new HammingMatching(1, 5).matches("hello", "hells"));
    }

    @Test
    void noMatchWhenDiffsExceedThreshold() {
        // "hello" vs "hexyz": positions 2,3,4 differ → distance 3
        assertFalse(new HammingMatching(2, 5).matches("hello", "hexyz"));
    }

    @Test
    void matchesWhenDiffsEqualThresholdMinusOne() {
        // "abcde" vs "abcxy": 2 diffs, threshold=3 → match
        assertTrue(new HammingMatching(3, 5).matches("abcde", "abcxy"));
    }

    // ── Padding behaviour ─────────────────────────────────────────────────────

    @Test
    void shortStringsArePaddedWithHash() {
        // "hi" normalized to length 5 → "hi###"
        // "he" normalized → "he###"
        // Distance: position 1 ('i' vs 'e') = 1 diff → matches with threshold=1
        assertTrue(new HammingMatching(1, 5).matches("hi", "he"));
    }

    @Test
    void twoEmptyStringsMatchWithZeroThreshold() {
        // Both padded to "#####" → distance 0
        assertTrue(new HammingMatching(0, 5).matches("", ""));
    }

    // ── Truncation behaviour ──────────────────────────────────────────────────

    @Test
    void longStringsAreTruncatedToNormalizedLength() {
        // Only first 3 chars compared; "abcXXX" vs "abcYYY" → same prefix → distance 0
        assertTrue(new HammingMatching(0, 3).matches("abcXXX", "abcYYY"));
    }

    @Test
    void truncationCanCauseMatchWholeStringsDiffer() {
        // "abc123" vs "abc456": first 3 chars "abc"=="abc" → distance 0 → match even though tails differ
        assertTrue(new HammingMatching(0, 3).matches("abc123", "abc456"));
    }

    // ── name() ───────────────────────────────────────────────────────────────

    @Test
    void nameContainsThresholdAndLength() {
        String name = new HammingMatching(2, 8).name();
        assertTrue(name.contains("2") && name.contains("8"),
                "name should mention threshold and length, got: " + name);
    }

    // ── Scaled threshold ─────────────────────────────────────────────────────

    @Test
    void scaledThresholdFullLengthEqualsMaxDistance() {
        // Both strings exactly normalizedLength → threshold unchanged
        var m = new HammingMatching(4, 7);
        assertEquals(4, m.effectiveThreshold("abcdefg", "abcdefg"));
    }

    @Test
    void scaledThresholdShortStringsIsStricter() {
        // effLen=3, maxDistance=4, normalizedLength=7 → max(1, 4*3/7)=1
        var m = new HammingMatching(4, 7);
        assertEquals(1, m.effectiveThreshold("abc", "xyz"));
    }

    @Test
    void scaledThresholdZeroMaxDistanceStaysZero() {
        var m = new HammingMatching(0, 7);
        assertEquals(0, m.effectiveThreshold("abc", "def"));
        assertEquals(0, m.effectiveThreshold("", ""));
    }

    @Test
    void shortForeignWordsNoLongerMatchArbitrarily() {
        // "dom" (3 chars) vs "abc" (3 chars) with thr=4, len=7
        // Old: dist=3 ≤ 4 → match. New: scaledThreshold=1, dist=3 > 1 → no match.
        var m = new HammingMatching(4, 7);
        assertFalse(m.matches("dom", "abc"),
                "Short unrelated words must not match under scaled threshold");
    }

    @Test
    void longStringsKeepOriginalThreshold() {
        // Both 7+ chars → scaledThreshold == maxDistance
        var m = new HammingMatching(4, 7);
        // "abcdefg" vs "abcXYZg": 3 diffs ≤ 4 → match
        assertTrue(m.matches("abcdefg", "abcXYZg"));
        // "aaaaaaa" vs "bbbbbbb": 7 diffs > 4 → no match
        assertFalse(m.matches("aaaaaaa", "bbbbbbb"));
    }

    // ── Allocation-free matches == reference ───────────────────

    /** The pre- implementation: compare two materialized normalized copies. */
    private static boolean reference(HammingMatching m, int normalizedLength, String a, String b) {
        String na = m.normalize(a), nb = m.normalize(b);
        int threshold = m.effectiveThreshold(a, b), dist = 0;
        for (int i = 0; i < normalizedLength; i++) {
            if (na.charAt(i) != nb.charAt(i) && ++dist > threshold) return false;
        }
        return true;
    }

    @Test
    void virtualPaddingIsBitIdenticalToMaterializedPadding() {
        // alphabet includes the pad char itself and a non-Latin letter; lengths 0..10 straddle
        // every normalizedLength tested, so padding, truncation and "pad vs literal #" all occur
        char[] alphabet = {'a', 'b', 'c', 'n', 'y', '#', 'ł'};
        var rnd = new java.util.Random(20260925L);
        int checked = 0;
        for (int[] cfg : new int[][]{{4, 6}, {4, 7}, {0, 5}, {3, 8}, {1, 3}}) {
            var m = new HammingMatching(cfg[0], cfg[1]);
            for (int n = 0; n < 20_000; n++) {
                String a = random(rnd, alphabet, rnd.nextInt(11));
                String b = random(rnd, alphabet, rnd.nextInt(11));
                assertEquals(reference(m, cfg[1], a, b), m.matches(a, b),
                        () -> "hamming(" + cfg[0] + "," + cfg[1] + ") '" + a + "' vs '" + b + "'");
                checked++;
            }
        }
        assertEquals(100_000, checked);
    }

    private static String random(java.util.Random rnd, char[] alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet[rnd.nextInt(alphabet.length)]);
        return sb.toString();
    }
}