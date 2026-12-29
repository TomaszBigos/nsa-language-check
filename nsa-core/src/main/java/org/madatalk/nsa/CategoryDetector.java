package org.madatalk.nsa;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * NSA trained on the words of one category: "does this word fit the letter patterns of this category?". A self set of
 * one category (50–200 words) avoids the saturation of a self set made of the whole language.
 */
public final class CategoryDetector {

    public record Result(
        String word,
        String category,
        boolean isSelf,
        int selfSetSize,
        int matchedDetectors,
        long trainMs
    ) {
        /** True when the word does NOT fit the category pattern (anomaly). */
        public boolean isAnomaly() { return !isSelf; }
    }

    private final String category;
    private final NegativeSelectionAlgorithm nsa;
    private final int selfSetSize;
    private final long trainMs;

    /** For {@link PoolIndex}. */
    NegativeSelectionAlgorithm nsa() {
        return nsa;
    }

    private CategoryDetector(String category, NegativeSelectionAlgorithm nsa,
                              int selfSetSize, long trainMs) {
        this.category    = category;
        this.nsa         = nsa;
        this.selfSetSize = selfSetSize;
        this.trainMs     = trainMs;
    }

    /**
     * Trains a CategoryDetector for the given category.
     *
     * @throws IllegalArgumentException if the category has no words in the dataset
     */
    public static CategoryDetector train(String category, Language language, Source source,
                                         MatchingStrategy strategy, int detectors, long seed) {
        return train(category, language, source, strategy, detectors, seed, null);
    }

    /**
     * Trains a CategoryDetector with a custom detector-candidate source
     * (e.g. {@link MarkovCandidateGenerator}); {@code null} falls back to the
     * classic uniform-random generator over the language's charset.
     */
    public static CategoryDetector train(String category, Language language, Source source,
                                         MatchingStrategy strategy, int detectors, long seed,
                                         DetectorCandidateGenerator generator) {
        List<String> selfSet = LanguageDataset.getWordsByCategory(language, source, category);
        if (selfSet.isEmpty())
            throw new IllegalArgumentException(
                    "Category not found or empty: '" + category + "'");

        var nsa = generator == null
                ? new NegativeSelectionAlgorithm(selfSet, strategy, seed, Charsets.forLanguage(language))
                : new NegativeSelectionAlgorithm(selfSet, strategy, seed, generator);
        long t0 = System.currentTimeMillis();
        nsa.train(detectors);
        long trainMs = System.currentTimeMillis() - t0;

        return new CategoryDetector(category, nsa, selfSet.size(), trainMs);
    }

    /**
     * Same as {@link #train(String, Language, Source, MatchingStrategy, int, long)},
     * but checks {@code cache} first and skips training entirely on a hit.
     * Uses the classic uniform-random generator ("uniform" cache signature).
     */
    public static CategoryDetector trainCached(String category, Language language, Source source,
                                                MatchingStrategy strategy, int detectorCount, long seed,
                                                DetectorCache cache) {
        return trainCached(category, language, source, strategy, detectorCount, seed,
                null, "uniform", cache);
    }

    /**
     * The self-set hash (part of the cache key) once per self-set list; the dataset returns the same list instance
     * for a category, so identity is the key.
     */
    private static final java.util.Map<List<String>, String> SELF_SET_HASH =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    private static String selfSetHash(List<String> selfSet) {
        return SELF_SET_HASH.computeIfAbsent(selfSet, DetectorCache::hash);
    }

    /**
     * {@link #train(String, Language, Source, MatchingStrategy, int, long, DetectorCandidateGenerator)} that reads
     * the detectors from {@code cache} when present. {@code generatorSignature} must change whenever the generator's
     * own training data changes (e.g. a hash of the Markov corpus): it is part of the cache key with the self-set
     * hash, matcher, detector count and seed, so a changed input is a different cache entry.
     */
    public static CategoryDetector trainCached(String category, Language language, Source source,
                                                MatchingStrategy strategy, int detectorCount, long seed,
                                                DetectorCandidateGenerator generator, String generatorSignature,
                                                DetectorCache cache) {
        List<String> selfSet = LanguageDataset.getWordsByCategory(language, source, category);
        if (selfSet.isEmpty())
            throw new IllegalArgumentException(
                    "Category not found or empty: '" + category + "'");

        var key = new DetectorCache.Key(language.key(), source.key(), category, strategy.name(),
                detectorCount, seed, generatorSignature, selfSetHash(selfSet));

        var nsa = generator == null
                ? new NegativeSelectionAlgorithm(selfSet, strategy, seed, Charsets.forLanguage(language))
                : new NegativeSelectionAlgorithm(selfSet, strategy, seed, generator);

        var cached = cache.load(key);
        if (cached.isPresent()) {
            nsa.loadDetectors(cached.get());
            return new CategoryDetector(category, nsa, selfSet.size(), 0L);
        }

        long t0 = System.currentTimeMillis();
        nsa.train(detectorCount);
        long trainMs = System.currentTimeMillis() - t0;
        cache.save(key, nsa.getDetectors());

        return new CategoryDetector(category, nsa, selfSet.size(), trainMs);
    }

    /**
     * Trains a CategoryDetector on the union of words from multiple categories.
     * Duplicate words (case-insensitive) are deduplicated while preserving order.
     */
    public static CategoryDetector trainMulti(List<String> categories, Language language, Source source,
                                              MatchingStrategy strategy, int detectors, long seed) {
        if (categories == null || categories.isEmpty())
            throw new IllegalArgumentException("Category list must not be empty");

        var seen      = new LinkedHashSet<String>();
        var selfWords = new ArrayList<String>();
        for (String cat : categories) {
            for (String word : LanguageDataset.getWordsByCategory(language, source, cat)) {
                if (seen.add(word.toLowerCase(Locale.ROOT))) {
                    selfWords.add(word);
                }
            }
        }

        if (selfWords.isEmpty())
            throw new IllegalArgumentException(
                    "No words found in any of the requested categories: " + categories);

        String joinedName = categories.stream().collect(Collectors.joining("+"));

        var nsa = new NegativeSelectionAlgorithm(selfWords, strategy, seed, Charsets.forLanguage(language));
        long t0 = System.currentTimeMillis();
        nsa.train(detectors);
        long trainMs = System.currentTimeMillis() - t0;

        return new CategoryDetector(joinedName, nsa, selfWords.size(), trainMs);
    }

    public Result detect(String word) {
        var raw = nsa.count(word);
        return new Result(word, category, !raw.isAnomaly(),
                selfSetSize, raw.matchedDetectors(), trainMs);
    }

    /** {@code detect(word).isSelf()}, stopping at the first matching detector. */
    public boolean fits(String word) {
        return nsa.isSelf(word);
    }

    /** {@link #fits(String)} for a word asked of many categories — see {@link NsaQuery}. */
    public boolean fits(NsaQuery query) {
        return nsa.isSelf(query);
    }

    public String  category()    { return category; }
    public int     selfSetSize() { return selfSetSize; }
    public long    trainMs()     { return trainMs; }
    public int     detectorCount() { return nsa.detectorCount(); }
    public int     trainAttempts() { return nsa.lastTrainAttempts(); }
    public double  trainRejectionRate() { return nsa.lastTrainRejectionRate(); }
}
