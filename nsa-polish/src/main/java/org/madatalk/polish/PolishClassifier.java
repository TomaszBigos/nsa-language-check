package org.madatalk.polish;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.CategoryDetector;
import org.madatalk.nsa.HammingMatching;
import org.madatalk.nsa.RContiguousMatching;
import org.madatalk.polish.model.ClassifyResponse;
import org.madatalk.polish.model.DocumentReport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.polish.model.RankResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.Locale;
import org.madatalk.nsa.pipeline.CategoryPools;

/**
 * The Polish pipeline: is a word Polish, and is a document Polish text, foreign text, or Polish text with something
 * injected into it. {@link #create} loads the data and trains (or reads from the detector cache) the category
 * detectors of both matchers; the instance is thread-safe and meant to be shared.
 *
 * <pre>{@code
 * PolishClassifier pl = PolishClassifier.create();
 * DocumentReport report = pl.classifyDocument(text, MatcherKind.HAMMING);
 * }</pre>
 *
 * <p>A word goes through the stages of {@link PolishWordClassifier}; a document through those of
 * {@link PolishDocumentClassifier}.
 */
public class PolishClassifier {

    private static final Logger log = LoggerFactory.getLogger(PolishClassifier.class);

    /** Fewer matched detectors first, an equal count by category name (ties are common: many categories match 0). */
    static final Comparator<RankResponse.Entry> RANK_ORDER =
            Comparator.comparingInt(RankResponse.Entry::matchedDetectors).thenComparing(RankResponse.Entry::category);

    private final PolishResources data;
    private final CategoryPools pools = new CategoryPools();
    private final PolishWordClassifier words;
    private final PolishDocumentClassifier documents;
    private final String matcherSummary;

    private PolishClassifier(PolishConfig cfg) {
        data = new PolishResources(cfg);
        int r = cfg.integer("matcher.r");
        int threshold = cfg.integer("matcher.hamming-threshold");
        int length = cfg.integer("matcher.hamming-length");
        matcherSummary = "rcontiguous(r=" + r + "), hamming(" + threshold + "," + length + ")";

        var categories = LanguageDataset.getCategories(data.language, data.source);
        var training = new CategoryPools.Training(data.language, data.source, cfg.integer("detectors"),
                cfg.longValue("seed"), cfg.integer("nsa.seeds"), data.markov, data.generatorSignature, data.detectorCache);
        log.info("Training {} categories x 2 matchers for {} / {}", categories.size(), data.language, data.source);
        pools.warmup(MatcherKind.RCONTIGUOUS, new RContiguousMatching(r), categories, training);
        pools.warmup(MatcherKind.HAMMING, new HammingMatching(threshold, length), categories, training);

        words = new PolishWordClassifier(cfg, data, pools);
        documents = new PolishDocumentClassifier(cfg, data, words);
    }

    /** Loads the data and trains the detectors: seconds with a warm detector cache, up to a minute cold. */
    public static PolishClassifier create(PolishConfig config) {
        return new PolishClassifier(config);
    }

    /** {@link #create(PolishConfig)} with the production configuration. */
    public static PolishClassifier create() {
        return create(PolishConfig.defaults());
    }

    /** One word: its verdict, the stage that decided it, and (when NSA decided) the first fitting categories. */
    public ClassifyResponse classify(String word, MatcherKind kind) {
        return words.classify(word, kind, data.foreignLookup, false);
    }

    /** A whole document: counts, ratios, the aggregate verdicts and the injection signals. */
    public DocumentReport classifyDocument(String text, MatcherKind kind) {
        return documents.classify(text, kind);
    }

    /** The {@code topK} categories the word fits best (fewest matched detectors). */
    public RankResponse rank(String word, int topK, MatcherKind kind) {
        long t0 = System.currentTimeMillis();
        String input = word.trim().toLowerCase(Locale.ROOT);
        MatcherKind chosen = MatcherKind.orDefault(kind);
        var entries = pools.pool(chosen).entrySet().parallelStream()
                .map(e -> {
                    var results = e.getValue().stream().map(d -> d.detect(input)).toList();
                    boolean isSelf = results.stream().allMatch(CategoryDetector.Result::isSelf);
                    int matched = results.stream().mapToInt(CategoryDetector.Result::matchedDetectors).sum();
                    return new RankResponse.Entry(e.getKey(), isSelf, matched, e.getValue().get(0).selfSetSize());
                })
                .sorted(RANK_ORDER)
                .limit(Math.max(1, topK))
                .toList();
        return new RankResponse(input, entries, chosen, System.currentTimeMillis() - t0);
    }

    public int trainedCategories() {
        var pool = pools.pool(MatcherKind.RCONTIGUOUS);
        return pool == null ? 0 : pool.size();
    }

    public int totalSelfSetWords() {
        var pool = pools.pool(MatcherKind.RCONTIGUOUS);
        if (pool == null) return 0;
        return pool.values().stream().mapToInt(detectors -> detectors.get(0).selfSetSize()).sum();
    }

    public String matcherSummary() {
        return matcherSummary;
    }
}
