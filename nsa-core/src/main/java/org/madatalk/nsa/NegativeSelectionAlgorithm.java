package org.madatalk.nsa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Negative selection over one self set (the words of one category). Training draws candidate strings and keeps those
 * that match no self word: they are the detectors. A word is <b>self</b> (fits the category) when no detector
 * matches it, an <b>anomaly</b> otherwise. A word with characters beyond Latin Extended-B is always an anomaly, and a
 * self word is always self (no detector can match it).
 *
 * <p>{@link #detect} and {@link #count} compare the word with every detector: that is the definition. {@link #isSelf}
 * answers the same question faster: a short linear probe (a foreign word usually matches one of the first
 * detectors), then the inverted {@link DetectorIndex}, which proves "no detector matches" without visiting each one.
 */
public class NegativeSelectionAlgorithm {

    /** Detectors tried linearly before the index. */
    static final int INDEX_PROBE = 64;
    private static final int ATTEMPTS_PER_DETECTOR = 300;

    private final String[] selfSet;
    private final MatchingStrategy strategy;
    private final Random random;
    private final DetectorCandidateGenerator candidateGenerator;
    private PackedDetectors detectors = PackedDetectors.of(List.of());
    private int lastTrainAttempts;

    /** The index of the current detector set, built on first use; stale (and rebuilt) after training or loading. */
    private volatile IndexHolder indexHolder;

    private record IndexHolder(PackedDetectors packed, DetectorIndex index) {}

    public NegativeSelectionAlgorithm(List<String> selfSet, MatchingStrategy strategy, long seed) {
        this(selfSet, strategy, seed, Charsets.LATIN_LOWER);
    }

    public NegativeSelectionAlgorithm(List<String> selfSet, MatchingStrategy strategy, long seed, char[] charset) {
        this(selfSet, strategy, seed, new UniformRandomCandidateGenerator(charset));
    }

    public NegativeSelectionAlgorithm(List<String> selfSet, MatchingStrategy strategy, long seed,
                                      DetectorCandidateGenerator candidateGenerator) {
        this.selfSet = selfSet.toArray(new String[0]);
        this.strategy = strategy;
        this.random = new Random(seed);
        this.candidateGenerator = candidateGenerator;
    }

    /** Trains up to {@code targetCount} detectors (gives up after {@code 300 × targetCount} candidates). */
    public void train(int targetCount) {
        train(targetCount, true);
    }

    /** {@link #train}; {@code selfIndex = false} checks candidates against the self set linearly (tests). */
    void train(int targetCount, boolean selfIndex) {
        var self = SelfMatcher.of(selfSet, strategy, selfIndex);
        int minLen = Arrays.stream(selfSet).mapToInt(String::length).min().orElse(3);
        int maxLen = Arrays.stream(selfSet).mapToInt(String::length).max().orElse(12);
        int maxAttempts = targetCount * ATTEMPTS_PER_DETECTOR;
        var trained = new ArrayList<String>();
        int attempts = 0;
        while (trained.size() < targetCount && attempts < maxAttempts) {
            attempts++;
            int len = minLen + random.nextInt(maxLen - minLen + 1);
            String candidate = candidateGenerator.next(len, random);
            if (!self.matches(candidate)) trained.add(candidate);
        }
        lastTrainAttempts = attempts;
        detectors = pack(trained);
    }

    /** Replaces the detectors with a previously trained set (from the cache); the self set is not consulted. */
    public void loadDetectors(List<String> cachedDetectors) {
        detectors = pack(cachedDetectors);
        lastTrainAttempts = 0;
    }

    /**
     * Packs the detectors. A Hamming detector is cut to the matcher's normalized length: positions beyond it are
     * never compared, so the cut detector matches exactly the same words.
     */
    private PackedDetectors pack(List<String> raw) {
        if (strategy instanceof HammingMatching h) {
            int n = h.normalizedLength();
            var cut = new ArrayList<String>(raw.size());
            for (String d : raw) cut.add(d.length() > n ? d.substring(0, n) : d);
            raw = cut;
        }
        return PackedDetectors.of(raw);
    }

    /** The definition: every detector compared with the word, the matching ones listed. */
    public DetectionResult detect(String input) {
        String word = LowerCase.root(input);
        if (hasNonLatinScript(word)) return new DetectionResult(word, true, List.of(), true);
        var matched = new ArrayList<String>();
        countMatches(word, matched);
        return new DetectionResult(word, !matched.isEmpty(), matched, false);
    }

    /** {@link #detect} without the list of matched detectors. */
    public DetectionCount count(String input) {
        String word = LowerCase.root(input);
        if (hasNonLatinScript(word)) return new DetectionCount(true, 0);
        int n = countMatches(word, null);
        return new DetectionCount(n > 0, n);
    }

    /** {@code !detect(input).isAnomaly()}, answered by the index. */
    public boolean isSelf(String input) {
        return isSelf(NsaQuery.of(input));
    }

    /** {@link #isSelf(String)} for a word asked of many detector sets (lowercased and encoded once per query). */
    public boolean isSelf(NsaQuery q) {
        if (q.nonLatin) return false;
        return !anyMatch(q);
    }

    /** Whether some detector matches the (lowercase, Latin) word: probe, index, linear fallback. */
    private boolean anyMatch(NsaQuery q) {
        PackedDetectors packed = detectors;
        int count = packed.size();
        DetectorIndex idx = count > INDEX_PROBE ? index(packed) : null;
        if (strategy instanceof HammingMatching h) {
            if (idx != null && q.tableChars) {
                Boolean any = idx.anyPairChars(q.word);   // the pair bitmap, read straight from the characters
                if (any != null) return any;
            }
            int[] codes = q.codes;
            packed.encodeInto(q.word, codes);
            int pad = packed.padCode();
            if (idx != null) {
                if (!idx.pairsActive()) {
                    for (int i = 0; i < INDEX_PROBE; i++) if (h.matches(packed, i, codes, pad)) return true;
                }
                Boolean any = idx.anyMatch(codes, pad, q.scratch());
                if (any != null) return any;
            }
            for (int i = 0; i < count; i++) if (h.matches(packed, i, codes, pad)) return true;
            return false;
        }
        if (strategy instanceof RContiguousMatching rc) {
            int[] codes = q.codes;
            packed.encodeInto(q.word, codes);
            if (idx != null) {
                for (int i = 0; i < INDEX_PROBE; i++) if (sharesWindow(packed, i, codes, rc.r())) return true;
                Boolean any = idx.anyMatch(codes, packed.padCode(), q.scratch());
                if (any != null) return any;
            }
            for (int i = 0; i < count; i++) if (sharesWindow(packed, i, codes, rc.r())) return true;
            return false;
        }
        return countMatches(q.word, null) > 0;
    }

    private DetectorIndex index(PackedDetectors packed) {
        var h = indexHolder;
        if (h == null || h.packed() != packed) {
            h = new IndexHolder(packed, DetectorIndex.build(packed, strategy));
            indexHolder = h;
        }
        return h.index();
    }

    /** Number of detectors matching the (lowercase, Latin) word; the matching ones go to {@code sink} if given. */
    private int countMatches(String word, List<String> sink) {
        PackedDetectors packed = detectors;
        int n = 0, count = packed.size();
        int[] codes = packed.encode(word);
        for (int i = 0; i < count; i++) {
            boolean match;
            if (strategy instanceof HammingMatching h) match = h.matches(packed, i, codes, packed.padCode());
            else if (strategy instanceof RContiguousMatching rc) match = sharesWindow(packed, i, codes, rc.r());
            else match = strategy.matches(packed.get(i), word);
            if (match) {
                n++;
                if (sink != null) sink.add(packed.get(i));
            }
        }
        return n;
    }

    /** Whether detector {@code i} and the word share a window of {@code r} codes (r-contiguous matching). */
    private static boolean sharesWindow(PackedDetectors packed, int i, int[] wordCodes, int r) {
        int off = packed.offset(i), dlen = packed.length(i), wlen = wordCodes.length;
        if (dlen < r || wlen < r) return false;
        for (int a = 0; a <= dlen - r; a++) {
            for (int b = 0; b <= wlen - r; b++) {
                int k = 0;
                while (k < r && packed.code(off + a + k) == wordCodes[b + k]) k++;
                if (k == r) return true;
            }
        }
        return false;
    }

    public int detectorCount() {
        return detectors.size();
    }

    /** Candidates drawn by the last training. */
    public int lastTrainAttempts() {
        return lastTrainAttempts;
    }

    /** Share of the last training's candidates rejected for matching the self set. */
    public double lastTrainRejectionRate() {
        return lastTrainAttempts == 0 ? 0.0 : 1.0 - (double) detectors.size() / lastTrainAttempts;
    }

    public String candidateGeneratorName() {
        return candidateGenerator.name();
    }

    /** The detectors (unmodifiable). */
    public List<String> getDetectors() {
        return Collections.unmodifiableList(detectors);
    }

    PackedDetectors detectors() {
        return detectors;
    }

    MatchingStrategy strategy() {
        return strategy;
    }

    /** Whether the word has a character beyond Latin Extended-B (U+024F). */
    static boolean hasNonLatinScript(String word) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (cp > 0x024F) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    /**
     * "Does a candidate match some self word?" during training. With an index the self set is packed and indexed like
     * a detector set (matching is symmetric, so "some self word matches the candidate" is "some detector matches the
     * word" with the roles swapped); r-contiguous without an index uses a set of the self set's windows.
     */
    private interface SelfMatcher {
        boolean matches(String candidate);

        static SelfMatcher of(String[] self, MatchingStrategy strategy, boolean useIndex) {
            if (useIndex && (strategy instanceof HammingMatching || strategy instanceof RContiguousMatching)) {
                var packed = PackedDetectors.of(Arrays.asList(self));
                var index = DetectorIndex.build(packed, strategy);
                if (index != null) {
                    var scratch = new DetectorIndex.Scratch();
                    var linear = linear(self, strategy);
                    return c -> {
                        Boolean any = index.anyMatch(packed.encode(c), packed.padCode(), scratch);
                        return any != null ? any : linear.matches(c);
                    };
                }
            }
            return linear(self, strategy);
        }

        private static SelfMatcher linear(String[] self, MatchingStrategy strategy) {
            if (strategy instanceof RContiguousMatching rc) {
                int r = rc.r();
                Set<String> windows = new HashSet<>();
                for (String s : self) {
                    for (int i = 0; i <= s.length() - r; i++) windows.add(s.substring(i, i + r));
                }
                return c -> {
                    for (int i = 0; i <= c.length() - r; i++) if (windows.contains(c.substring(i, i + r))) return true;
                    return false;
                };
            }
            return c -> {
                for (String s : self) if (strategy.matches(c, s)) return true;
                return false;
            };
        }
    }

    public record DetectionResult(String word, boolean isAnomaly, List<String> matchedDetectors,
                                  boolean nonLatinScript) {}

    /** {@link DetectionResult} without the detector list. */
    public record DetectionCount(boolean isAnomaly, int matchedDetectors) {}
}
