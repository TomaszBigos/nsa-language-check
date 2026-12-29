package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** {@link LetterRuns} == the regex both pipelines tokenized with, token for token. */
class LetterRunsTest {

    private static final Pattern REFERENCE =
            Pattern.compile("[\\p{L}\\d]*\\p{L}[\\p{L}\\d]*", Pattern.UNICODE_CHARACTER_CLASS);

    private static List<String> viaRegex(String text) {
        var out = new ArrayList<String>();
        var m = REFERENCE.matcher(text);
        while (m.find()) out.add(m.start() + ":" + m.end() + ":" + m.group());
        return out;
    }

    private static List<String> viaScanner(String text) {
        var out = new ArrayList<String>();
        var m = new LetterRuns(text);
        while (m.find()) out.add(m.start() + ":" + m.end() + ":" + m.group());
        return out;
    }

    @Test
    void sameTokensOnEveryRealText() throws IOException {
        int texts = 0;
        long tokens = 0;
        for (String dir : List.of("../data/polish/samples", "../data/malagasy/samples", "../data/polish/articles/corpus",
                "../data/malagasy/corpus_legal", "../data/malagasy/corpus_letters", "../data/constitutions/text")) {
            if (!Files.isDirectory(Path.of(dir))) continue;   // corpora outside the library repository (lib-release)
            try (Stream<Path> files = Files.walk(Path.of(dir))) {
                for (var f : files.filter(p -> p.toString().endsWith(".txt")).sorted().toList()) {
                    String t = Files.readString(f);
                    var expected = viaRegex(t);
                    assertEquals(expected, viaScanner(t), f.toString());
                    texts++;
                    tokens += expected.size();
                }
            }
        }
        // full project: > 2 M tokens; the library repository has no legal corpus / constitutions (~0.55 M)
        long minTokens = Files.isDirectory(Path.of("../data/malagasy/corpus_legal")) ? 2_000_000 : 500_000;
        assertTrue(texts > 1500 && tokens > minTokens, "too little text compared: " + texts + " / " + tokens);
    }

    @Test
    void sameTokensOnTheCharactersWhereTheyCouldDiffer() {
        // letters of every width (incl. supplementary 𐐀 and a lone surrogate), Nd digits of other scripts,
        // other numbers (², Ⅻ, ½ — No/Nl, not \d), combining marks, invisible characters, punctuation.
        String[] alphabet = {"a", "Z", "ą", "Ł", "ё", "Ж", "α", "Σ", "ς", "ı", "İ", "ß", "中", "ア", "𐐀", "𝐀",
                "1", "0", "٣", "३", "²", "Ⅻ", "½", "́", "ل", "​", "﻿", "\uD800", "\uDC00",
                " ", "\t", "\n", ".", "-", "_", "'", "’", "@", "/", "$"};
        var rnd = new java.util.Random(2102026L);
        for (int n = 0; n < 200_000; n++) {
            var sb = new StringBuilder();
            for (int k = rnd.nextInt(14); k > 0; k--) sb.append(alphabet[rnd.nextInt(alphabet.length)]);
            String t = sb.toString();
            assertEquals(viaRegex(t), viaScanner(t), () -> t.codePoints()
                    .mapToObj(c -> String.format("U+%04X", c)).toList().toString());
        }
    }

    @Test
    void digitOnlyRunsAreNotTokens() {
        assertEquals(List.of("0:6:123abc", "13:15:x2"), viaScanner("123abc 2024, x2"));
    }
}
