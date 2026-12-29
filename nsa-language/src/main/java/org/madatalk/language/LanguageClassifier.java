package org.madatalk.language;

import org.madatalk.language.model.DocumentReport;
import org.madatalk.language.model.WordResult;
import org.madatalk.nsa.HammingMatching;
import org.madatalk.nsa.RContiguousMatching;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.pipeline.CategoryPools;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/**
 * A pipeline for a language the library does not ship, built from that language's files alone. The directory
 * ({@code data-dir}) or the classpath folder {@code /data/<language>/} holds:
 * <ul>
 *   <li>{@code categories.txt}: one category per line, and {@code words/<category>.csv}: {@code word,gloss} per line
 *       (about 100-200 words of one topic per file) — the self sets of the detectors and the CATEGORY_DATASET
 *       stage; required;</li>
 *   <li>{@code foreign_words.txt}: {@code word<TAB>lang1,lang2} per line, words of other languages, without the
 *       language's own words — FOREIGN_DICT, the language votes and the corpus of the detector candidates;
 *       required while {@code foreign-dict} or {@code nsa.markov} is on;</li>
 *   <li>{@code function_words.txt}: closed-class words, one per line (WHITELIST; {@code whitelist});</li>
 *   <li>optional: {@code dictionary.txt} (a word list, e.g. from a corpus; {@code dictionary}), {@code brands.txt}
 *       (brand names; {@code brand-typosquat}), {@code injection_phrases.txt} (phrases of instruction hijacking in
 *       the language, one per line; {@code injection.phrases}).</li>
 *   <li>{@code suffixes.txt}: endings of the language, one per line, for the {@code affix} step (agglutinative
 *       languages: put {@code affix} into {@code stages}).</li>
 * </ul>
 * The word steps run in the order of {@code stages} (built-in ones in {@code LanguageWordClassifier}); a language's
 * own code joins them as a {@link WordStageProvider}.
 * {@link #create} loads them and trains (or reads from the detector cache) the detectors of both matchers; the
 * instance is thread-safe and meant to be shared.
 *
 * <pre>{@code
 * var cs = LanguageClassifier.create(LanguageConfig.defaults()
 *         .set("language", "czech").set("data-dir", "/srv/nsa/czech").set("dictionary", "true"));
 * DocumentReport report = cs.classifyDocument(text, MatcherKind.HAMMING);
 * }</pre>
 */
public final class LanguageClassifier {

    private static final Logger log = LoggerFactory.getLogger(LanguageClassifier.class);

    private final LanguageResources data;
    private final CategoryPools pools = new CategoryPools();
    private final LanguageWordClassifier words;
    private final LanguageDocumentClassifier documents;

    private LanguageClassifier(LanguageConfig cfg, List<WordStageProvider> providers) {
        data = new LanguageResources(cfg);
        var categories = LanguageDataset.getCategories(data.language, data.source);
        var training = new CategoryPools.Training(data.language, data.source, cfg.integer("detectors"),
                cfg.longValue("seed"), cfg.integer("nsa.seeds"), data.markov, data.generatorSignature, data.detectorCache);
        log.info("Training {} categories x 2 matchers for {} / {}", categories.size(), data.language, data.source);
        pools.warmup(MatcherKind.RCONTIGUOUS, new RContiguousMatching(cfg.integer("matcher.r")), categories, training);
        pools.warmup(MatcherKind.HAMMING, new HammingMatching(cfg.integer("matcher.hamming-threshold"),
                cfg.integer("matcher.hamming-length")), categories, training);
        var all = new ArrayList<>(providers);
        ServiceLoader.load(WordStageProvider.class).forEach(all::add);
        words = new LanguageWordClassifier(cfg, data, pools, all);
        documents = new LanguageDocumentClassifier(cfg, data, words);
    }

    /** Loads the language's files and trains the detectors (seconds with a warm detector cache). */
    public static LanguageClassifier create(LanguageConfig config) {
        return new LanguageClassifier(config, List.of());
    }

    /**
     * {@link #create(LanguageConfig)} with the language's own steps: each provider is used where its name stands in
     * {@code stages} (providers on the class path, found by {@link ServiceLoader}, are added to these).
     */
    public static LanguageClassifier create(LanguageConfig config, List<WordStageProvider> providers) {
        return new LanguageClassifier(config, List.copyOf(providers));
    }

    /** The word steps in the order they run (NSA closes the chain). */
    public List<String> stages() {
        return words.stageNames();
    }

    /** One word: its verdict, the stage that decided it, and (when NSA decided) the first fitting categories. */
    public WordResult classify(String word, MatcherKind kind) {
        return words.classify(word, kind, false);
    }

    /** A whole document: counts, ratios, the aggregate verdicts and the signals. */
    public DocumentReport classifyDocument(String text, MatcherKind kind) {
        return documents.classify(text, kind);
    }

    public Language language() {
        return data.language;
    }

    /** The language's own scripts (configured, or found in the category dataset). */
    public java.util.Set<Character.UnicodeScript> scripts() {
        return data.scripts;
    }

    public int trainedCategories() {
        var pool = pools.pool(MatcherKind.HAMMING);
        return pool == null ? 0 : pool.size();
    }
}
