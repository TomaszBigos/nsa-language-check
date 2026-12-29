package org.madatalk.nsa;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The inverted detector index must answer {@code isSelf} exactly like the linear
 * packed scan — for every matcher configuration, detector length mix and word shape, including
 * the cases where it has to decline and fall back ('#', characters outside the alphabet).
 */
class DetectorIndexTest {

    /** Every fast path answers like the definition, {@code detect()} over all detectors; returns the self count. */
    private static int assertSame(NegativeSelectionAlgorithm nsa, List<String> words, String what) {
        int self = 0;
        for (String w : words) {
            boolean expected = !nsa.detect(w).isAnomaly();
            assertEquals(expected, nsa.isSelf(w), what + " word=" + w);
            assertEquals(expected, nsa.isSelf(NsaQuery.of(w)), what + " query word=" + w);
            if (expected) self++;
        }
        return self;
    }

    private static String word(Random rnd, String alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet.charAt(rnd.nextInt(alphabet.length())));
        return sb.toString();
    }

    @Test
    void randomDetectorSetsAllMatcherConfigs() {
        var rnd = new Random(20260926L);
        List<MatchingStrategy> strategies = List.of(
                new HammingMatching(4, 6), new HammingMatching(4, 7), new HammingMatching(0, 6),
                new HammingMatching(3, 8), new HammingMatching(2, 3), new HammingMatching(1, 12),
                new HammingMatching(4, 5), new HammingMatching(5, 6), new HammingMatching(3, 5),   // Req 1 / mixed
                new RContiguousMatching(1), new RContiguousMatching(2), new RContiguousMatching(3),
                new RContiguousMatching(4), new RContiguousMatching(5));
        String detAlphabet = "abcdeklmnoyzą";
        String wordAlphabet = "abcdeklmnoyząxQ#é";   // x/Q/é/#: outside the detector alphabet
        int selfSeen = 0, total = 0;
        for (var s : strategies) {
            for (int set = 0; set < 6; set++) {
                var dets = new ArrayList<String>();
                int n = 1 + rnd.nextInt(400);
                for (int i = 0; i < n; i++) dets.add(word(rnd, detAlphabet, 1 + rnd.nextInt(14)));
                var nsa = new NegativeSelectionAlgorithm(List.of("x"), s, 1L);
                nsa.loadDetectors(dets);
                var words = new ArrayList<String>();
                for (int i = 0; i < 400; i++) words.add(word(rnd, rnd.nextInt(4) == 0 ? wordAlphabet : detAlphabet, rnd.nextInt(16)));
                words.addAll(dets.subList(0, Math.min(20, dets.size())));
                selfSeen += assertSame(nsa, words, s.name() + " set " + set);
                total += words.size();
            }
        }
        // the comparison is only meaningful if both answers actually occur
        assertTrue(selfSeen > 100 && selfSeen < total - 100, "self " + selfSeen + " of " + total);
    }

    /**
     * The char -> dense-code table against the encoded path. Detector alphabets reach past the
     * table bound U+0250 (ə U+0259, ṣ U+1E63); a word with such a char or with '#' goes back to
     * encoding, x/é/ŋ are below the bound but outside the detectors. Detectors of 4–8 chars, so the
     * production hamming(4,6) has requirement 2 for most word lengths (the char path answers).
     */
    @Test
    void charPairsAgreeWithEncodedWords() {
        var rnd = new Random(20261010L);
        String detAlphabet = "abdeiklmnorsṣtvyzəł";
        String wordAlphabet = "abdeiklmnorsṣtvyzəłxé#ŋ";
        int decided = 0, self = 0, total = 0;
        for (var s : List.<MatchingStrategy>of(new HammingMatching(4, 6), new HammingMatching(4, 7), new HammingMatching(3, 5))) {
            for (int set = 0; set < 8; set++) {
                var dets = new ArrayList<String>();
                for (int i = 0; i < 3000; i++) dets.add(word(rnd, detAlphabet, 4 + rnd.nextInt(5)));
                var nsa = new NegativeSelectionAlgorithm(List.of("x"), s, 1L);
                nsa.loadDetectors(dets);
                var idx = DetectorIndex.build(PackedDetectors.of(nsa.getDetectors()), s);
                for (int i = 0; i < 2000; i++) {
                    String w = word(rnd, rnd.nextInt(3) == 0 ? wordAlphabet : detAlphabet, 1 + rnd.nextInt(12));
                    boolean expected = !nsa.detect(w).isAnomaly();
                    assertEquals(expected, nsa.isSelf(NsaQuery.of(w)), s.name() + " word=" + w);
                    assertEquals(expected, nsa.isSelf(w), s.name() + " String word=" + w);
                    var q = NsaQuery.of(w);
                    if (idx != null && q.tableChars && idx.anyPairChars(q.word) != null) decided++;
                    if (expected) self++;
                    total++;
                }
            }
        }
        // the char path must actually answer, and both answers must occur
        assertTrue(decided > total / 4, "decided by chars " + decided + " of " + total);
        assertTrue(self > 100 && self < total - 100, "self " + self + " of " + total);
    }

    /**
     * ONE query per word asked of many detector sets — each set has its own alphabet, so the
     * reused code buffer is re-filled per set; a stale fill would show up as a wrong answer here.
     */
    @Test
    void oneQuerySharedAcrossManyCategories() {
        var rnd = new Random(27092026L);
        // Polish data: PolishDataCoreTest in nsa-polish (the core does not depend on nsa-data-polish).
        for (var c : List.<Object[]>of(new Object[]{Language.MALAGASY, Source.MERGED})) {
            var lang = (Language) c[0];
            var src = (Source) c[1];
            var cats = LanguageDataset.getCategories(lang, src);
            var all = LanguageDataset.getEntries(lang, src);
            for (var s : List.<MatchingStrategy>of(new HammingMatching(4, 6), new RContiguousMatching(3))) {
                var sets = new ArrayList<NegativeSelectionAlgorithm>();
                for (int k = 0; k < 8; k++) {
                    var nsa = new NegativeSelectionAlgorithm(
                            LanguageDataset.getWordsByCategory(lang, src, cats.get(rnd.nextInt(cats.size()))), s, 42L + k);
                    nsa.train(3000);
                    sets.add(nsa);
                }
                int self = 0, total = 0;
                for (int i = 0; i < 600; i++) {
                    String w = i % 5 == 0 ? word(rnd, "abcdefghijklmnoprstuwyząęó#Q", 1 + rnd.nextInt(12))
                            : all.get(rnd.nextInt(all.size())).word();
                    var q = NsaQuery.of(w);
                    for (var nsa : sets) {
                        boolean expected = nsa.isSelf(w);
                        assertEquals(expected, nsa.isSelf(q), lang + " " + s.name() + " word=" + w);
                        if (expected) self++;
                        total++;
                    }
                }
                assertTrue(self > 50 && self < total - 50, "self " + self + " of " + total);
            }
        }
    }

    @Test
    void realCategoriesBothLanguagesBothMatchers() {
        var rnd = new Random(26092026L);
        List<MatchingStrategy> strategies = List.of(new HammingMatching(4, 6), new RContiguousMatching(3));
        // Polish data: PolishDataCoreTest in nsa-polish (the core does not depend on nsa-data-polish).
        var cases = List.<Object[]>of(
                new Object[]{Language.MALAGASY, Source.MERGED});
        for (Object[] c : cases) {
            var lang = (Language) c[0];
            var src = (Source) c[1];
            var cats = LanguageDataset.getCategories(lang, src);
            var all = LanguageDataset.getEntries(lang, src);
            var words = new ArrayList<String>();
            for (int i = 0; i < 1500; i++) words.add(all.get(rnd.nextInt(all.size())).word());
            words.addAll(List.of("komputer", "algorithm", "ordinateur", "Straße", "fanjakana", "a#b", "", "q", "zzzzzzzzzzzzzzzzzzzz"));
            for (var s : strategies) {
                for (int k = 0; k < 3; k++) {
                    String cat = cats.get(rnd.nextInt(cats.size()));
                    var self = LanguageDataset.getWordsByCategory(lang, src, cat);
                    var nsa = new NegativeSelectionAlgorithm(self, s, 42L);
                    nsa.train(3000);
                    int fit = assertSame(nsa, words, lang + " " + cat + " " + s.name());
                    assertTrue(fit > 0, "no word fits " + cat);
                }
            }
        }
    }

    /**
     * With the production matcher the pair bitmap is actually built for a real category —
     * otherwise every comparison above would pass on the counting fallback alone.
     */
    @Test
    void productionMatcherBuildsPairBitmap() {
        var cats = LanguageDataset.getCategories(Language.MALAGASY, Source.MERGED);
        var nsa = new NegativeSelectionAlgorithm(
                LanguageDataset.getWordsByCategory(Language.MALAGASY, Source.MERGED, cats.get(0)),
                new HammingMatching(4, 6), 42L);
        nsa.train(3000);
        var packed = PackedDetectors.of(nsa.getDetectors());
        var idx = DetectorIndex.build(packed, new HammingMatching(4, 6));
        assertNotNull(idx);
        assertTrue(idx.hasPairs(), "pair bitmap not built for hamming(4,6)");
        // The bitmap covers every word length there, so the per-detector lists are dropped
        assertTrue(idx.listsDropped(), "per-detector lists kept for hamming(4,6)");
        // And the char table with it, or the char path would never run in production
        assertTrue(idx.hasPairByChar(), "char -> dense table not built for hamming(4,6)");
    }
}
