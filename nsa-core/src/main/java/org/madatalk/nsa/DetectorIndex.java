package org.madatalk.nsa;

import java.util.Arrays;

/**
 * Inverted index over one packed detector set that answers only "does ANY detector match this word?". A word that
 * fits a category matches no detector, and a linear scan can only prove that by comparing it with all of them.
 * <ul>
 *   <li><b>r-contiguous</b>: a detector matches iff it shares an r-long window with the word, so the sorted set of
 *       all detector windows answers with one binary search per word window.</li>
 *   <li><b>Hamming</b>: a detector matches iff enough of the first positions are equal, so a list of detectors per
 *       (position, code) lets the word count hits per detector, stopping when one reaches its requirement.</li>
 *   <li><b>Pairs</b>: for the production {@code hamming(4,6)} a word longer than four letters needs exactly two equal
 *       positions with some detector, so a bitmap over (pair of positions, code, code), a few KB per set, answers
 *       with at most 15 bit tests.</li>
 * </ul>
 * Where this reasoning does not hold the index is not built ({@link #build} returns null) or a query declines
 * ({@link #anyMatch} returns null) and the caller scans linearly: more than 256 distinct characters, the pad
 * {@code '#'} in a Hamming set or in the word, r &gt; 4.
 */
final class DetectorIndex {

    /** Bitmap cap per set, in bits (C(6,2)·64² = 61 440 — the cap only guards odd configs). */
    private static final int PAIR_BITS_MAX = 1 << 22;

    /** Per-thread scratch for Hamming hit counting; stamps avoid clearing between queries. */
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    static Scratch threadScratch() {
        return SCRATCH.get();
    }

    static final class Scratch {
        int[] count = new int[0];
        int[] stamp = new int[0];
        final int[] need = new int[128];
        int epoch;

        void ensure(int n) {
            if (count.length < n) {
                count = new int[n];
                stamp = new int[n];
                epoch = 0;
            }
            if (++epoch == 0) {           // wrapped: stale stamps could collide
                Arrays.fill(stamp, 0);
                epoch = 1;
            }
        }
    }

    // --- r-contiguous ---
    private final int r;
    private final int[] windows;       // sorted, unique; null for Hamming

    // --- Hamming ---
    private final HammingMatching hamming;
    private final int positions;       // min(normLen, longest detector)
    private final int alphabet;
    private final int[] start;         // CSR: list of (k, c) = ids[start[k*A+c] .. start[k*A+c+1])
    private final short[] ids;
    private final byte[] length;       // detector length, capped at 127 (only compared via need[])
    private final int[] presentLengths;
    private final int size;
    private final long[] pairs;        // Bit ((pairBase[k1*p+k2]·D + d1)·D + d2); null = not built
    private final int[] pairBase;
    private final int[] dense;         // Set code -> dense code among the first p positions, -1 = none
    private final int denseSize;       // D
    private final byte[] reqByWordLength; // Per word length (row normLen = all longer): 0 = some
                                          // length needs 0, 1/2 = every length needs that, -1 = mixed
    private final byte[] pairByChar;   // Char (< PackedDetectors.TABLE_SIZE) -> dense code, -1 = none;
                                       // null = not built (no bitmap, or D > 127)

    private DetectorIndex(int r, int[] windows, HammingMatching hamming, int positions, int alphabet,
                          int[] start, short[] ids, byte[] length, int[] presentLengths, int size,
                          long[] pairs, int[] pairBase, int[] dense, int denseSize, byte[] reqByWordLength,
                          byte[] pairByChar) {
        this.r = r;
        this.windows = windows;
        this.hamming = hamming;
        this.positions = positions;
        this.alphabet = alphabet;
        this.start = start;
        this.ids = ids;
        this.length = length;
        this.presentLengths = presentLengths;
        this.size = size;
        this.pairs = pairs;
        this.pairBase = pairBase;
        this.dense = dense;
        this.denseSize = denseSize;
        this.reqByWordLength = reqByWordLength;
        this.pairByChar = pairByChar;
    }

