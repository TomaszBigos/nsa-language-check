package org.madatalk.polish;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.madatalk.nsa.DetectorCache;
import org.madatalk.nsa.LazyCandidateGenerator;
import org.madatalk.nsa.MarkovCandidateGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.madatalk.nsa.pipeline.BrandTokens;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 * The word lists and dictionaries of the Polish pipeline, loaded once from the data jar. A list read by an enabled
 * stage must exist and must not be empty; otherwise loading fails (a stage without its data would silently detect
 * nothing).
 */
final class PolishResources {

    private static final Logger log = LoggerFactory.getLogger(PolishResources.class);

    final Language language;
    final Source source;
    final Polimorf polimorf = new Polimorf();
    /** Closed-class forms (WHITELIST). */
    final Set<String> functionWords;
    /** The foreign word lists (FOREIGN_DICT) and the Markov corpus of the detector candidates. */
    final ForeignWordDictionary foreignWords;
    /**
     * What FOREIGN_DICT looks up: {@link #foreignWords} plus Malagasy forms. Kept apart because the Markov corpus
     * must not change: Malagasy forms in it would retrain every category's detectors.
     */
    final ForeignWordDictionary foreignLookup;
    /** The words of the category dataset, lowercase (CATEGORY_DATASET: curated words PoliMorf lacks). */
    final Set<String> categoryWords;
    final BrandTokens brands;
    final InjectionPatternDetector patterns;
    /** Word-like detector candidates from the foreign lists, built only on a detector-cache miss; null = uniform. */
    final LazyCandidateGenerator markov;
    /** Part of the detector cache key: changes whenever the Markov corpus does. */
    final String generatorSignature;
    final DetectorCache detectorCache;

    PolishResources(PolishConfig cfg) {
        language = Language.parse(cfg.string("language"));
        source = Source.parse(cfg.string("source"));
        boolean foreignDict = cfg.bool("foreign-dict");
        boolean markovOn = cfg.bool("nsa.markov");

        functionWords = loadWordList("/data/polish/function_words.txt", true);
        foreignWords = foreignDict || markovOn
                ? ForeignWordDictionary.loadRequired("/data/polish/foreign_words.txt") : ForeignWordDictionary.empty();
        foreignLookup = foreignDict && cfg.bool("foreign-dict.malagasy")
                ? ForeignWordDictionary.union(foreignWords, ForeignWordDictionary.loadRequired("/data/polish/foreign_words_mg.txt"))
                : foreignWords;
        brands = cfg.bool("brand-typosquat")
                ? BrandTokens.of(PolishBrands.tokensOf(loadWordList("/data/polish/brands.txt", true))) : BrandTokens.empty();
        categoryWords = LanguageDataset.getEntries(language, source).stream()
                .map(e -> e.word().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        patterns = cfg.bool("injection.patterns-pl")
                ? InjectionPatternDetector.load("/data/polish/injection_patterns_pl.txt", true) : InjectionPatternDetector.empty();

        if (markovOn) {
            int order = cfg.integer("nsa.markov-order");
            var corpus = foreignWords.words();
            markov = new LazyCandidateGenerator("markov(order=" + order + ", lazy)",
                    () -> MarkovCandidateGenerator.train(corpus, order));
            generatorSignature = "markov-o" + order + "-" + DetectorCache.hash(corpus);
        } else {
            markov = null;
            generatorSignature = "uniform";
        }
        detectorCache = cfg.bool("nsa.cache") ? new DetectorCache(DetectorCache.directory(cfg.string("nsa.cache-dir"))) : null;

        log.info("Polish data: {} function words, {} foreign forms ({} languages), {} category words, {} brand tokens, "
                        + "{} injection patterns, detector candidates {}",
                functionWords.size(), foreignLookup.size(), foreignLookup.languages().size(), categoryWords.size(),
                brands.size(), patterns.patternCount(), generatorSignature);
    }

    /** One word per line, UTF-8, trimmed, blank lines skipped. {@code required}: missing or empty is an error. */
    static Set<String> loadWordList(String resourcePath, boolean required) {
        try (InputStream is = PolishResources.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                if (required) throw new IllegalStateException(resourcePath + " not found on classpath");
                log.warn("{} not found on classpath; list disabled", resourcePath);
                return Set.of();
            }
            var words = new HashSet<String>();
            var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) words.add(line);
            }
            if (required && words.isEmpty()) throw new IllegalStateException(resourcePath + " is empty");
            return words;
        } catch (IOException e) {
            if (required) throw new UncheckedIOException("Failed to load " + resourcePath, e);
            log.warn("Failed to load {}: {}", resourcePath, e.getMessage());
            return Set.of();
        }
    }
}
