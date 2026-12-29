package org.madatalk.nsa.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.DictionaryLookup;

/** The brand tokens of the typosquat scans — sorted, distinct, and a mask bound that never lies. */
class BrandTokensTest {

    @Test
    void sortedDistinctWithBinarySearch() {
        var b = BrandTokens.of(List.of("telma", "airtel", "mvola", "telma", "bni"));
        assertEquals(List.of("airtel", "bni", "mvola", "telma"), b.asList());
        assertTrue(b.contains("mvola"));
        assertFalse(b.contains("mvol"));
        assertTrue(BrandTokens.empty().isEmpty());
        assertFalse(BrandTokens.empty().contains("telma"));
    }

    /** mayBeWithin is false only where the true Levenshtein distance exceeds maxDistance (random pairs, d = 0..3). */
    @Test
    void theMaskBoundNeverRejectsAPairWithinTheDistance() {
        var rnd = new Random(12102026L);
        char[] alphabet = {'a', 'e', 'i', 'o', 'n', 't', 'r', 's', 'ł', 'ż', 'ą', '0', 'x'};
        int rejected = 0;
        for (int n = 0; n < 50_000; n++) {
            String brand = word(rnd, alphabet, 3 + rnd.nextInt(8));
            String w = word(rnd, alphabet, 1 + rnd.nextInt(12));
            var b = BrandTokens.of(List.of(brand));
            int d = DictionaryLookup.editDistance(w, brand);
            for (int max = 0; max <= 3; max++) {
                boolean may = b.mayBeWithin(0, BrandTokens.mask(w), max);
                if (d <= max) assertTrue(may, w + " / " + brand + " d=" + d + " max=" + max);
                if (!may) rejected++;
            }
        }
        assertTrue(rejected > 10_000, "the bound must also reject something, rejected " + rejected);
    }

    @Test
    void theBoundRejectsFarLettersUpToDistanceTwenty() {
        var b = BrandTokens.of(List.of("telma"));
        assertFalse(b.mayBeWithin(0, BrandTokens.mask("zzzzz"), 1));
        assertTrue(b.mayBeWithin(0, BrandTokens.mask("zzzzz"), 21));
    }

    private static String word(Random rnd, char[] alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet[rnd.nextInt(alphabet.length)]);
        return sb.toString();
    }

    /** The length range holds exactly the tokens within maxDistance in length. */
    @Test
    void theLengthRangeHoldsExactlyTheTokensWithinTheDistance() {
        var rnd = new Random(13);
        for (int round = 0; round < 200; round++) {
            var tokens = new java.util.ArrayList<String>();
            for (int k = rnd.nextInt(60); k > 0; k--) tokens.add("x".repeat(1 + rnd.nextInt(12)) + (char) ('a' + rnd.nextInt(26)));
            var b = BrandTokens.of(tokens);
            for (int length = 0; length < 16; length++) {
                for (int d = 0; d <= 3; d++) {
                    var inRange = new java.util.TreeSet<Integer>();
                    for (int p = b.nearStart(length, d); p < b.nearEnd(length, d); p++) assertTrue(inRange.add(b.byLength(p)));
                    for (int i = 0; i < b.size(); i++) {
                        assertEquals(Math.abs(b.get(i).length() - length) <= d, inRange.contains(i), b.get(i) + " " + length + " " + d);
                    }
                }
            }
        }
    }
}