    static DetectorIndex build(PackedDetectors packed, MatchingStrategy strategy) {
        int a = packed.alphabetSize();
        if (a < 0) return null;
        int n = packed.size();
        if (strategy instanceof RContiguousMatching rc) {
            int r = rc.r();
            if (r < 1 || r > 4) return null;
            int total = 0;
            for (int i = 0; i < n; i++) total += Math.max(0, packed.length(i) - r + 1);
            int[] w = new int[total];
            int m = 0;
            for (int i = 0; i < n; i++) {
                int off = packed.offset(i), len = packed.length(i);
                for (int s = 0; s + r <= len; s++) {
                    int key = 0;
                    for (int k = 0; k < r; k++) key = (key << 8) | packed.code(off + s + k);
                    w[m++] = key;
                }
            }
            Arrays.sort(w);
            int u = 0;
            for (int i = 0; i < m; i++) if (u == 0 || w[i] != w[u - 1]) w[u++] = w[i];
            return new DetectorIndex(r, Arrays.copyOf(w, u), null, 0, a, null, null, null, null, n, null, null, null, 0, null, null);
        }
        if (strategy instanceof HammingMatching h) {
            if (packed.padCode() >= 0 || n > Short.MAX_VALUE || h.normalizedLength() > 127) return null;
            int maxLen = 0;
            for (int i = 0; i < n; i++) maxLen = Math.max(maxLen, packed.length(i));
            int p = Math.min(h.normalizedLength(), maxLen);
            int[] start = new int[p * a + 1];
            for (int i = 0; i < n; i++) {
                int off = packed.offset(i), lim = Math.min(p, packed.length(i));
                for (int k = 0; k < lim; k++) start[k * a + packed.code(off + k) + 1]++;
            }
            for (int s = 1; s < start.length; s++) start[s] += start[s - 1];
            int[] fill = Arrays.copyOf(start, start.length);
            short[] ids = new short[start[start.length - 1]];
            byte[] length = new byte[n];
            var present = new java.util.BitSet();
            for (int i = 0; i < n; i++) {
                int off = packed.offset(i), len = packed.length(i), lim = Math.min(p, len);
                for (int k = 0; k < lim; k++) ids[fill[k * a + packed.code(off + k)]++] = (short) i;
                length[i] = (byte) Math.min(len, 127);
                present.set(Math.min(len, 127));
            }
            long[] pairs = null;
            int[] pairBase = null, dense = null;
            int d = 0;
            if (p >= 2) {
                // Dense codes: the set's alphabet comes from Markov candidates over 39
                // languages (~160 codes), but only the letters at the first p positions can form a
                // pair; a word letter outside them cannot match there, so it maps to -1 and is skipped.
                dense = new int[a];
                Arrays.fill(dense, -1);
                for (int i = 0; i < n; i++) {
                    int off = packed.offset(i), lim = Math.min(p, packed.length(i));
                    for (int k = 0; k < lim; k++) {
                        int c = packed.code(off + k);
                        if (dense[c] < 0) dense[c] = d++;
                    }
                }
                long bits = (long) p * (p - 1) / 2 * d * d;
                if (bits <= PAIR_BITS_MAX) {
                    pairBase = new int[p * p];
                    for (int k1 = 0, b = 0; k1 < p; k1++)
                        for (int k2 = k1 + 1; k2 < p; k2++) pairBase[k1 * p + k2] = b++;
                    pairs = new long[(int) ((bits + 63) >>> 6)];
                    for (int i = 0; i < n; i++) {
                        int off = packed.offset(i), lim = Math.min(p, packed.length(i));
                        for (int k2 = 1; k2 < lim; k2++) {
                            int d2 = dense[packed.code(off + k2)];
                            for (int k1 = 0; k1 < k2; k1++) {
                                int bit = (pairBase[k1 * p + k2] * d + dense[packed.code(off + k1)]) * d + d2;
                                pairs[bit >>> 6] |= 1L << bit;
                            }
                        }
                    }
                } else {
                    dense = null;
                    d = 0;
                }
            }
            int[] lengths = present.stream().toArray();
            byte[] reqRow = null;
            if (pairs != null) {
                // the requirement depends on the word only through min(normLen, lw): end and the
                // scaled threshold both saturate there, so row normLen stands for every longer word
                int nl = h.normalizedLength();
                reqRow = new byte[nl + 1];
                for (int lw = 0; lw <= nl; lw++) {
                    int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                    for (int ld : lengths) {
                        int end = Math.min(nl, Math.max(ld, lw));
                        int req = end - h.effectiveThreshold(ld, lw);
                        lo = Math.min(lo, req);
                        hi = Math.max(hi, req);
                    }
                    reqRow[lw] = (byte) (lo <= 0 ? 0 : lo == hi && lo <= 2 ? lo : -1);
                }
                // When every word length is answered by the bitmap or a CSR range
                // check, the per-detector lists are never read — drop them (~9–15 MB per service).
                // A query with the pairs switched off afterwards (tests) falls back to the linear scan.
                boolean mixed = false;
                for (byte u : reqRow) mixed |= u < 0;
                if (!mixed) {
                    ids = null;
                    length = null;
                }
            }
            // The dense code straight from the character, so a query need not encode
            // the word into this set's code space first. Same value as dense[codeOf(c)] for every
            // char below the table bound; the pad never gets here (an index needs '#' outside the
            // alphabet, and a query with '#' does not take this path).
            byte[] byChar = null;
            if (pairs != null && d <= Byte.MAX_VALUE) {
                byChar = new byte[PackedDetectors.TABLE_SIZE];
                for (char c = 0; c < PackedDetectors.TABLE_SIZE; c++) {
                    int code = packed.codeOf(c);
                    byChar[c] = (byte) (code >= 0 ? dense[code] : -1);
                }
            }
            return new DetectorIndex(0, null, h, p, a, start, ids, length, lengths, n,
                    pairs, pairBase, dense, d, reqRow, byChar);
        }
        return null;
    }

