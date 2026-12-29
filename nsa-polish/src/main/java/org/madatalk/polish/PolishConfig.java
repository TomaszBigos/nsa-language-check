package org.madatalk.polish;

import java.util.LinkedHashMap;
import java.util.Map;
import org.madatalk.nsa.pipeline.PipelineConfig;

/**
 * Configuration of {@link PolishClassifier}: string keys with typed values; the defaults are the measured production
 * values. An unknown key, a wrong type or a value out of range is an {@link IllegalArgumentException}.
 * <p>{@code document-parallel}: classify a document's distinct words in parallel. {@code verdict-cache.size}: word
 * verdicts remembered across documents (0 = none).
 *
 * <pre>{@code
 * PolishClassifier c = PolishClassifier.create(PolishConfig.defaults().set("foreign-demote", "false"));
 * }</pre>
 */
public final class PolishConfig extends PipelineConfig<PolishConfig> {

    private static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("language", "polish");
        DEFAULTS.put("source", "claude");
        DEFAULTS.put("detectors", 3000);
        DEFAULTS.put("seed", 42L);
        DEFAULTS.put("matcher.r", 3);
        DEFAULTS.put("matcher.hamming-threshold", 4);
        DEFAULTS.put("matcher.hamming-length", 6);
        DEFAULTS.put("injection.min-run", 3);
        DEFAULTS.put("foreign-dict", true);
        DEFAULTS.put("router.short-max-len", 4);
        DEFAULTS.put("nsa.seeds", 1);
        DEFAULTS.put("nsa.min-fits", 1);
        DEFAULTS.put("nsa.markov", true);
        DEFAULTS.put("nsa.markov-order", 2);
        DEFAULTS.put("nsa.cache", true);
        DEFAULTS.put("nsa.cache-dir", "");
        DEFAULTS.put("typo", true);
        DEFAULTS.put("typo.max-distance", 2);
        DEFAULTS.put("brand-typosquat", true);
        DEFAULTS.put("brand-typosquat.max-distance", 1);
        DEFAULTS.put("homoglyph", true);
        DEFAULTS.put("injection.patterns-pl", true);
        DEFAULTS.put("language-tally.min-votes", 10);
        DEFAULTS.put("injection.minority-gap", 8);
        DEFAULTS.put("injection.minority-related-languages", true);
        DEFAULTS.put("injection.script-switch-min-run", 6);
        DEFAULTS.put("foreign-demote", true);
        DEFAULTS.put("foreign-demote.max-len", 6);
        DEFAULTS.put("foreign-demote.min-document-ratio", 0.5);
        DEFAULTS.put("foreign-document.dominant-language", true);
        DEFAULTS.put("foreign-document.dominant-language.max-ratio", 0.3);
        DEFAULTS.put("foreign-document.foreign-letters", true);
        DEFAULTS.put("foreign-document.foreign-letters.min-ratio", 0.3);
        DEFAULTS.put("foreign-dict.malagasy", true);
        DEFAULTS.put("foreign-dict.malagasy.skip-capitalized", true);
        DEFAULTS.put("abbreviations", true);
        DEFAULTS.put("abbreviations.max-len", 4);
        DEFAULTS.put("abbreviations.min-document-ratio", 0.8);
        DEFAULTS.put("document-parallel", true);
        DEFAULTS.put("verdict-cache.size", 50_000);
    }

    /** Tighter bounds than "non-negative"; see {@link PipelineConfig}. */
    private static final Map<String, Range> RANGES = Map.ofEntries(
            Map.entry("detectors", Range.atLeast(1)),
            Map.entry("matcher.r", Range.atLeast(1)),
            Map.entry("matcher.hamming-length", Range.atLeast(1)),
            Map.entry("nsa.min-fits", Range.atLeast(1)),
            Map.entry("nsa.seeds", Range.atLeast(1)),
            Map.entry("nsa.markov-order", Range.atLeast(1)),
            Map.entry("injection.min-run", Range.atLeast(1)),
            Map.entry("injection.script-switch-min-run", Range.atLeast(1)),
            Map.entry("foreign-demote.min-document-ratio", Range.RATIO),
            Map.entry("foreign-document.dominant-language.max-ratio", Range.RATIO),
            Map.entry("foreign-document.foreign-letters.min-ratio", Range.RATIO),
            Map.entry("abbreviations.min-document-ratio", Range.RATIO));

    private PolishConfig() {
        super(DEFAULTS, RANGES);
    }

    /** Production configuration. */
    public static PolishConfig defaults() {
        return new PolishConfig();
    }

    /** Production configuration with the given keys overridden. */
    public static PolishConfig fromProperties(Map<String, String> properties) {
        return defaults().setAll(properties);
    }
}
