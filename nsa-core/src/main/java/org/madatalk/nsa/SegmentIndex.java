package org.madatalk.nsa;

/**
 * Candidates for an edit-distance search by the pigeonhole principle (Pass-Join, Li et al., VLDB 2011). A word within
 * {@code k} edits of an entry, with the entry cut into {@code k+1} segments, contains at least one segment no edit
 * touched, shifted by at most {@code k}. So an index (entry length, segment number, segment text) → positions gives
 * every entry that can be within {@code k}; the caller still checks each candidate, so a hash collision only adds a
 * candidate, never an answer. Entries shorter than {@code k+1} have no segments and are always candidates.
 *
 * <p>On the Polish data this offers a few hundred candidates instead of a band of ~11 000 words.
 */
final class SegmentIndex {

    /** Largest distance served (more segments get short and their posting lists long). */
    static final int MAX_K = 3;

    private static final int PRESENT_LOG = 20;

    private final int k;
    private final int[] lengthStart;       // shared with the TypoIndex
    private final long[] keys;             // open addressing, 0 = empty
    private final int[] start;             // postings of slot s = postings[start[s] .. start[s + 1])
    private final int[] postings;          // positions, ascending within a slot
    private final long[] postingMasks;     // letter mask of each posting's entry, so most candidates fail early
    private final long[] masks;            // letter mask of every position, for entries without segments
    /** One bit per top-20-bit prefix of every key: a clear bit means no slot, without probing the table. */
    private final long[] present;

    /** Per-thread working memory of {@link #candidates}: a de-duplication stamp per position and the output. */
    static final class Scratch {
        int[] stamp = new int[0];
        int[] buf = new int[64];
        int epoch;
    }

    private SegmentIndex(int k, int[] lengthStart, long[] keys, int[] start, int[] postings, long[] postingMasks,
                         long[] masks, long[] present) {
        this.k = k;
        this.lengthStart = lengthStart;
        this.keys = keys;
        this.start = start;
        this.postings = postings;
        this.postingMasks = postingMasks;
        this.masks = masks;
        this.present = present;
    }

    /** Start of segment {@code i} of a length-{@code len} entry: k+1 parts, the longer ones last. */
    static int segStart(int len, int k, int i) {
        int base = len / (k + 1), shortOnes = k + 1 - len % (k + 1);
        return i <= shortOnes ? i * base : shortOnes * base + (i - shortOnes) * (base + 1);
    }

    static int segLength(int len, int k, int i) {
        return len / (k + 1) + (i >= k + 1 - len % (k + 1) ? 1 : 0);
    }

    private static long key(int len, int seg, String s, int off, int n) {
        long h = 0x9E3779B97F4A7C15L * (len * 8L + seg + 1);
        for (int j = 0; j < n; j++) h = (h ^ s.charAt(off + j)) * 0x100000001B3L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h == 0 ? 1 : h;
    }

    private static int slot(long[] keys, long key) {
        int m = keys.length - 1, i = (int) key & m;
        while (keys[i] != 0 && keys[i] != key) i = (i + 1) & m;
        return i;
    }

    static SegmentIndex build(TypoIndex idx, int k) {
        String[] words = idx.words;
        int n = words.length, total = 0;
        for (String w : words) if (w.length() >= k + 1) total += k + 1;
        int cap = Integer.highestOneBit(Math.max(4, total * 2) - 1) << 1;
        long[] keys = new long[cap];
        long[] present = new long[(1 << PRESENT_LOG) / 64];
        int[] start = new int[cap + 1];
        int[] slotOf = new int[total];
        int t = 0;
        for (int p = 0; p < n; p++) {
            String w = words[p];
            int len = w.length();
            if (len < k + 1) continue;
            for (int i = 0; i <= k; i++) {
                long key = key(len, i, w, segStart(len, k, i), segLength(len, k, i));
                int sl = slot(keys, key);
                keys[sl] = key;
                int bit = (int) (key >>> (64 - PRESENT_LOG));
                present[bit >>> 6] |= 1L << (bit & 63);
                start[sl + 1]++;
                slotOf[t++] = sl;
            }
        }
        for (int sl = 0; sl < cap; sl++) start[sl + 1] += start[sl];
        int[] fill = java.util.Arrays.copyOf(start, cap);
        int[] postings = new int[total];
        long[] postingMasks = new long[total];
        long[] masks = idx.masks;
        t = 0;
        for (int p = 0; p < n; p++) {                  // p ascending -> each posting list ascending
            if (words[p].length() < k + 1) continue;
            for (int i = 0; i <= k; i++) {
                int at = fill[slotOf[t++]]++;
                postings[at] = p;
                postingMasks[at] = masks[p];
            }
        }
        return new SegmentIndex(k, idx.lengthStart, keys, start, postings, postingMasks, masks, present);
    }

    /**
     * The distinct positions of the length band of {@code w} that may be within k, into {@code sc.buf} (returns their
     * number); only those whose letter mask differs from {@code qm} in at most 2k bits.
     */
    int candidates(String w, long qm, Scratch sc) {
        int m = w.length();
        int maxBits = 2 * k;
        int n = lengthStart[lengthStart.length - 1];
        if (sc.stamp.length < n) {
            sc.stamp = new int[n];
            sc.epoch = 0;
        }
        if (++sc.epoch == 0) {
            java.util.Arrays.fill(sc.stamp, 0);
            sc.epoch = 1;
        }
        int[] stamp = sc.stamp;
        int epoch = sc.epoch, c = 0;
        int maxLen = lengthStart.length - 2;
        for (int len = Math.max(0, m - k); len <= Math.min(maxLen, m + k); len++) {
            int a = lengthStart[len], b = lengthStart[len + 1];
            if (a >= b) continue;
            if (len < k + 1) {                         // no segments: every entry is a candidate
                for (int p = a; p < b; p++) {
                    if (Long.bitCount(qm ^ masks[p]) > maxBits || stamp[p] == epoch) continue;
                    stamp[p] = epoch;
                    c = add(sc, c, p);
                }
                continue;
            }
            int delta = m - len;
            for (int i = 0; i <= k; i++) {
                int st = segStart(len, k, i), ln = segLength(len, k, i);
                // Take the smallest i whose segments 0..i carry at most i of the edits: segment i then carries none,
                // exactly i edits lie before it and at most k - i after it, which narrows where it can occur.
                int lo = Math.max(Math.max(0, st - i), st + delta - (k - i));
                int hi = Math.min(Math.min(m - ln, st + i), st + delta + (k - i));
                for (int off = lo; off <= hi; off++) {
                    long key = key(len, i, w, off, ln);
                    int bit = (int) (key >>> (64 - PRESENT_LOG));
                    if ((present[bit >>> 6] & (1L << (bit & 63))) == 0) continue;
                    int sl = slot(keys, key);
                    if (keys[sl] == 0) continue;
                    for (int j = start[sl], e = start[sl + 1]; j < e; j++) {
                        if (Long.bitCount(qm ^ postingMasks[j]) > maxBits) continue;
                        int p = postings[j];
                        if (stamp[p] == epoch) continue;
                        stamp[p] = epoch;
                        c = add(sc, c, p);
                    }
                }
            }
        }
        return c;
    }

    private static int add(Scratch sc, int c, int p) {
        if (c == sc.buf.length) sc.buf = java.util.Arrays.copyOf(sc.buf, c * 2);
        sc.buf[c] = p;
        return c + 1;
    }
}
