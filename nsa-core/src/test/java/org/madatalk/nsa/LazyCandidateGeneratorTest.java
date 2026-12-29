package org.madatalk.nsa;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LazyCandidateGeneratorTest {

    private static final List<String> CORPUS = List.of("computer", "keyboard", "network", "programming",
            "ordinateur", "clavier", "reseau", "tastatur", "netzwerk", "algorithm");

    @Test
    void notBuiltUntilFirstCandidateAndBuiltOnce() {
        var builds = new AtomicInteger();
        var lazy = new LazyCandidateGenerator("markov(lazy)", () -> {
            builds.incrementAndGet();
            return MarkovCandidateGenerator.train(CORPUS, 2);
        });
        assertEquals("markov(lazy)", lazy.name());
        assertFalse(lazy.isBuilt());
        lazy.next(5, new Random(1));
        lazy.next(6, new Random(2));
        assertTrue(lazy.isBuilt());
        assertEquals(1, builds.get());
    }

    @Test
    void sameCandidatesAsEagerGenerator() {
        var eager = MarkovCandidateGenerator.train(CORPUS, 2);
        var lazy = new LazyCandidateGenerator("x", () -> MarkovCandidateGenerator.train(CORPUS, 2));
        var r1 = new Random(42);
        var r2 = new Random(42);
        for (int i = 0; i < 500; i++) {
            int len = 3 + i % 8;
            assertEquals(eager.next(len, r1), lazy.next(len, r2));
        }
    }

    @Test
    void warmCacheNeverBuildsTheGenerator(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var strategy = new HammingMatching(4, 6);
        var first = new LazyCandidateGenerator("x", () -> MarkovCandidateGenerator.train(CORPUS, 2));
        var trained = CategoryDetector.trainCached("greetings", Language.MALAGASY, Source.MERGED, strategy, 300, 42L,
                first, "sig", cache);
        assertTrue(first.isBuilt(), "cache miss must train, hence build");

        var second = new LazyCandidateGenerator("x", () -> MarkovCandidateGenerator.train(CORPUS, 2));
        var hit = CategoryDetector.trainCached("greetings", Language.MALAGASY, Source.MERGED, strategy, 300, 42L,
                second, "sig", cache);
        assertFalse(second.isBuilt(), "cache hit must not build the generator");
        assertEquals(trained.detectorCount(), hit.detectorCount(), "detectors come from the cache");
    }
}
