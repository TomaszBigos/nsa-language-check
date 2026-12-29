package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NegativeSelectionAlgorithmTest {

    private static final List<String> SELF = List.of("aabba", "ccddc", "mmnnm", "ppqqp", "xxyyx");

    // ── Training ──────────────────────────────────────────────────────────────

    @Test
    void trainingProducesDetectors() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(200, true);
        assertTrue(nsa.detectorCount() > 0);
    }

    @Test
    void detectorCountDoesNotExceedTarget() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(100, true);
        assertTrue(nsa.detectorCount() <= 100);
    }

    @Test
    void retrainingResetsDetectors() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(200, true);
        int first = nsa.detectorCount();
        nsa.train(50, true);
        int second = nsa.detectorCount();
        assertTrue(second <= 50);
        // After retraining with smaller target the count should differ or reset
        assertNotEquals(first, second, "retrain with target=50 must reset detector list");
    }

    @Test
    void sameSeedProducesDeterministicDetectorCount() {
        var strategy = new RContiguousMatching(3);
        NegativeSelectionAlgorithm a = new NegativeSelectionAlgorithm(SELF, strategy, 77L);
        NegativeSelectionAlgorithm b = new NegativeSelectionAlgorithm(SELF, strategy, 77L);
        a.train(150, true);
        b.train(150, true);
        assertEquals(a.detectorCount(), b.detectorCount());
    }

    // ── Self-set invariant ────────────────────────────────────────────────────
    // Detectors are guaranteed to never match any word in the self-set,
    // so self words must always be classified as SELF (not anomaly).

    @Test
    void selfWordsAreNeverClassifiedAsAnomaly_rcontiguous() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(500, true);
        for (String word : SELF) {
            assertFalse(nsa.detect(word).isAnomaly(),
                    "Self word '" + word + "' must not be anomaly");
        }
    }

    @Test
    void selfWordsAreNeverClassifiedAsAnomaly_hamming() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new HammingMatching(2, 6), 42L);
        nsa.train(300, true);
        for (String word : SELF) {
            assertFalse(nsa.detect(word).isAnomaly(),
                    "Self word '" + word + "' must not be anomaly");
        }
    }

    @Test
    void selfWordsAreNeverClassifiedAsAnomaly_editDistance() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new EditDistanceMatching(2), 42L);
        nsa.train(300, true);
        for (String word : SELF) {
            assertFalse(nsa.detect(word).isAnomaly(),
                    "Self word '" + word + "' must not be anomaly");
        }
    }

    // ── Non-Latin script ──────────────────────────────────────────────────────

    @Test
    void nonLatinScriptIsImmediatelyAnomaly() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(10, true);  // barely any detectors needed; script check is pre-detection
        NegativeSelectionAlgorithm.DetectionResult result = nsa.detect("привет");
        assertTrue(result.isAnomaly());
        assertTrue(result.nonLatinScript());
        assertTrue(result.matchedDetectors().isEmpty());
    }

    @Test
    void nonLatinDetectionIgnoresDetectors() {
        // Even with 0 detectors the non-Latin word should be anomaly
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(0, true);
        assertEquals(0, nsa.detectorCount());
        assertTrue(nsa.detect("日本語").isAnomaly());
    }

    // ── DetectionResult metadata ──────────────────────────────────────────────

    @Test
    void detectionResultWordIsLowercased() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(100, true);
        NegativeSelectionAlgorithm.DetectionResult r = nsa.detect("AABBA");
        assertEquals("aabba", r.word());
    }

    @Test
    void nonLatinResultHasEmptyMatchedDetectorsList() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(200, true);
        NegativeSelectionAlgorithm.DetectionResult r = nsa.detect("こんにちは");
        assertTrue(r.matchedDetectors().isEmpty());
        assertTrue(r.nonLatinScript());
    }

    @Test
    void getDetectorsIsUnmodifiable() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(50, true);
        var dets = nsa.getDetectors();
        assertThrows(UnsupportedOperationException.class, () -> dets.add("test"));
    }

    // ── loadDetectors (on-disk detector cache rehydration) ──

    @Test
    void loadDetectorsReplacesCurrentDetectorList() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(200, true);
        assertTrue(nsa.detectorCount() > 0);

        var cached = List.of("qqqqq", "zzzzz", "wwwww");
        nsa.loadDetectors(cached);

        assertEquals(cached.size(), nsa.detectorCount());
        assertEquals(cached, nsa.getDetectors());
    }

    @Test
    void loadDetectorsWithoutPriorTrainingWorksForDetect() {
        // Never calling train() before loadDetectors() must still leave detect()
        // fully functional — this is the exact path a cache hit takes.
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.loadDetectors(List.of("qqqqq", "zzzzz"));

        assertEquals(2, nsa.detectorCount());
        // Self-set words never contain "qqq"/"zzz" 3-grams, so they stay SELF.
        for (String s : SELF) {
            assertFalse(nsa.detect(s).isAnomaly(), "self-set word must stay SELF after loadDetectors: " + s);
        }
    }

    @Test
    void loadDetectorsResetsLastTrainAttempts() {
        NegativeSelectionAlgorithm nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L);
        nsa.train(200, true);
        assertTrue(nsa.lastTrainAttempts() > 0);

        nsa.loadDetectors(List.of("qqqqq"));
        assertEquals(0, nsa.lastTrainAttempts());
    }

    // ── count / isSelf == detect ─────────────────────────────

    @Test
    void countAndIsSelfAgreeWithDetectForAllMatchers() {
        // self words, near-self, foreign, short, empty, uppercase, non-Latin: every branch of detect()
        var words = List.of("aabba", "ccddc", "aabbx", "zzzzz", "qwerty", "ab", "", "AABBA",
                "algorithm", "omby", "ordinateur", "привет", "日本語", "xxyyxxyy", "mmnnmpp");
        for (MatchingStrategy s : List.of(new RContiguousMatching(3), new HammingMatching(4, 6),
                new EditDistanceMatching(2))) {
            var nsa = new NegativeSelectionAlgorithm(SELF, s, 42L);
            nsa.train(300, true);
            for (String w : words) {
                var full = nsa.detect(w);
                var cnt = nsa.count(w);
                assertEquals(full.isAnomaly(), cnt.isAnomaly(), s.name() + " / " + w);
                assertEquals(full.matchedDetectors().size(), cnt.matchedDetectors(), s.name() + " / " + w);
                assertEquals(!full.isAnomaly(), nsa.isSelf(w), s.name() + " / " + w);
            }
        }
    }

    // ── Hamming detectors stored cut to normalizedLength ────

    @Test
    void hammingDetectorsCutToNormalizedLengthMatchExactlyLikeFullOnes() {
        var rnd = new java.util.Random(7);
        String letters = "abdefghijklmnoprstvyzłé";
        for (int[] cfg : new int[][]{{4, 6}, {4, 7}, {3, 8}, {2, 5}}) {
            var h = new HammingMatching(cfg[0], cfg[1]);
            var full = new java.util.ArrayList<String>();
            for (int i = 0; i < 400; i++) full.add(randomWord(rnd, letters, 1 + rnd.nextInt(20)));
            var nsa = new NegativeSelectionAlgorithm(List.of("x"), h, 1);
            nsa.loadDetectors(full);
            assertTrue(nsa.getDetectors().stream().allMatch(d -> d.length() <= cfg[1]), "stored cut");
            for (int w = 0; w < 3000; w++) {
                String word = randomWord(rnd, letters + "cqux", 1 + rnd.nextInt(14));
                int expected = 0;
                for (String d : full) if (h.matches(word, d)) expected++;
                assertEquals(expected, nsa.count(word).matchedDetectors(), word + " " + h.name());
                assertEquals(expected == 0, nsa.isSelf(NsaQuery.of(word)), word + " " + h.name());
            }
        }
    }

    @Test
    void rContiguousDetectorsAreNotCut() {
        var full = List.of("abcdefghijklmnop", "qrstuvwxyzabcdef");
        var nsa = new NegativeSelectionAlgorithm(List.of("x"), new RContiguousMatching(3), 1);
        nsa.loadDetectors(full);
        assertEquals(full, nsa.getDetectors());
    }

    // ── training asks the self-set index ────────────────────

    @Test
    void trainingWithTheSelfIndexYieldsTheSameDetectorsAsTheLinearScan() {
        var rnd = new java.util.Random(11);
        String letters = "abdefghijklmnoprstvyzłé";
        var corpus = new java.util.ArrayList<String>();
        for (int i = 0; i < 400; i++) corpus.add(randomWord(rnd, letters + "cqux", 2 + rnd.nextInt(10)));
        var markov = MarkovCandidateGenerator.train(corpus, 2);
        var wideAlphabet = new StringBuilder();
        for (char c = 'a'; wideAlphabet.length() < 300; c++) if (Character.isLetter(c)) wideAlphabet.append(c);
        List<MatchingStrategy> strategies = List.of(new HammingMatching(4, 6), new HammingMatching(4, 7),
                new HammingMatching(3, 8), new HammingMatching(2, 5), new HammingMatching(0, 6),
                new RContiguousMatching(2), new RContiguousMatching(3), new RContiguousMatching(4),
                new RContiguousMatching(5), new EditDistanceMatching(2));
        for (MatchingStrategy s : strategies) {
            for (int set = 0; set < 5; set++) {
                String alphabet = set == 3 ? letters + "#" : set == 4 ? wideAlphabet.toString() : letters;
                var self = new java.util.ArrayList<String>();
                // set 3: '#' in the self set (no Hamming index); set 4: > 256 distinct characters (no index at all)
                int size = set == 4 ? 400 : 20 + rnd.nextInt(180);
                for (int i = 0; i < size; i++) self.add(randomWord(rnd, alphabet, 1 + rnd.nextInt(14)));
                for (DetectorCandidateGenerator gen : List.of(markov,
                        new UniformRandomCandidateGenerator((letters + "cqux#").toCharArray()))) {
                    var withIndex = train(self, s, 40L + set, gen, true);
                    var linear = train(self, s, 40L + set, gen, false);
                    String what = s.name() + " / set " + set + " / " + gen.name();
                    assertEquals(linear.getDetectors(), withIndex.getDetectors(), what);
                    assertEquals(linear.lastTrainAttempts(), withIndex.lastTrainAttempts(), what);
                }
            }
        }
    }

    private static NegativeSelectionAlgorithm train(List<String> self, MatchingStrategy s, long seed,
                                                    DetectorCandidateGenerator gen, boolean selfIndex) {
        var nsa = new NegativeSelectionAlgorithm(self, s, seed, gen);
        nsa.train(150, selfIndex);
        return nsa;
    }

    private static String randomWord(java.util.Random rnd, String letters, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(letters.charAt(rnd.nextInt(letters.length())));
        return sb.toString();
    }
}
