package org.madatalk.nsa;

import java.util.Arrays;
import java.util.List;

/**
 * One index over ALL detector sets of a pool (every category x seed of one matcher), answering "which sets have a
 * detector matching this word?" for all of them at once, instead of asking each of the 256 (pl) / 522 (mg) sets in
 * turn. A key (something a detector can share with the word) maps to a bitmask of the sets having it:
 * <ul>
 *   <li><b>r-contiguous</b>: the key is a window of r characters; the word ORs the masks of its own windows;</li>
 *   <li><b>Hamming</b>: per set and word length, the number of equal positions every detector needs (see
 *       {@link DetectorIndex}) is 0 (matches whatever the characters), 1, 2, or mixed. For 1 the key is
 *       (position, character), for 2 (pair of positions, character, character).</li>
 * </ul>
 * A set the index does not decide for a word (mixed requirement, {@code '#'} in its alphabet or in the word) is asked
 * directly.
 */
public final class PoolIndex {

    private static final long SINGLE = 1L << 62;   // namespace bit: Hamming (position, char) keys

    private final int sets;
    private final int words;           // longs per mask
    private final int r;               // r-contiguous window; 0 = Hamming
    private final int normLen;         // Hamming
    private final long[] eligible;     // sets the index covers at all
    private final long[][] needZero;   // Hamming, per word-length class: requirement 0 (always a match)
    private final long[][] needOne;    // ... requirement 1 (single keys decide)
    private final long[][] needTwo;    // ... requirement 2 (pair keys decide)
    private final boolean[] anyOne;    // per class: some set needs single keys
    private final boolean[] anyTwo;

    // open addressing: key -> mask number (masks[n*words .. n*words+words)); slot h = table[2h] (key) and
    // table[2h + 1] (mask number, -1 = empty): key and value in one cache line
    private final long[] table;
    private final int shift;
    private final long[] masks;

    private PoolIndex(int sets, int r, int normLen, long[] eligible, long[][] needZero, long[][] needOne,
                      long[][] needTwo, long[] table, int shift, long[] masks) {
        this.sets = sets;
        this.words = (sets + 63) >>> 6;
        this.r = r;
        this.normLen = normLen;
        this.eligible = eligible;
        this.needZero = needZero;
        this.needOne = needOne;
        this.needTwo = needTwo;
        this.table = table;
        this.shift = shift;
        this.masks = masks;
        int classes = needOne == null ? 0 : needOne.length;
        this.anyOne = new boolean[classes];
        this.anyTwo = new boolean[classes];
        for (int c = 0; c < classes; c++) {
            anyOne[c] = !isZero(needOne[c]);
            anyTwo[c] = !isZero(needTwo[c]);
        }
    }

    /**
     * The index over {@code detectors} (in pool order: set number = list position), or {@code null} when
     * the sets do not all use the same matcher of a covered kind, or no set is covered.
     */
    public static PoolIndex build(List<CategoryDetector> detectors) {
        return buildFor(detectors.stream().map(CategoryDetector::nsa).toList());
    }

