package org.madatalk.malagasy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.madatalk.nsa.pipeline.PipelineConfig;

/**
 * Configuration of {@link MalagasyClassifier}: string keys with typed values; the defaults are the measured production
 * values. An unknown key, a wrong type or a value out of range is an {@link IllegalArgumentException}.
 * <p>{@code document-parallel}: classify a long document's distinct words in parallel. {@code verdict-cache.size}:
 * word verdicts remembered across documents (0 = none); {@code verdict-cache.warm}: fill it at start from frequent
 * Malagasy words, on a background thread.
 *
 * <pre>{@code
 * MalagasyClassifier c = MalagasyClassifier.create(MalagasyConfig.defaults().set("context", "false"));
 * }</pre>
 */
public final class MalagasyConfig extends PipelineConfig<MalagasyConfig> {

    private static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("source", "merged");
        DEFAULTS.put("detectors", 3000);
        DEFAULTS.put("seed", 42L);
        DEFAULTS.put("matcher.r", 3);
        DEFAULTS.put("matcher.hamming-threshold", 4);
        DEFAULTS.put("matcher.hamming-length", 6);
        DEFAULTS.put("nsa.min-fits", 1);
        DEFAULTS.put("nsa.seeds", 2);
        DEFAULTS.put("nsa.markov", true);
        DEFAULTS.put("nsa.markov-order", 2);
        DEFAULTS.put("nsa.cache", true);
        DEFAULTS.put("nsa.cache-dir", "");
        DEFAULTS.put("router.short-max-len", 4);
        DEFAULTS.put("whitelist", true);
        DEFAULTS.put("short-foreign", true);
        DEFAULTS.put("loanword-exclusions", true);
        DEFAULTS.put("dictionary", true);
        DEFAULTS.put("morphology", true);
        DEFAULTS.put("morphology.min-len", 5);
        DEFAULTS.put("legal-dictionary", true);
        DEFAULTS.put("affixes", true);
        DEFAULTS.put("affixes.min-len", 6);
        DEFAULTS.put("affixes.min-stem", 4);
        DEFAULTS.put("context", true);
        DEFAULTS.put("context.window", 3);
        DEFAULTS.put("context.threshold", 0.8);
        DEFAULTS.put("context.min-neighbours", 3);
        DEFAULTS.put("context.min-document-ratio", 0.8);
        DEFAULTS.put("injection.min-run", 3);
        DEFAULTS.put("injection.max-gap", 2);
        DEFAULTS.put("injection.minority-related-languages", true);
        DEFAULTS.put("injection.oov-suspicious", true);
        DEFAULTS.put("injection.foreign-document-ratio", 0.5);
        DEFAULTS.put("injection.patterns-mg", true);
        DEFAULTS.put("proper-noun", true);
        DEFAULTS.put("proper-noun.exclude-from-ratio", false);
        DEFAULTS.put("foreign-demote", true);
        DEFAULTS.put("foreign-demote.max-len", 2);
        DEFAULTS.put("foreign-demote.max-document-ratio", 0.8);
        DEFAULTS.put("injection.invisible-in-word", true);
        DEFAULTS.put("document-parallel", true);
        DEFAULTS.put("verdict-cache.size", 50_000);
        DEFAULTS.put("verdict-cache.warm", true);
        DEFAULTS.put("injection.script-switch-min-run", 6);
        DEFAULTS.put("language-tally.min-votes", 10);
        DEFAULTS.put("homoglyph", true);
        DEFAULTS.put("homoglyph.min-len", 3);
        DEFAULTS.put("brand-typosquat", true);
        DEFAULTS.put("brand-typosquat.max-distance", 1);
        DEFAULTS.put("brand-typosquat.min-len", 5);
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
            Map.entry("context.threshold", Range.RATIO),
            Map.entry("context.min-document-ratio", Range.RATIO),
            Map.entry("injection.foreign-document-ratio", Range.RATIO),
            Map.entry("foreign-demote.max-document-ratio", Range.RATIO));

    private MalagasyConfig() {
        super(DEFAULTS, RANGES);
    }

    /** Production configuration. */
    public static MalagasyConfig defaults() {
        return new MalagasyConfig();
    }

    /** Production configuration with the given keys overridden. */
    public static MalagasyConfig fromProperties(Map<String, String> properties) {
        return defaults().setAll(properties);
    }
}
