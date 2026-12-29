package org.madatalk.examples;

import org.madatalk.language.LanguageClassifier;
import org.madatalk.nsa.pipeline.MatcherKind;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One word per line in, {@code word<TAB>verdict<TAB>via<TAB>related} per line out: the error analysis of a language
 * (which own words are not recognised, which neighbour words pass as native, and which step decided).
 *
 * <pre>
 * java -cp ... org.madatalk.examples.ClassifyWords &lt;language-dir&gt; &lt;words.txt&gt; &lt;out.tsv&gt; [key=value ...]
 * </pre>
 */
public final class ClassifyWords {

    private ClassifyWords() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("usage: ClassifyWords <language-dir> <words.txt> <out.tsv> [key=value ...]");
            System.exit(2);
        }
        var cfg = NewLanguage.config(Path.of(args[0]));
        for (int i = 3; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            cfg.set(args[i].substring(0, eq), args[i].substring(eq + 1));
        }
        var c = LanguageClassifier.create(cfg);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[2]), StandardCharsets.UTF_8))) {
            for (String w : Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8)) {
                if (w.isBlank()) continue;
                var r = c.classify(w.strip(), MatcherKind.HAMMING);
                out.println(r.word() + "\t" + r.verdict() + "\t" + r.via() + "\t" + (r.related() == null ? "" : r.related()));
            }
        }
    }
}
