package org.madatalk.language;

import org.madatalk.nsa.DetectorCache;
import org.madatalk.nsa.LazyCandidateGenerator;
import org.madatalk.nsa.LowerCase;
import org.madatalk.nsa.MarkovCandidateGenerator;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.madatalk.nsa.pipeline.BrandMatching;
import org.madatalk.nsa.pipeline.BrandTokens;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;
import org.madatalk.nsa.pipeline.Scripts;
import org.madatalk.nsa.pipeline.Tokenizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/**
 * The files of one language, loaded once. A file read by a switched-on stage must exist and must not be empty:
 * a stage without its data would silently decide nothing.
 */
final class LanguageResources implements LanguageData {

    private static final Logger log = LoggerFactory.getLogger(LanguageResources.class);

    /** A script with at least this share of the dataset's letters is one of the language's own. */
    static final double SCRIPT_SHARE = 0.10;

    final Language language;
    final Source source;
    final Set<String> functionWords;
    final Set<String> dictionary;
    /** The foreign word lists (FOREIGN_DICT) and the Markov corpus of the detector candidates. */
    final ForeignWordDictionary foreignWords;
    /** The words of the category dataset, lowercase. */
    final Set<String> categoryWords;
    /** The language's own scripts; COMMON and INHERITED are never foreign. */
    final Set<Character.UnicodeScript> scripts;
    final BrandTokens brands;
    /** {@code injection_phrases.txt}: each line and its tokens (lowercase). */
    final List<String> phrases;
    final List<List<String>> phraseTokens;
    /** Word-like detector candidates from the foreign lists, built only on a detector-cache miss; null = uniform. */
    final LazyCandidateGenerator markov;
    /** Part of the detector cache key: changes whenever the Markov corpus does. */
    final String generatorSignature;
    final DetectorCache detectorCache;

    LanguageResources(LanguageConfig cfg) {
        String dir = cfg.string("data-dir");
        language = dir.isEmpty() ? Language.of(cfg.string("language")) : Language.of(cfg.string("language"), Path.of(dir));
        source = Source.parse(cfg.string("source"));
        boolean markovOn = cfg.bool("nsa.markov");
        functionWords = cfg.bool("whitelist") ? wordList("function_words.txt") : Set.of();
        dictionary = cfg.bool("dictionary") ? wordList("dictionary.txt") : Set.of();
        foreignWords = cfg.bool("foreign-dict") || markovOn ? foreignList("foreign_words.txt") : ForeignWordDictionary.empty();
        brands = cfg.bool("brand-typosquat")
                ? BrandTokens.of(BrandMatching.tokensOf(wordList("brands.txt"))) : BrandTokens.empty();
        var words = new HashSet<String>();
        for (var e : LanguageDataset.getEntries(language, source)) words.add(e.word().toLowerCase(Locale.ROOT));
        if (words.isEmpty()) throw new IllegalStateException(language.describe("categories.txt") + ": no category words");
        categoryWords = Set.copyOf(words);
        scripts = cfg.string("scripts").isBlank() ? scriptsOf(LanguageDataset.getEntries(language, source))
                : parseScripts(cfg.string("scripts"));
        phrases = new ArrayList<>();
        phraseTokens = new ArrayList<>();
        if (cfg.bool("injection.phrases")) {
            for (String line : lines("injection_phrases.txt")) {
                var tokens = Tokenizer.tokenize(line).stream().map(Tokenizer.Token::lower).toList();
                if (tokens.isEmpty()) continue;
                phrases.add(line);
                phraseTokens.add(tokens);
            }
        }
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
        log.info("{}: {} function words, {} dictionary words, {} foreign forms ({} languages), {} category words, "
                        + "scripts {}, {} brand tokens, {} injection phrases, detector candidates {}",
                language, functionWords.size(), dictionary.size(), foreignWords.size(), foreignWords.languages().size(),
                categoryWords.size(), scripts, brands.size(), phrases.size(), generatorSignature);
    }

    @Override
    public Language language() {
        return language;
    }

    @Override
    public Set<String> functionWords() {
        return functionWords;
    }

    @Override
    public Set<String> dictionary() {
        return dictionary;
    }

    @Override
    public Set<String> categoryWords() {
        return categoryWords;
    }

    @Override
    public Set<Character.UnicodeScript> scripts() {
        return scripts;
    }

    /** The lines of a required file of this language (UTF-8, trimmed, blank lines skipped). */
    @Override
    public List<String> lines(String name) {
        try (InputStream is = language.open(name)) {
            if (is == null) throw new IllegalStateException(language.describe(name) + " not found (required by a switched-on stage)");
            var out = new ArrayList<String>();
            var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) out.add(line);
            }
            if (out.isEmpty()) throw new IllegalStateException(language.describe(name) + " is empty");
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + language.describe(name), e);
        }
    }

    /** One word per line, lowercase. */
    private Set<String> wordList(String name) {
        var out = new HashSet<String>();
        for (String line : lines(name)) out.add(LowerCase.root(line));
        return Set.copyOf(out);
    }

    /** {@code word<TAB>lang1,lang2} per line (the format of the bundled pipelines' foreign lists). */
    private ForeignWordDictionary foreignList(String name) {
        return ForeignWordDictionary.parse(lines(name));
    }

    /** Every script with at least {@link #SCRIPT_SHARE} of the dataset's letters. */
    static Set<Character.UnicodeScript> scriptsOf(List<LanguageDataset.Entry> entries) {
        var counts = new TreeMap<Character.UnicodeScript, Integer>();
        int letters = 0;
        for (var e : entries) {
            String w = e.word();
            for (int i = 0; i < w.length(); ) {
                int cp = w.codePointAt(i);
                i += Character.charCount(cp);
                if (!Character.isLetter(cp)) continue;
                var sc = Scripts.script(cp);
                if (sc == Character.UnicodeScript.COMMON || sc == Character.UnicodeScript.INHERITED) continue;
                counts.merge(sc, 1, Integer::sum);
                letters++;
            }
        }
        var out = EnumSet.noneOf(Character.UnicodeScript.class);
        for (var c : counts.entrySet()) {
            if (c.getValue() >= SCRIPT_SHARE * letters) out.add(c.getKey());
        }
        return out;
    }

    static Set<Character.UnicodeScript> parseScripts(String list) {
        var out = EnumSet.noneOf(Character.UnicodeScript.class);
        for (String s : list.split(",")) {
            if (!s.isBlank()) out.add(Character.UnicodeScript.valueOf(s.trim().toUpperCase(Locale.ROOT)));
        }
        return out;
    }
}
