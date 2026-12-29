package org.madatalk.language;

import org.madatalk.nsa.pipeline.PipelineConfig;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuration of {@link LanguageClassifier}: string keys with typed values. An unknown key, a wrong type or a
 * value out of range is an {@link IllegalArgumentException}.
 *
 * <ul>
 *   <li>{@code language}: the key of the language (lowercase letters, digits, '-', '_'); part of every detector-cache
 *       entry, and the classpath location {@code /data/<language>/} when {@code data-dir} is empty;</li>
 *   <li>{@code data-dir}: the directory with the language's files (see {@link LanguageClassifier}); empty = the
 *       classpath;</li>
 *   <li>{@code source}: the dataset folder, {@code words} ({@code categories.txt} + {@code words/*.csv});</li>
 *   <li>{@code scripts}: the language's own scripts, comma-separated {@link Character.UnicodeScript} names; empty =
 *       every script with at least 10% of the letters of the category dataset;</li>
 *   <li>a stage switch per optional file: {@code whitelist}, {@code dictionary}, {@code foreign-dict},
 *       {@code brand-typosquat}, {@code injection.phrases} — a switched-on stage whose file is missing or empty is
 *       an error when the classifier is created;</li>
 *   <li>{@code stages}: the word steps in order, comma-separated (see {@link LanguageClassifier}); NSA always
 *       closes the chain; {@code affix.min-stem}, {@code affix.max-strips}: the {@code affix} step;</li>
 *   <li>{@code nsa.cache-dir}: where trained detectors are kept; empty = {@code <java.io.tmpdir>/nsa}.</li>
 * </ul>
 * The other keys and their defaults are those of the Polish pipeline.
 *
 * <pre>{@code
 * var cfg = LanguageConfig.defaults().set("language", "czech").set("data-dir", "/srv/nsa/czech");
 * }</pre>
 */
public final class LanguageConfig extends PipelineConfig<LanguageConfig> {

    private static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("language", "custom");
        DEFAULTS.put("data-dir", "");
        DEFAULTS.put("source", "words");
        DEFAULTS.put("stages", LanguageWordClassifier.DEFAULT_STAGES);
        DEFAULTS.put("affix.min-stem", 3);
        DEFAULTS.put("affix.max-strips", 2);
        DEFAULTS.put("scripts", "");
        DEFAULTS.put("detectors", 3000);
        DEFAULTS.put("seed", 42L);
        DEFAULTS.put("matcher.r", 3);
        DEFAULTS.put("matcher.hamming-threshold", 4);
        DEFAULTS.put("matcher.hamming-length", 6);
        DEFAULTS.put("nsa.seeds", 1);
        DEFAULTS.put("nsa.min-fits", 1);
        DEFAULTS.put("nsa.markov", true);
        DEFAULTS.put("nsa.markov-order", 2);
        DEFAULTS.put("nsa.cache", true);
        DEFAULTS.put("nsa.cache-dir", "");
        DEFAULTS.put("whitelist", true);
        DEFAULTS.put("dictionary", false);
        DEFAULTS.put("foreign-dict", true);
        DEFAULTS.put("router.short-max-len", 4);
        DEFAULTS.put("homoglyph", true);
        DEFAULTS.put("brand-typosquat", false);
        DEFAULTS.put("brand-typosquat.max-distance", 1);
        DEFAULTS.put("typo", true);
        DEFAULTS.put("typo.max-distance", 2);
        DEFAULTS.put("injection.min-run", 3);
        DEFAULTS.put("injection.unknown-suspicious", true);
        DEFAULTS.put("injection.minority-gap", 8);
        DEFAULTS.put("injection.minority-related-languages", true);
        DEFAULTS.put("injection.script-switch-min-run", 6);
        DEFAULTS.put("injection.phrases", false);
        DEFAULTS.put("language-tally.min-votes", 10);
        DEFAULTS.put("foreign-document.dominant-language", true);
        DEFAULTS.put("foreign-document.dominant-language.max-ratio", 0.3);
        DEFAULTS.put("document-parallel", true);
        DEFAULTS.put("verdict-cache.size", 50_000);
    }

    /** Tighter bounds than "non-negative"; see {@link PipelineConfig}. */
    private static final Map<String, Range> RANGES = Map.ofEntries(
            Map.entry("detectors", Range.atLeast(1)),
            Map.entry("matcher.r", Range.atLeast(1)),
            Map.entry("matcher.hamming-length", Range.atLeast(1)),
            Map.entry("nsa.min-fits", Range.atLeast(1)),
            Map.entry("affix.min-stem", Range.atLeast(1)),
            Map.entry("affix.max-strips", Range.atLeast(1)),
            Map.entry("nsa.seeds", Range.atLeast(1)),
            Map.entry("nsa.markov-order", Range.atLeast(1)),
            Map.entry("injection.min-run", Range.atLeast(1)),
            Map.entry("injection.script-switch-min-run", Range.atLeast(1)),
            Map.entry("foreign-document.dominant-language.max-ratio", Range.RATIO));

    private LanguageConfig() {
        super(DEFAULTS, RANGES);
    }

    /** The defaults: a language called {@code custom} on the classpath; set at least {@code language}. */
    public static LanguageConfig defaults() {
        return new LanguageConfig();
    }

    /** {@link #defaults()} with the given keys overridden. */
    public static LanguageConfig fromProperties(Map<String, String> properties) {
        return defaults().setAll(properties);
    }
}
