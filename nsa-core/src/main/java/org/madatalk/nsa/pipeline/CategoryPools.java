package org.madatalk.nsa.pipeline;

import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.madatalk.nsa.CategoryDetector;
import org.madatalk.nsa.DetectorCache;
import org.madatalk.nsa.DetectorCandidateGenerator;
import org.madatalk.nsa.MatchingStrategy;
import org.madatalk.nsa.NsaQuery;
import org.madatalk.nsa.PoolIndex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The per-category NSA detectors of one pipeline, per matcher, and the queries "which categories does this word fit"
 * over them. Filled once at warmup, read-only after.
 */
public final class CategoryPools {

    private static final Logger log = LoggerFactory.getLogger(CategoryPools.class);

    /** Training inputs shared by every matcher of a pipeline; {@code cache} null = always train. */
    public record Training(Language language, Source source, int detectorCount, long seed, int seeds,
                           DetectorCandidateGenerator generator, String generatorSignature, DetectorCache cache) {}

    private final Map<MatcherKind, Map<String, List<CategoryDetector>>> byMatcher = new EnumMap<>(MatcherKind.class);
    // The same pool grouped once into arrays — the document path walks them per word.
    private final Map<MatcherKind, String[]> names = new EnumMap<>(MatcherKind.class);
    private final Map<MatcherKind, CategoryDetector[][]> detectors = new EnumMap<>(MatcherKind.class);
    // One index over all sets of a matcher, built on its first query; set number of
    // (category c, seed j) = base[c] + j, categories in the order of `names`.
    private final Map<MatcherKind, int[]> bases = new EnumMap<>(MatcherKind.class);
    private final Map<MatcherKind, Optional<PoolIndex>> poolIndex = new ConcurrentHashMap<>();
    // Seeds per category when every category has the same power-of-two number of sets (mg 2, pl 1), else 0.
    private final Map<MatcherKind, Integer> seedsPerCategory = new EnumMap<>(MatcherKind.class);


    /** Trains (or loads from the detector cache) {@code seeds} detectors per category for one matcher. */
    public void warmup(MatcherKind kind, MatchingStrategy strategy, List<String> categories, Training t) {
        long t0 = System.currentTimeMillis();
        var trained = new ConcurrentHashMap<String, List<CategoryDetector>>();
        var cacheHits = new AtomicInteger();
        categories.parallelStream().forEach(category -> {
            try {
                var list = new ArrayList<CategoryDetector>(t.seeds());
                for (int s = 0; s < t.seeds(); s++) {
                    var detector = t.cache() != null
                            ? CategoryDetector.trainCached(category, t.language(), t.source(), strategy,
                                    t.detectorCount(), t.seed() + s, t.generator(), t.generatorSignature(), t.cache())
                            : CategoryDetector.train(category, t.language(), t.source(), strategy,
                                    t.detectorCount(), t.seed() + s, t.generator());
                    if (detector.trainMs() == 0L) cacheHits.incrementAndGet();
                    list.add(detector);
                }
                trained.put(category, List.copyOf(list));
            } catch (IllegalArgumentException e) {
                log.warn("Skipping empty category {} for {}: {}", category, kind, e.getMessage());
            }
        });
        // In category order (the category file, alphabetical), not in training-completion order: {@code classify()}
        // reports the fitting categories in this order.
        var map = new java.util.LinkedHashMap<String, List<CategoryDetector>>();
        for (String category : categories) {
            var detectors = trained.get(category);
            if (detectors != null) map.put(category, detectors);
        }
        byMatcher.put(kind, java.util.Collections.unmodifiableMap(map));
        var n = new String[map.size()];
        var d = new CategoryDetector[map.size()][];
        var base = new int[map.size()];
        int at = 0, sets = 0;
        for (var e : map.entrySet()) {
            n[at] = e.getKey();
            base[at] = sets;
            d[at] = e.getValue().toArray(new CategoryDetector[0]);
            sets += d[at++].length;
        }
        names.put(kind, n);
        detectors.put(kind, d);
        bases.put(kind, base);
        int k = d.length == 0 ? 0 : d[0].length;
        for (CategoryDetector[] seeds : d) if (seeds.length != k) k = 0;
        seedsPerCategory.put(kind, k > 0 && k <= 64 && Integer.bitCount(k) == 1 ? k : 0);
        poolIndex.remove(kind);
        log.info("  {} ({}): {} categories x {} seed(s) trained in {} ms ({} cache hit(s)/{})",
                kind, strategy.name(), map.size(), t.seeds(), System.currentTimeMillis() - t0,
                cacheHits.get(), map.size() * t.seeds());
    }

    /** Category -> its detectors for {@code kind}, or null before warmup. */
    public Map<String, List<CategoryDetector>> pool(MatcherKind kind) {
        return byMatcher.get(kind);
    }

    /** Number of trained categories for {@code kind} (0 before warmup). */
    public int categories(MatcherKind kind) {
        var pool = byMatcher.get(kind);
        return pool == null ? 0 : pool.size();
    }

