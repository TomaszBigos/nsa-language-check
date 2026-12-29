package org.madatalk.examples;

import org.madatalk.language.LanguageClassifier;
import org.madatalk.malagasy.MalagasyClassifier;
import org.madatalk.malagasy.MalagasyConfig;
import org.madatalk.polish.PolishClassifier;
import org.madatalk.polish.PolishConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Makes the detectors of a language ahead of time, into a directory that can be shipped with an application
 * (a container image, a deployment archive) so that its first start reads them instead of training.
 *
 * <pre>
 * java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar org.madatalk.examples.TrainDetectors detectors pl
 * java -cp ... org.madatalk.examples.TrainDetectors detectors mg
 * java -cp ... org.madatalk.examples.TrainDetectors detectors examples/data/malagasy-mini   (any language directory)
 * </pre>
 *
 * <p>The recipe is the library itself: the detectors of a category are random strings that match no word of the
 * category's word list ({@code words/<category>.csv}; the bundled languages: their data jars), drawn from a letter
 * Markov model of {@code foreign_words.txt} with a fixed seed ({@code seed}, 42). The same inputs give the same
 * detectors byte for byte, on any machine. One file per category and matcher; its name carries the language,
 * the category, the matcher parameters, the number of detectors, the seed and a hash of the generator corpus and
 * of the word list, so a file made from other data or parameters is never read: the classifier trains that
 * category again instead.
 *
 * <p>Use them with {@code nsa.cache-dir} = this directory (the same key for every pipeline). One directory can
 * hold the detectors of several languages.
 */
public final class TrainDetectors {

    private TrainDetectors() {
    }

    /** Makes (or, when they are already there, reads) the detectors of {@code language} in {@code out}. */
    public static String run(Path out, String language) {
        long before = count(out)[0];
        long t0 = System.nanoTime();
        String name = switch (language) {
            case "pl", "polish" -> {
                PolishClassifier.create(PolishConfig.defaults().set("nsa.cache-dir", out.toString()));
                yield "polish";
            }
            case "mg", "malagasy" -> {
                MalagasyClassifier.create(MalagasyConfig.defaults().set("nsa.cache-dir", out.toString()));
                yield "malagasy";
            }
            default -> {
                Path dir = Path.of(language);
                if (!Files.isDirectory(dir)) {
                    throw new IllegalArgumentException("pl, mg or a language directory, not " + language);
                }
                var cfg = NewLanguage.config(dir).set("nsa.cache-dir", out.toString());
                yield LanguageClassifier.create(cfg).language().key();
            }
        };
        long ms = (System.nanoTime() - t0) / 1_000_000;
        long[] after = count(out);
        return String.format(Locale.ROOT, "%s: %d new detector files (%d in %s, %.1f MB) in %.1f s%n", name,
                after[0] - before, after[0], out, after[1] / 1e6, ms / 1000.0);
    }

    /** Files and bytes of the detector files in {@code dir}. */
    static long[] count(Path dir) {
        if (!Files.isDirectory(dir)) return new long[] {0, 0};
        try (Stream<Path> s = Files.list(dir)) {
            long[] n = {0, 0};
            s.filter(p -> p.toString().endsWith(".cache")).forEach(p -> {
                n[0]++;
                try {
                    n[1] += Files.size(p);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            return n;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: TrainDetectors <output-dir> pl|mg|<language-dir>...");
            System.exit(2);
        }
        Path out = Path.of(args[0]);
        for (int i = 1; i < args.length; i++) System.out.print(run(out, args[i]));
    }
}
