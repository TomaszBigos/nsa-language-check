package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The pool index must give, for every set it decides, exactly the answer of that set's own
 * {@link NegativeSelectionAlgorithm#isSelf(NsaQuery)} — over pools wider than one mask word (70 sets), detector
 * alphabets past U+0250, sets with the pad '#' in their alphabet (not decided), empty sets, and words with '#',
 * characters no detector has, upper case and non-Latin script.
 */
class PoolIndexTest {

    private static String word(Random rnd, String alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet.charAt(rnd.nextInt(alphabet.length())));
        return sb.toString();
    }

    private static List<NegativeSelectionAlgorithm> pool(Random rnd, MatchingStrategy s, int sets, String alphabet,
                                                          int minLen, int maxLen, int maxDetectors) {
        var out = new ArrayList<NegativeSelectionAlgorithm>();
        for (int k = 0; k < sets; k++) {
            var dets = new ArrayList<String>();
            int n = k == 3 ? 0 : 1 + rnd.nextInt(maxDetectors);                 // set 3: no detectors at all
            String a = k == 5 ? alphabet + "#" : alphabet;                       // set 5: pad in the alphabet
            for (int i = 0; i < n; i++) dets.add(word(rnd, a, minLen + rnd.nextInt(maxLen - minLen + 1)));
            var nsa = new NegativeSelectionAlgorithm(List.of("x"), s, 1L);
            nsa.loadDetectors(dets);
            out.add(nsa);
        }
        return out;
    }

    /** Asserts every decided answer; returns {decided, self among decided, total}. */
    private static int[] check(List<NegativeSelectionAlgorithm> sets, List<String> words, String what) {
        var idx = PoolIndex.buildFor(sets);
        assertNotNull(idx, what);
        int decided = 0, self = 0, total = 0;
        for (String w : words) {
            long[] a = idx.answer(NsaQuery.of(w));
            for (int s = 0; s < sets.size(); s++) {
                total++;
                if (!PoolIndex.decided(a, s)) continue;
                decided++;
                boolean expected = sets.get(s).isSelf(NsaQuery.of(w));
                assertEquals(expected, PoolIndex.self(a, s), what + " set " + s + " word=" + w);
                if (expected) self++;
            }
        }
        return new int[]{decided, self, total};
    }

    @Test
    void decidedAnswersEqualIsSelf() {
        var rnd = new Random(20261011L);
        String detAlphabet = "abdeiklmnorstvyzəłṣ";
        String wordAlphabet = "abdeiklmnorstvyzəłṣxé#ŋQ";
        List<MatchingStrategy> strategies = List.of(
                new HammingMatching(4, 6), new HammingMatching(4, 7), new HammingMatching(3, 5),
                new HammingMatching(2, 3), new HammingMatching(4, 5), new HammingMatching(5, 6),
                new HammingMatching(0, 6), new HammingMatching(1, 12),
                new RContiguousMatching(1), new RContiguousMatching(2), new RContiguousMatching(3),
                new RContiguousMatching(4));
        int decidedAll = 0, selfAll = 0;
        for (var s : strategies) {
            boolean production = s instanceof RContiguousMatching rc ? rc.r() == 3 : s.name().contains("max-distance=4, length=6");
            var sets = pool(rnd, s, 70, detAlphabet, 1, production ? 9 : 14, 300);
            var words = new ArrayList<String>();
            for (int i = 0; i < 300; i++) {
                words.add(word(rnd, rnd.nextInt(4) == 0 ? wordAlphabet : detAlphabet, rnd.nextInt(14)));
            }
            words.addAll(List.of("", "a", "ab", "жaba", "ABDE", "abd#e", sets.get(0).getDetectors().get(0)));
            int[] r = check(sets, words, s.name());
            // the index must actually decide (a loose matcher like hamming(4,7) over random detectors leaves
            // no word self, so "both answers occur" is asked of all matchers together)
            assertTrue(r[0] > r[2] / 3, s.name() + ": decided " + r[0] + " of " + r[2]);
            decidedAll += r[0];
            selfAll += r[1];
        }
        assertTrue(selfAll > 1000 && selfAll < decidedAll - 1000, "self " + selfAll + " of decided " + decidedAll);
    }

    @Test
    void productionShapedPoolsDecideAlmostEverything() {
        // hamming(4,6) over detectors of 4-8 letters and r=3: the two production matchers. Words of 5+ letters
        // (what passes the router) are decided for every set without '#' in its alphabet.
        var rnd = new Random(7L);
        String alphabet = "abdefghiklmnoprstvyz";
        for (var s : List.<MatchingStrategy>of(new HammingMatching(4, 6), new RContiguousMatching(3))) {
            var sets = pool(rnd, s, 130, alphabet, 4, 8, 3000);
            var words = new ArrayList<String>();
            for (int i = 0; i < 200; i++) words.add(word(rnd, alphabet, 5 + rnd.nextInt(8)));
            int[] r = check(sets, words, s.name());
            int undecidable = 200 * 2;   // set 3 (no detectors, Hamming only) and set 5 ('#') for every word
            assertTrue(r[0] >= r[2] - undecidable, s.name() + ": decided " + r[0] + " of " + r[2]);
        }
    }

    @Test
    void nonLatinWordIsSelfNowhere() {
        var rnd = new Random(3L);
        var sets = pool(rnd, new RContiguousMatching(3), 10, "abc", 3, 6, 50);
        long[] a = PoolIndex.buildFor(sets).answer(NsaQuery.of("жолудь"));
        for (int s = 0; s < 10; s++) {
            assertTrue(PoolIndex.decided(a, s));
            assertFalse(PoolIndex.self(a, s));
        }
    }

    @Test
    void mixedMatchersOrUncoveredKindsGiveNoIndex() {
        var rnd = new Random(5L);
        var sets = new ArrayList<>(pool(rnd, new RContiguousMatching(3), 3, "abc", 3, 6, 20));
        sets.addAll(pool(rnd, new RContiguousMatching(2), 1, "abc", 3, 6, 20));
        assertNull(PoolIndex.buildFor(sets), "different r");
        assertNull(PoolIndex.buildFor(pool(rnd, new RContiguousMatching(5), 3, "abc", 5, 8, 20)), "r > 4");
        assertNull(PoolIndex.buildFor(pool(rnd, new EditDistanceMatching(2), 3, "abc", 3, 6, 20)), "edit distance");
    }
}