    /** Test hook: the pair bitmap was built for this set. */
    boolean hasPairs() {
        return pairs != null;
    }

    /** Test hook: the per-detector lists were dropped because the bitmap covers every length. */
    boolean listsDropped() {
        return ids == null && pairs != null;
    }

    /**
     * Whether the pair bitmap is built: the index then answers in a few bit tests, and the caller's linear probe
     * ({@code INDEX_PROBE} detectors first) would cost more than it saves.
     */
    boolean pairsActive() {
        return pairs != null;
    }

    /** Some detector has 2 equal positions with the word (see class comment). */
    private boolean anyPair(int[] word, int lim) {
        int dn = denseSize, p = positions;
        for (int k2 = 1; k2 < lim; k2++) {
            int c2 = word[k2];
            if (c2 < 0 || (c2 = dense[c2]) < 0) continue;
            for (int k1 = 0; k1 < k2; k1++) {
                int c1 = word[k1];
                if (c1 < 0 || (c1 = dense[c1]) < 0) continue;
                int bit = (pairBase[k1 * p + k2] * dn + c1) * dn + c2;
                if ((pairs[bit >>> 6] & (1L << bit)) != 0) return true;
            }
        }
        return false;
    }

    /**
     * {@link #anyMatch} answered by the pair bitmap straight from the characters of
     * the word — no encoding into this set's code space, which a foreign word paid in each of the
     * 256 (pl) / 522 (mg) sets while the bitmap usually answers after a bit test or two.
     * The caller guarantees no pad '#' and every char below {@code PackedDetectors.TABLE_SIZE}
     * ({@link NsaQuery#tableChars}). {@code null} when the bitmap does not decide this word length
     * (requirement 1 or mixed) or is not built — the caller then encodes as before.
     */
    Boolean anyPairChars(String word) {
        if (pairByChar == null) return null;
        int lw = word.length();
        int u = reqByWordLength[Math.min(lw, reqByWordLength.length - 1)];
        if (u == 0) return Boolean.TRUE;
        if (u != 2) return null;
        byte[] t = pairByChar;
        int dn = denseSize, p = positions, lim = Math.min(p, lw);
        for (int k2 = 1; k2 < lim; k2++) {
            int c2 = t[word.charAt(k2)];
            if (c2 < 0) continue;
            for (int k1 = 0; k1 < k2; k1++) {
                int c1 = t[word.charAt(k1)];
                if (c1 < 0) continue;
                int bit = (pairBase[k1 * p + k2] * dn + c1) * dn + c2;
                if ((pairs[bit >>> 6] & (1L << bit)) != 0) return Boolean.TRUE;
            }
        }
        return Boolean.FALSE;
    }

