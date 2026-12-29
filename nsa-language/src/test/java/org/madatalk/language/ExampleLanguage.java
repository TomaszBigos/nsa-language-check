package org.madatalk.language;

import java.nio.file.Path;

/**
 * The example language of {@code examples/data/malagasy-mini} (a slice of the Malagasy data under its own key), with
 * every optional stage switched on, and the classifier shared by the tests (training once per JVM).
 */
final class ExampleLanguage {

    static final Path DIR = Path.of("..", "examples", "data", "malagasy-mini");

    private static LanguageClassifier classifier;

    private ExampleLanguage() {
    }

    static LanguageConfig config() {
        return LanguageConfig.defaults()
                .set("language", "malagasy-mini")
                .set("data-dir", DIR.toString())
                .set("dictionary", "true")
                .set("brand-typosquat", "true")
                .set("injection.phrases", "true")
                .set("nsa.cache-dir", Path.of("target", "nsa-cache").toString());
    }

    static synchronized LanguageClassifier classifier() {
        if (classifier == null) classifier = LanguageClassifier.create(config());
        return classifier;
    }
}
