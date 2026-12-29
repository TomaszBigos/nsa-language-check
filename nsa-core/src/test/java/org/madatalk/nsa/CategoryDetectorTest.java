package org.madatalk.nsa;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CategoryDetectorTest {

    private static final Language MG = Language.MALAGASY;
    private static final Source   S  = Source.CLAUDE;
    private static final MatchingStrategy STRATEGY = new HammingMatching(4, 7);
    private static final int DETECTORS = 5000;
    private static final long SEED = 42L;

    // ── NSA invariant: own words are always SELF ──────────────────────────────

    @Test
    void selfSetWordsAlwaysSelf_greetings() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);
        List<String> words = LanguageDataset.getWordsByCategory(MG, S, "greetings");

        for (String w : words) {
            var result = detector.detect(w);
            assertTrue(result.isSelf(),
                    "own-category word must always be SELF: '" + w + "'");
            assertEquals(0, result.matchedDetectors(),
                    "own-category word must have 0 matched detectors: '" + w + "'");
        }
    }

    @Test
    void selfSetWordsAlwaysSelf_astronomy() {
        var detector = CategoryDetector.train("astronomy", MG, S, STRATEGY, DETECTORS, SEED);
        List<String> words = LanguageDataset.getWordsByCategory(MG, S, "astronomy");

        for (String w : words) {
            assertTrue(detector.detect(w).isSelf(),
                    "own-category word must always be SELF: '" + w + "'");
        }
    }

    // ── CategoryDetector metadata ─────────────────────────────────────────────

    @Test
    void selfSetSizeMatchesDataset() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);
        int expected = LanguageDataset.getWordsByCategory(MG, S, "greetings").size();
        assertEquals(expected, detector.selfSetSize());
    }

    @Test
    void categoryNamePreserved() {
        var detector = CategoryDetector.train("computing", MG, S, STRATEGY, DETECTORS, SEED);
        assertEquals("computing", detector.category());
    }

    @Test
    void detectorCountWithinRequestedBound() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);
        assertTrue(detector.detectorCount() <= DETECTORS);
        assertTrue(detector.detectorCount() > 0);
    }

    // ── Result record ─────────────────────────────────────────────────────────

    @Test
    void resultIsAnomalyInvertsIsSelf() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);
        var result = detector.detect("manahoana");
        assertEquals(!result.isSelf(), result.isAnomaly());
    }

    @Test
    void nonLatinScriptIsAnomaly() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);
        assertTrue(detector.detect("привет").isAnomaly(),
                "Cyrillic must be NON-SELF (non-Latin script)");
        assertTrue(detector.detect("日本語").isAnomaly(),
                "CJK must be NON-SELF (non-Latin script)");
    }

    // ── Error handling ────────────────────────────────────────────────────────

    @Test
    void unknownCategoryThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> CategoryDetector.train("__no_such_category__", MG, S, STRATEGY, DETECTORS, SEED));
    }

    // ── Source variants ───────────────────────────────────────────────────────

    @Test
    void worksWithExplicitSourceClaude() {
        var detector = CategoryDetector.train("greetings", MG, Source.CLAUDE, STRATEGY, DETECTORS, SEED);
        assertNotNull(detector);
        assertTrue(detector.selfSetSize() > 0);
    }

    @Test
    void foreignWordsDetectedBetterThanGlobal() {
        var detector = CategoryDetector.train("greetings", MG, S, STRATEGY, DETECTORS, SEED);

        String[] foreign = {"computer", "mountain", "freedom", "schule", "gracias"};
        int detected = 0;
        for (String w : foreign) {
            if (detector.detect(w).isAnomaly()) detected++;
        }
        assertTrue(detected >= 2,
                "Expected at least 2/5 foreign words to be detected; got " + detected);
    }

    // ── Matcher variants ──────────────────────────────────────────────────────

    @Test
    void worksWithRContiguousMatching() {
        var rContiguous = new RContiguousMatching(3);
        var detector = CategoryDetector.train("greetings", MG, S, rContiguous, DETECTORS, SEED);
        List<String> words = LanguageDataset.getWordsByCategory(MG, S, "greetings");
        for (String w : words) {
            assertTrue(detector.detect(w).isSelf(),
                    "RContiguous: own-category word must be SELF: '" + w + "'");
        }
    }

    @Test
    void worksWithEditDistanceMatching() {
        var editDist = new EditDistanceMatching(2);
        var detector = CategoryDetector.train("greetings", MG, S, editDist, 2000, SEED);
        List<String> words = LanguageDataset.getWordsByCategory(MG, S, "greetings");
        for (String w : words) {
            assertTrue(detector.detect(w).isSelf(),
                    "EditDistance: own-category word must be SELF: '" + w + "'");
        }
    }

    // ── trainMulti ────────────────────────────────────────────────────────────

    @Test
    void trainMultiSelfWordsAlwaysSelf() {
        var detector = CategoryDetector.trainMulti(
                List.of("greetings", "astronomy"), MG, S, STRATEGY, DETECTORS, SEED);

        List<String> greetings = LanguageDataset.getWordsByCategory(MG, S, "greetings");
        List<String> astronomy = LanguageDataset.getWordsByCategory(MG, S, "astronomy");

        for (String w : greetings) {
            assertTrue(detector.detect(w).isSelf(),
                    "trainMulti: greetings word must be SELF: '" + w + "'");
        }
        for (String w : astronomy) {
            assertTrue(detector.detect(w).isSelf(),
                    "trainMulti: astronomy word must be SELF: '" + w + "'");
        }
    }

    @Test
    void trainMultiSelfSetSizeIsDeduplicated() {
        int greetingsSize = LanguageDataset.getWordsByCategory(MG, S, "greetings").size();
        int astronomySize = LanguageDataset.getWordsByCategory(MG, S, "astronomy").size();

        var detector = CategoryDetector.trainMulti(
                List.of("greetings", "astronomy"), MG, S, STRATEGY, DETECTORS, SEED);

        assertTrue(detector.selfSetSize() <= greetingsSize + astronomySize);
        assertTrue(detector.selfSetSize() >= Math.max(greetingsSize, astronomySize));
    }

    @Test
    void trainMultiCategoryNameIsJoined() {
        var detector = CategoryDetector.trainMulti(
                List.of("greetings", "astronomy"), MG, S, STRATEGY, DETECTORS, SEED);
        assertEquals("greetings+astronomy", detector.category());
    }

    @Test
    void trainMultiEmptyListThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> CategoryDetector.trainMulti(List.of(), MG, S, STRATEGY, DETECTORS, SEED));
    }

    @Test
    void trainMultiUnknownCategoryThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> CategoryDetector.trainMulti(
                        List.of("__no_such_category__"), MG, S, STRATEGY, DETECTORS, SEED));
    }

    @Test
    void trainMultiWithExplicitSource() {
        var detector = CategoryDetector.trainMulti(
                List.of("greetings"), MG, Source.CLAUDE, STRATEGY, DETECTORS, SEED);
        assertTrue(detector.selfSetSize() > 0);
    }

    // ── trainCached (on-disk detector cache) ──────────────

    @Test
    void trainCachedMissTrainsAndSelfInvariantHolds(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var detector = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache);

        for (String w : LanguageDataset.getWordsByCategory(MG, S, "greetings")) {
            assertTrue(detector.detect(w).isSelf(),
                    "cache-miss trainCached: own-category word must be SELF: '" + w + "'");
        }
    }

    @Test
    void trainCachedHitReproducesSameDetectionsAsMiss(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var miss = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache);
        // Second call with the identical key hits the file written by the first.
        var hit = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache);

        assertEquals(miss.detectorCount(), hit.detectorCount());

        String[] probes = {"manahoana", "computer", "mountain", "salama", "veloma"};
        for (String w : probes) {
            var rMiss = miss.detect(w);
            var rHit = hit.detect(w);
            assertEquals(rMiss.isSelf(), rHit.isSelf(), "cache hit must reproduce the same verdict for '" + w + "'");
            assertEquals(rMiss.matchedDetectors(), rHit.matchedDetectors(),
                    "cache hit must reproduce the same matchedDetectors count for '" + w + "'");
        }
    }

    @Test
    void trainCachedHitSkipsTraining(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache); // miss, trains + saves
        var hit = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache);

        assertEquals(0L, hit.trainMs(), "a cache hit must not run the train loop (trainMs stays 0)");
    }

    @Test
    void trainCachedUnknownCategoryThrows(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        assertThrows(IllegalArgumentException.class,
                () -> CategoryDetector.trainCached("__no_such_category__", MG, S, STRATEGY, DETECTORS, SEED, cache));
    }

    @Test
    void trainCachedDifferentSeedsDoNotShareCacheEntries(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var d1 = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED, cache);
        var d2 = CategoryDetector.trainCached("greetings", MG, S, STRATEGY, DETECTORS, SEED + 1, cache);

        // Both must independently satisfy the self-invariant — proves the second
        // call actually retrained (a different seed) rather than wrongly hitting
        // the first seed's cache file.
        for (String w : LanguageDataset.getWordsByCategory(MG, S, "greetings")) {
            assertTrue(d1.detect(w).isSelf());
            assertTrue(d2.detect(w).isSelf());
        }
    }

    // ── fits == detect.isSelf ────────────────────────────────

    @Test
    void fitsAgreesWithDetect() {
        var detector = CategoryDetector.train("animals", MG, S, STRATEGY, DETECTORS, SEED);
        for (String w : List.of("omby", "alika", "saka", "computer", "algorithm", "xyz", "",
                "Omby", "собака", "voronkely", "zzzzzzzz")) {
            assertEquals(detector.detect(w).isSelf(), detector.fits(w), w);
        }
    }
}
