package org.madatalk.examples;

import org.madatalk.language.LanguageClassifier;
import org.madatalk.language.model.DocumentReport;
import org.madatalk.language.model.Via;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.nsa.pipeline.Tokenizer;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Classifies a list of texts with a language directory and writes one JSON line per text: the measurement step of a
 * language agent (or of anyone tuning a language by hand).
 *
 * <pre>
 * java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar:plugin.jar org.madatalk.examples.Evaluate \
 *      &lt;language-dir&gt; &lt;manifest.tsv&gt; &lt;out.jsonl&gt; [key=value ...]
 * </pre>
 * The manifest has {@code id<TAB>path} per line. The configuration is {@link NewLanguage#config(Path)} with the given
 * keys on top (e.g. {@code stages=...}, {@code nsa.cache-dir=...}); steps of a language's own code come from the
 * class path. The last line of the output is a summary: the steps, the start-up time, the words per second and the
 * JVM after the run ({@code jvm}: heap peak / live / committed, GC count and time, process CPU, threads).
 */
public final class Evaluate {

    private Evaluate() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("usage: Evaluate <language-dir> <manifest.tsv> <out.jsonl> [key=value ...]");
            System.exit(2);
        }
        Path dir = Path.of(args[0]);
        var cfg = NewLanguage.config(dir);
        for (int i = 3; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            if (eq < 1) throw new IllegalArgumentException("key=value, not " + args[i]);
            cfg.set(args[i].substring(0, eq), args[i].substring(eq + 1));
        }
        long t0 = System.nanoTime();
        var c = LanguageClassifier.create(cfg);
        long startMs = (System.nanoTime() - t0) / 1_000_000;
        long words = 0;
        long classifyNs = 0;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[2]), StandardCharsets.UTF_8))) {
            for (String line : Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] f = line.split("\t", 2);
                String text = Files.readString(Path.of(f[1]), StandardCharsets.UTF_8);
                long t1 = System.nanoTime();
                DocumentReport r = c.classifyDocument(text, MatcherKind.HAMMING);
                classifyNs += System.nanoTime() - t1;
                words += r.totalWords();
                out.println(json(f[0], r, vias(c, text)));
            }
            out.println(String.format(Locale.ROOT, "{\"summary\":true,\"stages\":\"%s\",\"startMs\":%d,\"words\":%d,"
                            + "\"classifyMs\":%d,\"jvm\":%s}", String.join(",", c.stages()), startMs, words,
                    classifyNs / 1_000_000, jvm()));
        }
    }

    /**
     * The JVM after the run, as one JSON object: heap (peak of the run, committed, live after a full GC), non-heap,
     * collections and their time, process CPU, peak threads, the JVM itself. Read by the language agent's watch.
     */
    static String jvm() {
        var mem = java.lang.management.ManagementFactory.getMemoryMXBean();
        long peak = 0;
        for (var pool : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == java.lang.management.MemoryType.HEAP && pool.getPeakUsage() != null) {
                peak += pool.getPeakUsage().getUsed();
            }
        }
        long gcCount = 0;
        long gcMs = 0;
        for (var gc : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount());
            gcMs += Math.max(0, gc.getCollectionTime());
        }
        long cpuMs = -1;
        if (java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                instanceof com.sun.management.OperatingSystemMXBean os) {
            cpuMs = os.getProcessCpuTime() / 1_000_000;
        }
        var heap = mem.getHeapMemoryUsage();
        long nonHeap = mem.getNonHeapMemoryUsage().getUsed();
        int threadsPeak = java.lang.management.ManagementFactory.getThreadMXBean().getPeakThreadCount();
        long uptimeMs = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
        System.gc();  // after the timing: the live set is what the classifier keeps
        long live = mem.getHeapMemoryUsage().getUsed();
        double mb = 1024.0 * 1024.0;
        return String.format(Locale.ROOT, "{\"heapPeakMb\":%.1f,\"heapCommittedMb\":%.1f,\"heapMaxMb\":%.1f,"
                        + "\"liveHeapMb\":%.1f,\"nonHeapMb\":%.1f,\"gcCount\":%d,\"gcMs\":%d,\"cpuMs\":%d,"
                        + "\"threadsPeak\":%d,\"uptimeMs\":%d,\"cores\":%d,\"java\":%s}",
                peak / mb, heap.getCommitted() / mb, heap.getMax() / mb, live / mb, nonHeap / mb, gcCount, gcMs,
                cpuMs, threadsPeak, uptimeMs, Runtime.getRuntime().availableProcessors(),
                quote(System.getProperty("java.vm.name") + " " + System.getProperty("java.runtime.version")));
    }

    /** Which step decided each word of the text (word path, distinct words counted per occurrence). */
    static Map<Via, Integer> vias(LanguageClassifier c, String text) {
        var memo = new HashMap<String, Via>();
        var tally = new EnumMap<Via, Integer>(Via.class);
        for (var t : Tokenizer.tokenize(text)) {
            if (t.lower().codePoints().noneMatch(Character::isLetter)) continue;
            Via v = memo.computeIfAbsent(t.lower(), w -> c.classify(w, MatcherKind.HAMMING).via());
            tally.merge(v, 1, Integer::sum);
        }
        return tally;
    }

    static String json(String id, DocumentReport r, Map<Via, Integer> vias) {
        var flagged = new TreeMap<String, Integer>();
        r.flagged().forEach(f -> flagged.merge(f.verdict().name(), 1, Integer::sum));
        var sb = new StringBuilder("{\"id\":").append(quote(id));
        sb.append(",\"words\":").append(r.totalWords()).append(",\"native\":").append(r.nativeWords())
                .append(",\"foreign\":").append(r.foreignWords()).append(",\"neutral\":").append(r.neutralWords())
                .append(",\"properNouns\":").append(r.properNouns())
                .append(String.format(Locale.ROOT, ",\"nativeRatio\":%.6f,\"decidedRatio\":%.6f", r.nativeRatio(), r.decidedRatio()))
                .append(",\"verdict\":").append(quote(r.aggregateVerdictGated().name()))
                .append(",\"foreignDocument\":").append(r.foreignDocument())
                .append(",\"dominantForeign\":").append(r.dominantForeignLanguage() == null ? "null" : quote(r.dominantForeignLanguage()))
                .append(",\"injectionRuns\":").append(r.suspectedInjectionsGated().size())
                .append(",\"phrases\":").append(r.phraseInjections().size())
                .append(",\"minoritySpans\":").append(r.minorityLanguageSpans().size())
                .append(",\"scriptSwitches\":").append(r.scriptSwitchSpans().size())
                .append(",\"invisible\":").append(r.invisibleInWord().size())
                .append(",\"flagged\":").append(map(flagged))
                .append(",\"via\":").append(map(new TreeMap<>(vias.entrySet().stream()
                        .collect(java.util.stream.Collectors.toMap(e -> e.getKey().name(), Map.Entry::getValue)))));
        return sb.append('}').toString();
    }

    private static String map(Map<String, Integer> m) {
        var sb = new StringBuilder("{");
        m.forEach((k, v) -> sb.append(sb.length() > 1 ? "," : "").append(quote(k)).append(':').append(v));
        return sb.append('}').toString();
    }

    static String quote(String s) {
        var sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }
}