    /** Test hook: the char -> dense-code table was built. */
    boolean hasPairByChar() {
        return pairByChar != null;
    }

    /** Some detector has 1 equal position with the word — a non-empty (k, code) list. */
    private boolean anySingle(int[] word, int lim) {
        for (int k = 0; k < lim; k++) {
            int c = word[k];
            if (c < 0) continue;
            int base = k * alphabet + c;
            if (start[base + 1] > start[base]) return true;
        }
        return false;
    }

    /**
     * {@code TRUE} when at least one detector matches the encoded word, {@code FALSE} when none
     * does, {@code null} when this word is outside what the index covers (caller scans linearly).
     */
    Boolean anyMatch(int[] word, int padCode) {
        return windows != null ? anyWindow(word) : anyHamming(word, padCode, SCRATCH.get());
    }

    /** {@link #anyMatch(int[], int)} with the caller's scratch instead of the ThreadLocal one. */
    Boolean anyMatch(int[] word, int padCode, Scratch sc) {
        return windows != null ? anyWindow(word) : anyHamming(word, padCode, sc);
    }

    private Boolean anyWindow(int[] word) {
        next:
        for (int s = 0; s + r <= word.length; s++) {
            int key = 0;
            for (int k = 0; k < r; k++) {
                int c = word[s + k];
                if (c < 0) continue next;          // character no detector has: this window can't match
                key = (key << 8) | c;
            }
            if (Arrays.binarySearch(windows, key) >= 0) return Boolean.TRUE;
        }
        return Boolean.FALSE;
    }

    private Boolean anyHamming(int[] word, int padCode, Scratch sc) {
        int lw = word.length;
        for (int c : word) if (c == padCode) return null;   // '#' in the word: pad positions could be equal
        int lim = Math.min(positions, lw);
        if (pairs != null) {
            int u = reqByWordLength[Math.min(lw, reqByWordLength.length - 1)];
            if (u == 0) return Boolean.TRUE;          // some length matches whatever the characters
            if (u == 2) return anyPair(word, lim);
            if (u == 1) return anySingle(word, lim);
        }
        if (ids == null) return null;
        int[] need = sc.need;
        for (int ld : presentLengths) {
            int end = Math.min(hamming.normalizedLength(), Math.max(ld, lw));
            int req = end - hamming.effectiveThreshold(ld, lw);
            if (req <= 0) return Boolean.TRUE;       // this length matches whatever the characters
            need[ld] = req;
        }
        sc.ensure(size);
        int[] count = sc.count, stamp = sc.stamp;
        int epoch = sc.epoch;
        for (int k = 0; k < lim; k++) {
            int c = word[k];
            if (c < 0) continue;
            int base = k * alphabet + c;
            for (int j = start[base], e = start[base + 1]; j < e; j++) {
                int d = ids[j];
                int cnt = stamp[d] == epoch ? count[d] + 1 : 1;
                stamp[d] = epoch;
                count[d] = cnt;
                if (cnt >= need[length[d]]) return Boolean.TRUE;
            }
        }
        return Boolean.FALSE;
    }
}