    /**
     * The pool index of {@code kind} ({@link PoolIndex}), built on the first call; null when switched off
     * ({@code -Dnsa.pool-index.disabled=true}) or not applicable — the callers then ask every set as before.
     */
    private PoolIndex poolIndex(MatcherKind kind) {
        return poolIndex.computeIfAbsent(kind, k -> {
            long t0 = System.currentTimeMillis();
            var all = new ArrayList<CategoryDetector>();
            for (CategoryDetector[] seeds : detectors.get(k)) all.addAll(List.of(seeds));
            var index = PoolIndex.build(all);
            if (index != null) {
                log.info("Pool index {}: {} sets, {} keys, built in {} ms", k, index.sets(), index.keyCount(),
                        System.currentTimeMillis() - t0);
            }
            return Optional.ofNullable(index);
        }).orElse(null);
    }

    /**
     * {@link #fitsFor} on this pool's {@code kind}: every category whose detectors all accept {@code input}, in
     * the pool's order. With the pool index sequential (the index answers all sets at once), else as before.
     */
    public List<String> fitsAll(String input, MatcherKind kind) {
        var index = poolIndex(kind);
        if (index == null) return fitsFor(input, byMatcher.get(kind));
        String[] n = names.get(kind);
        CategoryDetector[][] d = detectors.get(kind);
        int[] base = bases.get(kind);
        var query = NsaQuery.of(input);
        long[] answer = index.answer(query);
        var out = new ArrayList<String>();
        for (int c = 0; c < n.length; c++) {
            if (allFit(d[c], base[c], answer, query)) out.add(n[c]);
        }
        return out;
    }

    /** Every category of {@code pool} whose detectors ALL accept {@code input} (parallel over categories). */
    public static List<String> fitsFor(String input, Map<String, List<CategoryDetector>> pool) {
        // An ORDERED stream over a copy of the
        // entries. A parallel stream straight over ConcurrentHashMap.entrySet() is unordered — its spliterator hands
        // the UPPER half of the table to the split-off task — so topFits came back in split-tree order, which depends
        // on the common pool's parallelism, i.e. on the machine's core count. Now: the map's iteration order.
        return List.copyOf(pool.entrySet()).parallelStream()
                .filter(e -> allFit(e.getValue(), input))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Document path: stops after {@code minFits} fitting categories (the document verdict only asks "at least min-
     * fits?"). Returns the first fitting categories in category order.
     */
    public List<String> fitsFirst(String input, MatcherKind kind, int minFits) {
        String[] n = names.get(kind);
        CategoryDetector[][] d = detectors.get(kind);
        var query = NsaQuery.of(input);
        var index = poolIndex(kind);
        long[] answer = index != null ? index.answer(query) : null;
        int[] base = bases.get(kind);
        int k = answer != null ? seedsPerCategory.get(kind) : 0;
        if (k > 0) return fitsFirstSkipping(n, d, base, answer, query, k, minFits);
        List<String> out = null;
        for (int c = 0; c < n.length; c++) {
            if (answer != null ? allFit(d[c], base[c], answer, query) : allFit(d[c], query)) {
                if (out == null) out = new ArrayList<>(minFits);
                out.add(n[c]);
                if (out.size() >= minFits) break;
            }
        }
        return out == null ? List.of() : out;
    }

    /**
     * {@link #fitsFirst} over the pool index's answer, jumping from candidate to candidate. Bit s of {@code ~decided
     * | self} is clear only for a set the index decided to have a matching detector, so its category cannot fit. With
     * {@code k} sets per category (set number = c·k + j, k a power of two) a category is a candidate only when its k
     * bits are all set; each candidate, in category order, still goes through {@link #allFit}.
     */
    private static List<String> fitsFirstSkipping(String[] n, CategoryDetector[][] d, int[] base, long[] answer,
                                                  NsaQuery query, int k, int minFits) {
        int w = answer.length >>> 1;
        long starts = 0;
        for (int b = 0; b < 64; b += k) starts |= 1L << b;
        List<String> out = null;
        for (int i = 0; i < w; i++) {
            long g = ~answer[i] | answer[w + i];
            for (int step = 1; step < k; step <<= 1) g &= g >>> step;
            g &= starts;
            while (g != 0) {
                int c = ((i << 6) + Long.numberOfTrailingZeros(g)) / k;
                g &= g - 1;
                if (c >= n.length) return out == null ? List.of() : out;
                if (allFit(d[c], base[c], answer, query)) {
                    if (out == null) out = new ArrayList<>(minFits);
                    out.add(n[c]);
                    if (out.size() >= minFits) return out;
                }
            }
        }
        return out == null ? List.of() : out;
    }

    /** {@link #allFit(CategoryDetector[], NsaQuery)} reading the pool index's answer where it decides. */
    private static boolean allFit(CategoryDetector[] detectors, int base, long[] answer, NsaQuery query) {
        for (int j = 0; j < detectors.length; j++) {
            int s = base + j;
            boolean fit = PoolIndex.decided(answer, s) ? PoolIndex.self(answer, s) : detectors[j].fits(query);
            if (!fit) return false;
        }
        return true;
    }

    private static boolean allFit(CategoryDetector[] detectors, NsaQuery query) {
        for (CategoryDetector d : detectors) {
            if (!d.fits(query)) return false;
        }
        return true;
    }

    private static boolean allFit(List<CategoryDetector> detectors, String input) {
        for (int i = 0, n = detectors.size(); i < n; i++) {
            if (!detectors.get(i).fits(input)) return false;
        }
        return true;
    }
}
