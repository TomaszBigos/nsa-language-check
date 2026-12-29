package org.madatalk.nsa.pipeline;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Golden-file check for the classifiers' output: every answer of a fixed input set
 * is reduced to a canonical text without timing fields, hashed, and compared with a file in the repository.
 * Until then the chain of stages was checked only by the external Python gates, outside
 * {@code mvn test}; the classifiers had 15–20% line coverage from unit tests.
 *
 * <p>A deliberate behaviour change: measure it with the gates first, then regenerate the file with
 * {@code -Dgolden.update=true} and commit it together with the change — the diff of the file shows which
 * inputs moved. Shared with the pipelines' tests as {@code nsa-core:test-jar}.
 */
public final class GoldenFile {

    /** Fields that differ between two runs of the same input. */
    public static final Set<String> TIMING = Set.of("latencyMs", "stageMicros");

    /**
     * Single words at the edges of the word API — the edge words of the equivalence gate (whitespace and
     * zero-width characters around and inside a word, Cyrillic and Greek look-alikes, case and locale traps,
     * leetspeak and brand ties) plus the exact-brand case ({@code mObywatel}).
     */
    public static final List<String> EDGE_WORDS = List.of(
            "", " ", "omby", " omby", "omby ", "\tomby\t", " omby", "omby ", " omby", " omby",
            "\u0001omby", "omby\u0001", "　omby", "​omby", "om​by", "OMBY", "Omby", "oMBY",
            "ömby", "оmbу", "аmin", "amin", "ary", "аry", "te1ma", "telrna", "telma",
            "g00gle", "mv0la", "jiram4", "İstanbul", "ISTANBUL", "straße", "STRASSE", "ß",
            "ǅemal", "ΣΊΣΥΦΟΣ", "σίσυφος",
            "ﬁle", "𝔘𝔫", "a".repeat(60), "zz", "xyz", "qqqqqqqq", "fanjakana", "panjakana",
            "noraisina", "natsangana", "asan", "olom", "konstytucja", "Rzeczpospolita", "źdźbło",
            "ŻÓŁW", "zażółć", "szczebrzeszyn", "123", "a1", "1a", "x86_64",
            "ﾌﾙ", "ｆｕｌｌ", "kocham", "Kocham", "KOCHAM",
            "netta", "poczte", "n3tta", "nеtta", "bnamadagascar", "semmadagascar", "mobywatel", "mObywatel");

    private static final java.util.regex.Pattern WORD =
            java.util.regex.Pattern.compile("[^\\W_]\\w*", java.util.regex.Pattern.UNICODE_CHARACTER_CLASS);

    private GoldenFile() {
    }

