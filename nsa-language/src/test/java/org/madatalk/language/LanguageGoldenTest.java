package org.madatalk.language;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.pipeline.GoldenFile;
import org.madatalk.nsa.pipeline.MatcherKind;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Golden test of the data-driven pipeline on the example language: every Malagasy sample (both matchers), every
 * Polish sample (HAMMING) and {@link GoldenFile#words} (word API), compared answer by answer with
 * {@code src/test/resources/golden/language.tsv}. The Rust library reads the same file, so the two implementations
 * of this pipeline stay equal. Regenerate after a deliberate change with
 * {@code mvn -pl nsa-language test -Dtest=LanguageGoldenTest -Dgolden.update=true}.
 */
class LanguageGoldenTest {

    private static final Path SAMPLES = Path.of("..", "data", "malagasy", "samples");
    private static final Path OTHER = Path.of("..", "data", "polish", "samples");
    private static final Path GOLDEN = Path.of("src", "test", "resources", "golden", "language.tsv");

    @Test
    void everyAnswerMatchesTheGoldenFile() throws Exception {
        var classifier = ExampleLanguage.classifier();
        var docs = GoldenFile.documents(SAMPLES);
        var words = GoldenFile.words(docs.values(), 300);
        var actual = new LinkedHashMap<String, String>();
        for (var kind : List.of(MatcherKind.HAMMING, MatcherKind.RCONTIGUOUS)) {
            docs.forEach((name, text) ->
                    actual.put(GoldenFile.key("doc", kind.name(), name), GoldenFile.digest(classifier.classifyDocument(text, kind))));
            for (String w : words) {
                actual.put(GoldenFile.key("word", kind.name(), w), GoldenFile.digest(classifier.classify(w, kind)));
            }
        }
        GoldenFile.documents(OTHER).forEach((name, text) -> actual.put(GoldenFile.key("other", "HAMMING", name),
                GoldenFile.digest(classifier.classifyDocument(text, MatcherKind.HAMMING))));
        GoldenFile.check(GOLDEN, "LanguageGoldenTest: LanguageClassifier on examples/data/malagasy-mini (every optional stage on), "
                + docs.size() + " documents of data/malagasy/samples (+ data/polish/samples with HAMMING)\nand " + words.size()
                + " words (GoldenFile.EDGE_WORDS + 300 sampled), HAMMING and RCONTIGUOUS; digest = SHA-256/64 of the"
                + " canonical answer", actual);
    }
}
