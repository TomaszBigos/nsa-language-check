package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MarkovCandidateGeneratorTest {

    private static final List<String> CORPUS = List.of(
            "instruction", "instructions", "information", "international",
            "important", "interesting", "introduction", "institution",
            "station", "nation", "relation", "situation", "question",
            "attention", "action", "function", "position", "condition");

    // ── Construction ──────────────────────────────────────────────────────────

    @Test
    void trainRejectsInvalidOrder() {
        assertThrows(IllegalArgumentException.class, () -> MarkovCandidateGenerator.train(CORPUS, 0));
        assertThrows(IllegalArgumentException.class, () -> MarkovCandidateGenerator.train(CORPUS, 4));
    }

    @Test
    void trainRejectsEmptyCorpus() {
        assertThrows(IllegalArgumentException.class, () -> MarkovCandidateGenerator.train(List.of(), 2));
    }

    @Test
    void trainSkipsNonLetterEntriesButKeepsCount() {
        var gen = MarkovCandidateGenerator.train(
                List.of("hello", "two words", "with-hyphen", "digit7", "", "world"), 2);
        assertEquals(2, gen.corpusWords(), "only 'hello' and 'world' are usable");
    }

    @Test
    void trainRejectsCorpusWithNoUsableWords() {
        assertThrows(IllegalArgumentException.class,
                () -> MarkovCandidateGenerator.train(List.of("two words", "a-b", "42"), 2));
    }

    @Test
    void corpusIsLowercased() {
        var gen = MarkovCandidateGenerator.train(List.of("ABC", "ABD"), 1);
        var random = new Random(1L);
        for (int i = 0; i < 50; i++) {
            String s = gen.next(3, random);
            assertEquals(s, s.toLowerCase(), "candidates must be lowercase: " + s);
        }
    }

    // ── Sampling ──────────────────────────────────────────────────────────────

    @Test
    void nextProducesExactRequestedLength() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        var random = new Random(42L);
        for (int len = 1; len <= 15; len++) {
            assertEquals(len, gen.next(len, random).length());
        }
    }

    @Test
    void nextUsesOnlyCorpusAlphabet() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        Set<Character> alphabet = new HashSet<>();
        CORPUS.forEach(w -> w.chars().forEach(c -> alphabet.add((char) c)));
        var random = new Random(42L);
        for (int i = 0; i < 200; i++) {
            for (char c : gen.next(10, random).toCharArray()) {
                assertTrue(alphabet.contains(c), "char '" + c + "' not in corpus alphabet");
            }
        }
    }

    @Test
    void startPaddingNeverLeaksIntoOutput() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        var random = new Random(7L);
        for (int i = 0; i < 200; i++) {
            assertFalse(gen.next(8, random).contains("^"));
        }
    }

    @Test
    void samplingIsDeterministicForSameSeed() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        var a = new Random(99L);
        var b = new Random(99L);
        for (int i = 0; i < 100; i++) {
            assertEquals(gen.next(9, a), gen.next(9, b));
        }
    }

    @Test
    void twoIndependentlyTrainedGeneratorsSampleIdentically() {
        var g1 = MarkovCandidateGenerator.train(CORPUS, 2);
        var g2 = MarkovCandidateGenerator.train(CORPUS, 2);
        var a = new Random(5L);
        var b = new Random(5L);
        for (int i = 0; i < 100; i++) {
            assertEquals(g1.next(9, a), g2.next(9, b));
        }
    }

    @Test
    void backoffHandlesLengthBeyondAnyCorpusWord() {
        // longest corpus word is 13 chars; a 40-char candidate forces contexts
        // that only exist mid-word or not at all -> backoff must not throw
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        var random = new Random(3L);
        assertEquals(40, gen.next(40, random).length());
    }

    @Test
    void bigramAndTrigramOrdersBothWork() {
        var random = new Random(11L);
        assertEquals(8, MarkovCandidateGenerator.train(CORPUS, 1).next(8, random).length());
        assertEquals(8, MarkovCandidateGenerator.train(CORPUS, 3).next(8, random).length());
    }

    @Test
    void candidatesFollowCorpusTrigramStructure() {
        // order-2: every generated trigram must have been observable in the
        // corpus as (2-char context -> next char), unless backoff was taken.
        // With this corpus the full-order table is dense enough that a short
        // prefix check is meaningful: first char must be a corpus word-initial.
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        Set<Character> initials = new HashSet<>();
        CORPUS.forEach(w -> initials.add(w.charAt(0)));
        var random = new Random(13L);
        for (int i = 0; i < 200; i++) {
            char first = gen.next(6, random).charAt(0);
            assertTrue(initials.contains(first),
                    "first char '" + first + "' is not word-initial in the corpus");
        }
    }

    @Test
    void nameReportsOrderAndCorpusSize() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        assertEquals("markov(order=2, corpus=" + CORPUS.size() + " words)", gen.name());
        assertTrue(gen.contextCount() > 0);
    }

    // ── Integration with NegativeSelectionAlgorithm ───────────────────────────

    private static final List<String> SELF = List.of("aabba", "ccddc", "mmnnm", "ppqqp", "xxyyx");

    @Test
    void selfInvariantHoldsWithMarkovGenerator() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        for (MatchingStrategy strategy : List.of(
                new RContiguousMatching(3), new HammingMatching(2, 6), new EditDistanceMatching(2))) {
            var nsa = new NegativeSelectionAlgorithm(SELF, strategy, 42L, gen);
            nsa.train(300, true);
            for (String word : SELF) {
                assertFalse(nsa.detect(word).isAnomaly(),
                        "Self word '" + word + "' must not be anomaly under " + strategy.name());
            }
        }
    }

    @Test
    void nsaWithMarkovGeneratorIsDeterministic() {
        var gen = MarkovCandidateGenerator.train(CORPUS, 2);
        var a = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 7L, gen);
        var b = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 7L, gen);
        a.train(200, true);
        b.train(200, true);
        assertEquals(a.getDetectors(), b.getDetectors());
    }

    @Test
    void uniformGeneratorReproducesLegacyCharsetConstructor() {
        // The charset-based constructor must produce bit-identical detectors to
        // an explicit UniformRandomCandidateGenerator — and to the pre-refactor
        // inlined implementation (one nextInt per character).
        var legacy = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L, Charsets.LATIN_LOWER);
        var explicit = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L,
                new UniformRandomCandidateGenerator(Charsets.LATIN_LOWER));
        legacy.train(200, true);
        explicit.train(200, true);
        assertEquals(legacy.getDetectors(), explicit.getDetectors());
    }

    @Test
    void trainStatsExposeAttemptsAndRejectionRate() {
        var nsa = new NegativeSelectionAlgorithm(SELF, new RContiguousMatching(3), 42L, Charsets.LATIN_LOWER);
        assertEquals(0, nsa.lastTrainAttempts());
        nsa.train(200, true);
        assertTrue(nsa.lastTrainAttempts() >= nsa.detectorCount());
        double rate = nsa.lastTrainRejectionRate();
        assertTrue(rate >= 0.0 && rate < 1.0);
    }

    @Test
    void markovCandidatesAreRejectedMoreOftenThanUniform() {
        // The whole point of the generator: candidates drawn from the corpus
        // language land near real words. With the self-set drawn from the SAME
        // corpus, the r-gram self check must reject markov candidates far more
        // often than uniform noise (which is ~never rejected).
        List<String> self = CORPUS.subList(0, 10);
        var markov = new NegativeSelectionAlgorithm(self, new RContiguousMatching(3), 42L,
                MarkovCandidateGenerator.train(CORPUS, 2));
        var uniform = new NegativeSelectionAlgorithm(self, new RContiguousMatching(3), 42L,
                Charsets.LATIN_LOWER);
        markov.train(300, true);
        uniform.train(300, true);
        assertTrue(markov.lastTrainRejectionRate() > uniform.lastTrainRejectionRate() + 0.2,
                "markov rejection " + markov.lastTrainRejectionRate()
                        + " should clearly exceed uniform " + uniform.lastTrainRejectionRate());
    }

    // ── packed-context tables + binary-search sampling ───────

    /**
     * The generator verbatim in behaviour: contexts as Strings ({@code substring} of the generated
     * prefix) in one {@code HashMap} per length, linear scan of the cumulative counts. The detector set IS the
     * candidate sequence, so the production generator must return the same candidates for the same Random.
     */
    private static final class StringKeyedReference {
        private final int order;
        private final List<java.util.Map<String, Object[]>> tables = new java.util.ArrayList<>();

        StringKeyedReference(java.util.Collection<String> corpus, int order) {
            this.order = order;
            List<java.util.Map<String, java.util.TreeMap<Character, Integer>>> counts = new java.util.ArrayList<>();
            for (int k = 0; k <= order; k++) counts.add(new java.util.HashMap<>());
            for (String raw : corpus) {
                if (raw == null || raw.isEmpty()) continue;
                String word = raw.toLowerCase();
                if (!word.chars().allMatch(Character::isLetter)) continue;
                String padded = "^".repeat(order) + word;
                for (int i = 0; i < word.length(); i++) {
                    char next = padded.charAt(order + i);
                    for (int k = 0; k <= order; k++) {
                        counts.get(k).computeIfAbsent(padded.substring(order + i - k, order + i),
                                c -> new java.util.TreeMap<>()).merge(next, 1, Integer::sum);
                    }
                }
            }
            for (var byContext : counts) {
                java.util.Map<String, Object[]> table = new java.util.HashMap<>();
                for (var e : byContext.entrySet()) {
                    char[] chars = new char[e.getValue().size()];
                    int[] cumulative = new int[chars.length];
                    int i = 0, sum = 0;
                    for (var ce : e.getValue().entrySet()) {
                        chars[i] = ce.getKey();
                        sum += ce.getValue();
                        cumulative[i++] = sum;
                    }
                    table.put(e.getKey(), new Object[]{chars, cumulative});
                }
                tables.add(table);
            }
        }

        String next(int length, Random random) {
            StringBuilder sb = new StringBuilder("^".repeat(order));
            for (int n = 0; n < length; n++) {
                for (int k = order; k >= 0; k--) {
                    Object[] d = tables.get(k).get(sb.substring(sb.length() - k));
                    if (d == null) continue;
                    char[] chars = (char[]) d[0];
                    int[] cumulative = (int[]) d[1];
                    int r = random.nextInt(cumulative[cumulative.length - 1]);
                    int i = 0;
                    while (r >= cumulative[i]) i++;
                    sb.append(chars[i]);
                    break;
                }
            }
            return sb.substring(order);
        }
    }

    @Test
    void sameCandidatesAsTheStringKeyedReference() {
        // CORPUS: small distributions (linear path); the wide corpus: ~90 letters, so the unigram and many
        // contexts exceed the linear limit (binary-search path) and short contexts back off often.
        var rnd = new Random(5);
        String letters = "abcdefghijklmnopqrstuvwxyząćęłńóśźżéèêëàâîïôûùçäöüßñõãíúýčďěňřšťžůåæøłıșțğ";
        var wide = new java.util.ArrayList<String>();
        for (int i = 0; i < 3000; i++) {
            var sb = new StringBuilder();
            int len = 1 + rnd.nextInt(12);
            for (int k = 0; k < len; k++) sb.append(letters.charAt(rnd.nextInt(letters.length())));
            wide.add(sb.toString());
        }
        for (List<String> corpus : List.of(CORPUS, wide)) {
            for (int order = 1; order <= 3; order++) {
                var gen = MarkovCandidateGenerator.train(corpus, order);
                var ref = new StringKeyedReference(corpus, order);
                for (long seed = 1; seed <= 3; seed++) {
                    var a = new Random(seed);
                    var b = new Random(seed);
                    for (int n = 0; n < 3000; n++) {
                        int len = 1 + n % 15;
                        assertEquals(ref.next(len, b), gen.next(len, a), "order " + order + ", seed " + seed + ", #" + n);
                    }
                    assertEquals(b.nextLong(), a.nextLong(), "same number of draws");
                }
            }
        }
    }
}
