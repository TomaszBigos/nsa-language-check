package org.madatalk.malagasy;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.madatalk.nsa.DetectorCache;
import org.madatalk.nsa.LazyCandidateGenerator;
import org.madatalk.nsa.MarkovCandidateGenerator;
import org.madatalk.malagasy.model.MalagasyClassifyResponse.Via;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.madatalk.nsa.pipeline.BrandTokens;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 * The word lists of the Malagasy pipeline, loaded once from the data jar. Malagasy has no morphological dictionary
 * like PoliMorf; its vocabulary is the category dataset, a corpus dictionary (Malagasy Wikipedia) and a legal
 * register (acts of the Malagasy legal portal). A list read by an enabled stage must exist and must not be empty.
 */
final class MalagasyResources {

    private static final Logger log = LoggerFactory.getLogger(MalagasyResources.class);

    static final Language LANGUAGE = Language.MALAGASY;

    final Source source;
    /** Closed-class forms (WHITELIST). */
    final Set<String> functionWords;
    /** Short English words never attested in Malagasy text (SHORT_FOREIGN; "the" is "tea" in the category set). */
    final ForeignWordDictionary shortForeign;
    /**
     * Word -&gt; the exact-match stage that decides it: CATEGORY_DATASET (the category set minus the loanword
     * exclusions, English glosses the generating model copied in), else DICTIONARY, else LEGAL.
     */
    final Map<String, Via> lexicon;
    final int categoryWordCount;
    /** The 39 foreign word lists (Polish included, tagged pl) and the Markov corpus of the detector candidates. */
    final ForeignWordDictionary foreignWords;
    final BrandTokens brands;
    /** Brands that are also ordinary words ("orange"): matched only through leetspeak ("0range"). */
    final Set<String> leetOnlyBrands;
    final MalagasyInjectionPatternDetector patterns;
    final LazyCandidateGenerator markov;
    final String generatorSignature;
    final DetectorCache detectorCache;

    MalagasyResources(MalagasyConfig cfg) {
        source = Source.parse(cfg.string("source"));
        functionWords = cfg.bool("whitelist") ? loadWordList("/data/malagasy/function_words.txt", true) : Set.of();
        shortForeign = cfg.bool("short-foreign")
                ? ForeignWordDictionary.loadRequired("/data/malagasy/short_foreign_words.txt") : ForeignWordDictionary.empty();

        var categoryWords = LanguageDataset.getEntries(LANGUAGE, source).stream()
                .map(e -> e.word().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        categoryWordCount = categoryWords.size();
        var exclusions = cfg.bool("loanword-exclusions") ? loadWordList("/data/malagasy/loanword_exclusions.txt", true) : Set.<String>of();
        var dictionary = cfg.bool("dictionary") ? loadWordList("/data/malagasy/dictionary.txt", true) : Set.<String>of();
        var legal = cfg.bool("legal-dictionary") ? loadWordList("/data/malagasy/legal_words.txt", true) : Set.<String>of();
        var lex = HashMap.<String, Via>newHashMap(categoryWords.size() + dictionary.size() + legal.size());
        for (String w : categoryWords) if (!exclusions.contains(w)) lex.put(w, Via.CATEGORY_DATASET);
        for (String w : dictionary) lex.putIfAbsent(w, Via.DICTIONARY);
        for (String w : legal) lex.putIfAbsent(w, Via.LEGAL);
        lexicon = lex;

        foreignWords = ForeignWordDictionary.loadRequired("/data/malagasy/foreign_words.txt");
        int brandMinLen = cfg.integer("brand-typosquat.min-len");
        if (cfg.bool("brand-typosquat")) {
            brands = BrandTokens.of(MalagasyBrands.tokensOf(loadWordList("/data/malagasy/brands.txt", true), brandMinLen));
            leetOnlyBrands = MalagasyBrands.tokensOf(loadWordList("/data/malagasy/brands_leet.txt", true), brandMinLen);
        } else {
            brands = BrandTokens.empty();
            leetOnlyBrands = Set.of();
        }
        patterns = cfg.bool("injection.patterns-mg")
                ? MalagasyInjectionPatternDetector.load("/data/malagasy/injection_patterns_mg.txt", true)
                : MalagasyInjectionPatternDetector.empty();

        if (cfg.bool("nsa.markov")) {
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

        log.info("Malagasy data: {} function words, {} short foreign, {} lexicon words, {} foreign forms ({} languages), "
                        + "{} brand tokens, {} injection patterns, detector candidates {}",
                functionWords.size(), shortForeign.size(), lexicon.size(), foreignWords.size(),
                foreignWords.languages().size(), brands.size(), patterns.patternCount(), generatorSignature);
    }

    /**
     * One word per line, UTF-8, lowercased; blank lines and {@code #} comments skipped; a tab starts a gloss for human
     * review (only the form before it is the word). {@code required}: missing or empty is an error.
     */
    static Set<String> loadWordList(String resourcePath, boolean required) {
        try (InputStream is = MalagasyResources.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                if (required) throw new IllegalStateException(resourcePath + " not found on classpath");
                log.warn("{} not found on classpath; list disabled", resourcePath);
                return Set.of();
            }
            var words = new HashSet<String>();
            var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim().toLowerCase(Locale.ROOT);
                if (line.isEmpty() || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                words.add(tab < 0 ? line : line.substring(0, tab).trim());
            }
            if (required && words.isEmpty()) throw new IllegalStateException(resourcePath + " is empty");
            return Set.copyOf(words);
        } catch (IOException e) {
            if (required) throw new UncheckedIOException("Failed to load " + resourcePath, e);
            log.warn("Failed to load {}: {}", resourcePath, e.getMessage());
            return Set.of();
        }
    }
}