    /** {@link #build} over the sets themselves (tests build sets without categories). */
    static PoolIndex buildFor(List<NegativeSelectionAlgorithm> detectors) {
        if (detectors.isEmpty()) return null;
        MatchingStrategy first = detectors.get(0).strategy();
        int n = detectors.size();
        var b = new Builder(n);
        if (first instanceof RContiguousMatching rc) {
            int r = rc.r();
            if (r < 1 || r > 4) return null;
            long[] eligible = new long[b.words];
            for (int s = 0; s < n; s++) {
                var nsa = detectors.get(s);
                if (!(nsa.strategy() instanceof RContiguousMatching o) || o.r() != r) return null;
                if (!(nsa.detectors() instanceof PackedDetectors packed)) continue;
                eligible[s >>> 6] |= 1L << s;
                for (int i = 0, size = packed.size(); i < size; i++) {
                    String d = packed.get(i);
                    for (int st = 0; st + r <= d.length(); st++) {
                        long key = 0;
                        for (int k = 0; k < r; k++) key = (key << 16) | d.charAt(st + k);
                        b.set(key, s);
                    }
                }
            }
            if (isZero(eligible)) return null;
            return b.finish(r, 0, eligible, null, null, null);
        }
        if (first instanceof HammingMatching h) {
            int nl = h.normalizedLength();
            if (nl < 1 || nl > 1024) return null;
            long[] eligible = new long[b.words];
            long[][] zero = new long[nl + 1][b.words], one = new long[nl + 1][b.words], two = new long[nl + 1][b.words];
            for (int s = 0; s < n; s++) {
                var nsa = detectors.get(s);
                if (!(nsa.strategy() instanceof HammingMatching o) || o.normalizedLength() != nl) return null;
                if (!(nsa.detectors() instanceof PackedDetectors packed) || packed.padCode() >= 0) continue;
                eligible[s >>> 6] |= 1L << s;
                var lengths = new java.util.BitSet();
                for (int i = 0, size = packed.size(); i < size; i++) {
                    String d = packed.get(i);
                    lengths.set(d.length());
                    int lim = Math.min(nl, d.length());
                    for (int k2 = 0; k2 < lim; k2++) {
                        b.set(SINGLE | ((long) k2 << 16) | d.charAt(k2), s);
                        for (int k1 = 0; k1 < k2; k1++) {
                            b.set(((long) (k1 * nl + k2) << 32) | ((long) d.charAt(k1) << 16) | d.charAt(k2), s);
                        }
                    }
                }
                // DetectorIndex.build's requirement row: it depends on the word only through min(lw, normLen)
                for (int lw = 0; lw <= nl; lw++) {
                    int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                    for (int ld = lengths.nextSetBit(0); ld >= 0; ld = lengths.nextSetBit(ld + 1)) {
                        int end = Math.min(nl, Math.max(ld, lw));
                        int req = end - o.effectiveThreshold(ld, lw);
                        lo = Math.min(lo, req);
                        hi = Math.max(hi, req);
                    }
                    if (lo == Integer.MAX_VALUE) continue;                 // no detectors: ask the set
                    if (lo <= 0) zero[lw][s >>> 6] |= 1L << s;
                    else if (lo == hi && lo == 1) one[lw][s >>> 6] |= 1L << s;
                    else if (lo == hi && lo == 2) two[lw][s >>> 6] |= 1L << s;
                }
            }
            if (isZero(eligible)) return null;
            return b.finish(0, nl, eligible, zero, one, two);
        }
        return null;
    }

    /** Number of sets (the size of the list it was built from). */
    public int sets() {
        return sets;
    }

    /**
     * Answers for every set: {@code out[0 .. W)} = the sets decided here, {@code out[W .. 2W)} = among them the
     * sets with NO matching detector, i.e. where {@code isSelf} is true ({@code W = (sets + 63) / 64}).
     * A set outside the first half is asked with {@code isSelf} as before.
     */
    public long[] answer(NsaQuery q) {
        int w = words;
        long[] out = new long[2 * w];
        if (q.nonLatin) {                                   // isSelf: never self, for every set
            Arrays.fill(out, 0, w, -1L);
            trim(out, 0);
            return out;
        }
        String word = q.word;
        int lw = word.length();
        long[] matched = new long[w];
        if (r > 0) {
            System.arraycopy(eligible, 0, out, 0, w);
            for (int st = 0; st + r <= lw; st++) {
                long key = 0;
                for (int k = 0; k < r; k++) key = (key << 16) | word.charAt(st + k);
                or(matched, find(key));
            }
        } else {
            if (word.indexOf(HammingMatching.PAD) >= 0) return out;   // '#' in the word: equal pad positions
            int c = Math.min(lw, normLen);
            int lim = c;
            long[] zero = needZero[c], one = needOne[c], two = needTwo[c];
            for (int i = 0; i < w; i++) out[i] = zero[i] | one[i] | two[i];
            long[] singles = anyOne[c] ? new long[w] : null, pairs = anyTwo[c] ? new long[w] : null;
            for (int k2 = 0; k2 < lim; k2++) {
                char c2 = word.charAt(k2);
                if (singles != null) or(singles, find(SINGLE | ((long) k2 << 16) | c2));
                if (pairs != null) {
                    for (int k1 = 0; k1 < k2; k1++) {
                        or(pairs, find(((long) (k1 * normLen + k2) << 32) | ((long) word.charAt(k1) << 16) | c2));
                    }
                }
            }
            for (int i = 0; i < w; i++) {
                matched[i] = zero[i]
                        | (singles != null ? one[i] & singles[i] : 0)
                        | (pairs != null ? two[i] & pairs[i] : 0);
            }
        }
        for (int i = 0; i < w; i++) out[w + i] = out[i] & ~matched[i];
        return out;
    }

