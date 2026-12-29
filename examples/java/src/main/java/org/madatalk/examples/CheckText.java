package org.madatalk.examples;

import org.madatalk.malagasy.MalagasyClassifier;
import org.madatalk.malagasy.model.MalagasyDocumentReport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.polish.PolishClassifier;
import org.madatalk.polish.model.DocumentReport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Checks a Polish or Malagasy text and prints the verdict and what does not belong.
 *
 * <pre>
 * mvn -q install -DskipTests              (once, from the library root)
 * java -jar examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar pl letter.txt
 * </pre>
 * Without a file the text comes from standard input. The first run of a language trains its detectors (tens of
 * seconds) and keeps them in {@code <java.io.tmpdir>/nsa}; later runs read them.
 */
public final class CheckText {

    private static PolishClassifier polish;
    private static MalagasyClassifier malagasy;

    private CheckText() {
    }

    /** One classifier per language and process: creating one loads the data and the detectors. */
    static synchronized PolishClassifier polish() {
        if (polish == null) polish = PolishClassifier.create();
        return polish;
    }

    static synchronized MalagasyClassifier malagasy() {
        if (malagasy == null) malagasy = MalagasyClassifier.create();
        return malagasy;
    }

    /** The report of {@code text} in {@code language} ({@code pl} or {@code mg}) as lines of text. */
    public static String run(String language, String text) {
        return switch (language) {
            case "pl", "polish" -> describe(polish().classifyDocument(text, MatcherKind.HAMMING));
            case "mg", "malagasy" -> describe(malagasy().classifyDocument(text, MatcherKind.HAMMING));
            default -> throw new IllegalArgumentException("pl or mg, not " + language);
        };
    }

    static String describe(DocumentReport r) {
        var out = new StringBuilder(String.format(Locale.ROOT, "%s, %.0f%% Polish, %d words%n",
                r.aggregateVerdictGated(), r.polishRatio() * 100, r.totalWords()));
        for (var m : r.patternInjections()) {
            out.append("injection phrase at char ").append(m.charIndex()).append(": ").append(m.matchedText()).append('\n');
        }
        r.suspectedInjectionsGated().forEach(s -> out.append("suspicious run: ").append(String.join(" ", s.tokens())).append('\n'));
        r.minorityLanguageSpans().forEach(s -> out.append("other language: ").append(String.join(" ", s.tokens())).append('\n'));
        r.scriptSwitchSpans().forEach(s -> out.append("other script: ").append(String.join(" ", s.tokens())).append('\n'));
        for (var f : r.flagged()) {
            switch (f.verdict()) {
                case BRAND_TYPOSQUAT, HOMOGLYPH -> out.append(f.verdict()).append(": ").append(f.token()).append('\n');
                default -> { }
            }
        }
        return out.toString();
    }

    static String describe(MalagasyDocumentReport r) {
        var out = new StringBuilder(String.format(Locale.ROOT, "%s, %.0f%% Malagasy, %d words%n",
                r.aggregateVerdictGated(), r.malagasyRatio() * 100, r.totalWords()));
        for (var m : r.patternInjections()) {
            out.append("pattern ").append(m.pattern()).append(" at char ").append(m.start()).append(": ").append(m.text()).append('\n');
        }
        r.suspectedInjectionsGated().forEach(s -> out.append("suspicious run: ").append(String.join(" ", s.tokens())).append('\n'));
        r.minorityLanguageSpans().forEach(s -> out.append("other language: ").append(String.join(" ", s.tokens())).append('\n'));
        r.scriptSwitchSpans().forEach(s -> out.append("other script: ").append(String.join(" ", s.tokens())).append('\n'));
        for (var f : r.flagged()) {
            switch (f.verdict()) {
                case BRAND_TYPOSQUAT, HOMOGLYPH -> out.append(f.verdict()).append(": ").append(f.token()).append('\n');
                default -> { }
            }
        }
        return out.toString();
    }

    public static void main(String[] args) throws IOException {
        String language = args.length > 0 ? args[0] : "pl";
        String text = args.length > 1 ? Files.readString(Path.of(args[1]), StandardCharsets.UTF_8)
                : new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        System.out.print(run(language, text));
    }
}
