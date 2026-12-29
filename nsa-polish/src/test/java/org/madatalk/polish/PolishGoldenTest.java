package org.madatalk.polish;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.nsa.pipeline.GoldenFile;

/**
 * Golden test of the whole Polish chain: the production classifier over every sample of
 * {@code data/polish/samples} (documents, both matchers), every Malagasy sample (HAMMING) and over
 * {@link GoldenFile#words} (word API), compared
 * answer by answer with {@code src/test/resources/golden/polish.tsv}. Regenerate after a measured, deliberate
 * change with {@code mvn -pl nsa-polish test -Dtest=PolishGoldenTest -Dgolden.update=true}.
 */
class PolishGoldenTest {

    private static final Path SAMPLES = Path.of("..", "data", "polish", "samples");
    /** The other language through this pipeline (cross-language reading), HAMMING only. */
    private static final Path OTHER = Path.of("..", "data", "malagasy", "samples");
    private static final Path GOLDEN = Path.of("src", "test", "resources", "golden", "polish.tsv");

    @Test
    void everyAnswerMatchesTheGoldenFile() throws Exception {
        var classifier = PolishClassifier.create();
        var docs = GoldenFile.documents(SAMPLES);
        var words = GoldenFile.words(docs.values(), 300);
        var actual = new LinkedHashMap<String, String>();
        for (var kind : List.of(MatcherKind.HAMMING, MatcherKind.RCONTIGUOUS)) {
            // every document in both matchers: RCONTIGUOUS on the long originals (`oryginal_*`, 361k words) cost ~25 s
            // before the pool index and was left out until then
            docs.forEach((name, text) -> actual.put(GoldenFile.key("doc", kind.name(), name),
                    GoldenFile.digest(classifier.classifyDocument(text, kind))));
            for (String w : words) {
                actual.put(GoldenFile.key("word", kind.name(), w), GoldenFile.digest(classifier.classify(w, kind)));
            }
        }
        // e.g. the Malagasy FOREIGN_DEMOTE stage only acts on Polish-dominated text: none of the Malagasy samples
        // moved when its max-len changed 2 -> 3 (control run)
        GoldenFile.documents(OTHER).forEach((name, text) -> actual.put(GoldenFile.key("other", "HAMMING", name),
                GoldenFile.digest(classifier.classifyDocument(text, MatcherKind.HAMMING))));
        GoldenFile.check(GOLDEN, "PolishGoldenTest: PolishClassifier.create() (production config), "
                + docs.size() + " documents of data/polish/samples (+ data/malagasy/samples with HAMMING)\nand " + words.size()
                + " words (GoldenFile.EDGE_WORDS + 300 sampled), HAMMING and RCONTIGUOUS\ndigest = SHA-256/64 of the answer"
                + " without latencyMs/stageMicros", actual);
    }
}
