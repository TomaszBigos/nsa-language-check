package org.madatalk.malagasy;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.HammingMatching;
import org.madatalk.nsa.RContiguousMatching;
import org.madatalk.malagasy.model.MalagasyClassifyResponse;
import org.madatalk.malagasy.model.MalagasyDocumentReport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.madatalk.nsa.pipeline.CategoryPools;
import org.madatalk.nsa.pipeline.DocumentSupport;

/**
 * The Malagasy pipeline: is a word Malagasy, and is a document Malagasy text, foreign text, or Malagasy text with
 * something injected into it. It has its own data (Polish is a foreign language here like any other) and shares
 * nothing with the Polish pipeline but the algorithms. {@link #create} loads the data and trains (or reads from the
 * detector cache) the category detectors of both matchers; the instance is thread-safe and meant to be shared.
 *
 * <pre>{@code
 * MalagasyClassifier mg = MalagasyClassifier.create();
 * MalagasyDocumentReport report = mg.classifyDocument(text, MatcherKind.HAMMING);
 * }</pre>
 *
 * <p>A word goes through the stages of {@link MalagasyWordClassifier}; a document through those of
 * {@link MalagasyDocumentClassifier}.
 */
public class MalagasyClassifier {

    private static final Logger log = LoggerFactory.getLogger(MalagasyClassifier.class);

    private final MalagasyResources data;
    private final CategoryPools pools = new CategoryPools();
    private final MalagasyWordClassifier words;
    private final MalagasyDocumentClassifier documents;
    private final String matcherSummary;

    private MalagasyClassifier(MalagasyConfig cfg) {
        data = new MalagasyResources(cfg);
        int r = cfg.integer("matcher.r");
        int threshold = cfg.integer("matcher.hamming-threshold");
        int length = cfg.integer("matcher.hamming-length");
        matcherSummary = "rcontiguous(r=" + r + "), hamming(" + threshold + "," + length + ")";

        var language = MalagasyResources.LANGUAGE;
        var categories = LanguageDataset.getCategories(language, data.source);
        var training = new CategoryPools.Training(language, data.source, cfg.integer("detectors"),
                cfg.longValue("seed"), cfg.integer("nsa.seeds"), data.markov, data.generatorSignature, data.detectorCache);
        log.info("Training {} categories x 2 matchers for {} / {}", categories.size(), language, data.source);
        pools.warmup(MatcherKind.RCONTIGUOUS, new RContiguousMatching(r), categories, training);
        pools.warmup(MatcherKind.HAMMING, new HammingMatching(threshold, length), categories, training);

        words = new MalagasyWordClassifier(cfg, data, pools);
        documents = new MalagasyDocumentClassifier(cfg, data, words);
    }

    /** Loads the data and trains the detectors: seconds with a warm detector cache, up to a minute cold. */
    public static MalagasyClassifier create(MalagasyConfig config) {
        return new MalagasyClassifier(config);
    }

    /** {@link #create(MalagasyConfig)} with the production configuration. */
    public static MalagasyClassifier create() {
        return create(MalagasyConfig.defaults());
    }

    /** One word (zero-width characters removed first): its verdict and the stage that decided it. */
    public MalagasyClassifyResponse classify(String word, MatcherKind kind) {
        return words.classify(DocumentSupport.stripInvisible(word), kind, true, false);
    }

    /** A whole document: counts, ratios, the aggregate verdicts and the injection signals. */
    public MalagasyDocumentReport classifyDocument(String text, MatcherKind kind) {
        return documents.classify(text, kind);
    }

    public int trainedCategories() {
        return pools.categories(MatcherKind.RCONTIGUOUS);
    }

    public int totalSelfSetWords() {
        return data.categoryWordCount;
    }

    public String matcherSummary() {
        return matcherSummary;
    }
}
