package org.madatalk.nsa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Letter n-gram (Markov chain) candidate generator: the next character is drawn from the distribution seen after the
 * previous {@code order} characters in a corpus of words. Candidates are word-like, so detectors land where the
 * foreign words NSA must reject actually are (a uniformly random string almost never does).
 * <p>Sampling backs off to shorter contexts when a context was never seen, down to single letters. Words are start-
 * padded with '^' (never in the output) so word-initial letters are modelled too. The tables are immutable and all
 * randomness comes from the caller's {@link Random}, so one instance can serve concurrent trainings and seeded runs
 * are deterministic.
 */
public final class MarkovCandidateGenerator implements DetectorCandidateGenerator {

    private static final char START = '^';

    /**
     * Characters seen after a context, with cumulative counts for sampling. {@code guide} (for wide distributions)
     * jumps to the first index whose cumulative count can exceed the draw, so the linear search takes one or two
     * steps; the answer is the same index and the random sequence is unchanged.
     */
    private record Distribution(char[] chars, int[] cumulative, int[] guide, int shift) {
        private static final int LINEAR_MAX = 16;

        static Distribution of(char[] chars, int[] cumulative) {
            int n = cumulative.length;
            if (n <= LINEAR_MAX) return new Distribution(chars, cumulative, null, 0);
            int total = cumulative[n - 1];
            int shift = 31 - Integer.numberOfLeadingZeros(total / n);   // total >= n: every count is >= 1
            int[] guide = new int[((total - 1) >>> shift) + 1];
            for (int b = 0, i = 0; b < guide.length; b++) {
                int rMin = b << shift;
                while (cumulative[i] <= rMin) i++;
                guide[b] = i;
            }
            return new Distribution(chars, cumulative, guide, shift);
        }

        char sample(Random random) {
            int[] cum = cumulative;
            int r = random.nextInt(cum[cum.length - 1]);
            int i = guide == null ? 0 : guide[r >>> shift];
            while (cum[i] <= r) i++;
            return chars[i];
        }
    }

    /**
     * Contexts of one length k mapped to their distributions, keyed by the k characters packed 16 bits each into a
     * long (k &lt;= 3). Open addressing, load &lt;= 0.5: no String per generated character.
     */
    private static final class ContextTable {
        private final long[] keys;
        private final Distribution[] values;
        private final int mask;
        private final int size;

        ContextTable(Map<Long, Distribution> byKey) {
            int cap = Integer.highestOneBit(Math.max(1, byKey.size()) * 2 - 1) << 1;
            keys = new long[cap];
            values = new Distribution[cap];
            mask = cap - 1;
            size = byKey.size();
            for (var e : byKey.entrySet()) {
                long key = e.getKey();
                int i = slot(key);
                while (values[i] != null) i = (i + 1) & mask;
                keys[i] = key;
                values[i] = e.getValue();
            }
        }

        private int slot(long key) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32)) & mask;
        }

        Distribution get(long key) {
            for (int i = slot(key); ; i = (i + 1) & mask) {
                Distribution v = values[i];
                if (v == null || keys[i] == key) return v;
            }
        }
    }

    private final int order;
    private final int corpusWords;
    /** One table per context length 0..order; index k = contexts of length k. */
    private final ContextTable[] tables;

    private MarkovCandidateGenerator(int order, int corpusWords, ContextTable[] tables) {
        this.order = order;
        this.corpusWords = corpusWords;
        this.tables = tables;
    }

    /** The context's characters packed 16 bits each, first character highest — {@link ContextTable}'s key. */
    private static long contextKey(CharSequence context) {
        long key = 0;
        for (int i = 0; i < context.length(); i++) key = (key << 16) | context.charAt(i);
        return key;
    }

    /**
     * Builds the transition tables from a corpus of words.
     *
     * @param corpus words to learn letter statistics from; entries are
     *               lowercased, and entries containing non-letter characters
     *               (spaces, hyphens, digits) are skipped
     * @param order  context length: 1 = bigram model, 2 = trigram model
     */
    public static MarkovCandidateGenerator train(Collection<String> corpus, int order) {
        if (order < 1 || order > 3)
            throw new IllegalArgumentException("order must be in [1, 3], got " + order);

        // counts[k]: context of length k -> (next char -> count); TreeMap for
        // deterministic char order independent of corpus iteration order.
        List<Map<String, TreeMap<Character, Integer>>> counts = new ArrayList<>();
        for (int k = 0; k <= order; k++) counts.add(new HashMap<>());

        int used = 0;
        for (String raw : corpus) {
            if (raw == null || raw.isEmpty()) continue;
            String word = raw.toLowerCase(Locale.ROOT);
            if (!word.chars().allMatch(Character::isLetter)) continue;
            used++;
            String padded = String.valueOf(START).repeat(order) + word;
            for (int i = 0; i < word.length(); i++) {
                char next = padded.charAt(order + i);
                for (int k = 0; k <= order; k++) {
                    String context = padded.substring(order + i - k, order + i);
                    counts.get(k)
                          .computeIfAbsent(context, c -> new TreeMap<>())
                          .merge(next, 1, Integer::sum);
                }
            }
        }
        if (used == 0)
            throw new IllegalArgumentException("corpus contains no usable words");

        var tables = new ContextTable[order + 1];
        for (int k = 0; k <= order; k++) {
            var byContext = counts.get(k);
            Map<Long, Distribution> table = new HashMap<>(byContext.size() * 2);
            for (var e : byContext.entrySet()) {
                var dist = e.getValue();
                char[] chars = new char[dist.size()];
                int[] cumulative = new int[dist.size()];
                int i = 0, sum = 0;
                for (var ce : dist.entrySet()) {
                    chars[i] = ce.getKey();
                    sum += ce.getValue();
                    cumulative[i++] = sum;
                }
                table.put(contextKey(e.getKey()), Distribution.of(chars, cumulative));
            }
            tables[k] = new ContextTable(table);
        }
        return new MarkovCandidateGenerator(order, used, tables);
    }

    @Override
    public String next(int length, Random random) {
        char[] buf = new char[order + length];
        Arrays.fill(buf, 0, order, START);
        for (int pos = order; pos < buf.length; pos++) {
            buf[pos] = sampleNext(buf, pos, random);
        }
        return new String(buf, order, length);
    }

    /** The character at {@code pos}: the longest context ending before it that was seen, backing off to k = 0. */
    private char sampleNext(char[] generated, int pos, Random random) {
        for (int k = order; k >= 0; k--) {
            long key = 0;
            for (int j = pos - k; j < pos; j++) key = (key << 16) | generated[j];
            Distribution d = tables[k].get(key);
            if (d != null) return d.sample(random);
        }
        throw new IllegalStateException("unigram table is empty"); // impossible after train()
    }

    public int order()       { return order; }
    public int corpusWords() { return corpusWords; }
    /** Number of distinct full-order contexts learned (diagnostics). */
    public int contextCount() { return tables[order].size; }

    @Override
    public String name() {
        return "markov(order=" + order + ", corpus=" + corpusWords + " words)";
    }
}