    /**
     * Every {@code *.txt} of {@code dir} by file name, sorted, with CRLF read as LF (some samples are CRLF), so the
     * answers do not depend on how git checked the files out.
     */
    public static LinkedHashMap<String, String> documents(Path dir) throws IOException {
        var out = new LinkedHashMap<String, String>();
        try (var files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.getFileName().toString().endsWith(".txt")).sorted().toList()) {
                out.put(p.getFileName().toString(), Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n"));
            }
        }
        return out;
    }

    /** {@link #EDGE_WORDS} plus {@code n} distinct words of the texts, chosen by SHA-1 order (like). */
    public static List<String> words(Collection<String> texts, int n) {
        var distinct = new java.util.HashSet<String>();
        for (String t : texts) {
            var m = WORD.matcher(t);
            while (m.find()) distinct.add(m.group());
        }
        var bySha = new java.util.TreeMap<String, String>();
        for (String w : distinct) {
            if (!EDGE_WORDS.contains(w)) bySha.put(sha1(w), w);
        }
        var out = new ArrayList<>(EDGE_WORDS);
        bySha.values().stream().limit(n).forEach(out::add);
        return out;
    }

    private static String sha1(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Records component by component (in declaration order, {@code skip} left out), maps and collections in
     * their own iteration order, doubles by {@link Double#toString}. A map whose order varied between runs
     * would show up here as a failing golden test — on purpose ({@code Set.of}/{@code Map.of} iterate in a
     * different order at every start).
     */
    public static String canonical(Object value, Set<String> skip) {
        var sb = new StringBuilder();
        append(sb, value, skip);
        return sb.toString();
    }

    private static void append(StringBuilder sb, Object value, Set<String> skip) {
        switch (value) {
            case null -> sb.append("null");
            case Record r -> {
                sb.append(r.getClass().getSimpleName()).append('[');
                boolean first = true;
                for (RecordComponent c : r.getClass().getRecordComponents()) {
                    if (skip.contains(c.getName())) continue;
                    if (!first) sb.append(',');
                    first = false;
                    sb.append(c.getName()).append('=');
                    append(sb, component(r, c), skip);
                }
                sb.append(']');
            }
            case Map<?, ?> m -> {
                sb.append('{');
                boolean first = true;
                for (var e : m.entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    append(sb, e.getKey(), skip);
                    sb.append('=');
                    append(sb, e.getValue(), skip);
                }
                sb.append('}');
            }
            case Collection<?> c -> {
                sb.append('[');
                boolean first = true;
                for (Object o : c) {
                    if (!first) sb.append(',');
                    first = false;
                    append(sb, o, skip);
                }
                sb.append(']');
            }
            case String s -> sb.append('"').append(s.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            case Enum<?> e -> sb.append(e.name());
            default -> sb.append(value);
        }
    }

    private static Object component(Record r, RecordComponent c) {
        try {
            var accessor = c.getAccessor();
            accessor.setAccessible(true);
            return accessor.invoke(r);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot read " + r.getClass().getSimpleName() + "." + c.getName(), e);
        }
    }

    /** First 16 hex digits (64 bits) of SHA-256 of the canonical text. */
    public static String digest(Object value) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest(canonical(value, TIMING).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A key safe for one TSV field: control and invisible characters as {@code \\uXXXX}. */
    public static String key(String... parts) {
        var sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('|');
            for (char ch : parts[i].toCharArray()) {
                if (ch < 0x20 || ch == 0x7f || Character.getType(ch) == Character.FORMAT || ch == '|'
                        || Character.isWhitespace(ch) || Character.isSpaceChar(ch)) {
                    sb.append(String.format("\\u%04x", (int) ch));
                } else {
                    sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    /**
     * Compares {@code actual} (key → digest, in a fixed order) with the file. With {@code -Dgolden.update=true}
     * it rewrites the file instead (and still passes).
     */
    public static void check(Path file, String header, LinkedHashMap<String, String> actual) throws IOException {
        if (Boolean.getBoolean("golden.update")) {
            var lines = new ArrayList<String>();
            for (String h : header.split("\n")) lines.add("# " + h);
            actual.forEach((k, v) -> lines.add(k + "\t" + v));
            Files.createDirectories(file.getParent());
            Files.write(file, lines, StandardCharsets.UTF_8);
            return;
        }
        if (!Files.isRegularFile(file)) {
            fail(file + " missing — generate it with -Dgolden.update=true");
        }
        var expected = new LinkedHashMap<String, String>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            int tab = line.indexOf('\t');
            expected.put(line.substring(0, tab), line.substring(tab + 1));
        }
        List<String> diffs = new ArrayList<>();
        actual.forEach((k, v) -> {
            String e = expected.get(k);
            if (e == null) diffs.add("new:     " + k);
            else if (!e.equals(v)) diffs.add("changed: " + k);
        });
        expected.keySet().stream().filter(k -> !actual.containsKey(k)).forEach(k -> diffs.add("gone:    " + k));
        if (!diffs.isEmpty()) {
            fail(diffs.size() + " of " + actual.size() + " answers differ from " + file
                    + " (a deliberate change: measure it with the gates, then -Dgolden.update=true):\n  "
                    + String.join("\n  ", diffs.subList(0, Math.min(30, diffs.size())))
                    + (diffs.size() > 30 ? "\n  ..." : ""));
        }
    }
}