    /** Set {@code s} is decided by {@code answer}. */
    public static boolean decided(long[] answer, int s) {
        return (answer[s >>> 6] & (1L << s)) != 0;
    }

    /** {@code isSelf} of set {@code s} — valid only when {@link #decided}. */
    public static boolean self(long[] answer, int s) {
        return (answer[(answer.length >>> 1) + (s >>> 6)] & (1L << s)) != 0;
    }

    /** Distinct keys (memory: keys x (W longs + slot)). */
    public int keyCount() {
        return masks.length / words;
    }

    private void or(long[] acc, int m) {
        if (m < 0) return;
        int base = m * words;
        for (int i = 0; i < words; i++) acc[i] |= masks[base + i];
    }

    private int find(long key) {
        int mask = (table.length >>> 1) - 1;
        for (int h = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift); ; h = (h + 1) & mask) {
            long m = table[2 * h + 1];
            if (m < 0) return -1;
            if (table[2 * h] == key) return (int) m;
        }
    }

    private void trim(long[] bits, int from) {
        int rest = sets & 63;
        if (rest != 0) bits[from + words - 1] &= (1L << rest) - 1;
    }

    private static boolean isZero(long[] bits) {
        for (long v : bits) if (v != 0) return false;
        return true;
    }

    /** Growing open-addressing table during {@link #build}. */
    private static final class Builder {
        final int sets;
        final int words;
        long[] keys = new long[1 << 12];
        int[] slots = new int[1 << 12];
        int shift = 64 - 12;
        long[] masks;
        int used;

        Builder(int sets) {
            this.sets = sets;
            this.words = (sets + 63) >>> 6;
            Arrays.fill(slots, -1);
            masks = new long[256 * words];
        }

        void set(long key, int s) {
            int m = slotFor(key);
            masks[m * words + (s >>> 6)] |= 1L << s;
        }

        private int slotFor(long key) {
            int mask = slots.length - 1;
            for (int h = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift); ; h = (h + 1) & mask) {
                int m = slots[h];
                if (m < 0) {
                    if ((used + 1) * 2 > slots.length) {
                        grow();
                        return slotFor(key);
                    }
                    keys[h] = key;
                    slots[h] = used;
                    if ((used + 1) * words > masks.length) masks = Arrays.copyOf(masks, masks.length * 2);
                    return used++;
                }
                if (keys[h] == key) return m;
            }
        }

        private void grow() {
            long[] oldKeys = keys;
            int[] oldSlots = slots;
            keys = new long[oldKeys.length * 2];
            slots = new int[oldSlots.length * 2];
            Arrays.fill(slots, -1);
            shift--;
            int mask = slots.length - 1;
            for (int i = 0; i < oldSlots.length; i++) {
                if (oldSlots[i] < 0) continue;
                int h = (int) ((oldKeys[i] * 0x9E3779B97F4A7C15L) >>> shift);
                while (slots[h] >= 0) h = (h + 1) & mask;
                keys[h] = oldKeys[i];
                slots[h] = oldSlots[i];
            }
        }

        PoolIndex finish(int r, int nl, long[] eligible, long[][] zero, long[][] one, long[][] two) {
            long[] table = new long[2 * slots.length];
            for (int h = 0; h < slots.length; h++) {
                table[2 * h] = keys[h];
                table[2 * h + 1] = slots[h];
            }
            return new PoolIndex(sets, r, nl, eligible, zero, one, two, table, shift,
                    Arrays.copyOf(masks, used * words));
        }
    }
}
