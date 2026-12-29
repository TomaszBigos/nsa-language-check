package org.madatalk.nsa;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReferenceArray;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

/**
 * The words of one dataset prepared for edit-distance search: sorted by length (stable), so the words within
 * {@code k} edits of a word of length {@code m} lie in one band of lengths {@code m-k..m+k}, each with three cheap
 * lower bounds on the distance that reject most of the band before the edit-distance computation:
 * <ul>
 *   <li><b>letter mask</b>: one bit per letter kind; one edit changes at most two bits;</li>
 *   <li><b>bigram mask</b>: one bit per hashed pair of adjacent letters; one edit removes at most two pairs of one
 *       word and adds at most two of the other;</li>
 *   <li><b>letter histogram</b>: counts per letter bucket; one edit changes the L1 distance by at most two.</li>
 * </ul>
 * Each bound only rejects words farther than {@code k}, so the answers are those of a full scan.
 */
final class TypoIndex {

    /** Histogram buckets: {@code c & 31}, so a–z land in distinct buckets. */
    private static final int BUCKETS = 32;

    final List<LanguageDataset.Entry> entries;
    /** Lowercased words in length order; the arrays below are indexed by the same position. */
    final String[] words;
    /** Entry index of each position. */
    final int[] byLength;
    /** {@code lengthStart[L]} = first position with a word length >= L. */
    final int[] lengthStart;
    private final byte[] hist;
    final long[] masks;
    private final long[] bigrams;
    private final AtomicReferenceArray<SegmentIndex> segmentsByK = new AtomicReferenceArray<>(SegmentIndex.MAX_K + 1);

    private TypoIndex(List<LanguageDataset.Entry> entries) {
        this.entries = entries;
        int n = entries.size();
        String[] lower = new String[n];
        int maxLen = 0;
        for (int i = 0; i < n; i++) {
            lower[i] = entries.get(i).word().toLowerCase(Locale.ROOT);
            maxLen = Math.max(maxLen, lower[i].length());
        }
        lengthStart = new int[maxLen + 2];
        for (String s : lower) lengthStart[s.length() + 1]++;
        for (int l = 1; l < lengthStart.length; l++) lengthStart[l] += lengthStart[l - 1];
        int[] fill = java.util.Arrays.copyOf(lengthStart, lengthStart.length);
        byLength = new int[n];
        for (int i = 0; i < n; i++) byLength[fill[lower[i].length()]++] = i;
        words = new String[n];
        hist = new byte[n * BUCKETS];
        masks = new long[n];
        bigrams = new long[n];
        for (int p = 0; p < n; p++) {
            String s = lower[byLength[p]];
            words[p] = s;
            System.arraycopy(histogram(s), 0, hist, p * BUCKETS, BUCKETS);
            masks[p] = mask(s);
            bigrams[p] = bigrams(s);
        }
    }

    private static final int SOURCES = Source.values().length;
    private static final AtomicReferenceArray<TypoIndex> BY_DATASET =
            new AtomicReferenceArray<>(Language.MAX * SOURCES);

    /** The index of a dataset, built on first use (datasets never change once loaded). */
    static TypoIndex of(Language language, Source source) {
        int k = language.id() * SOURCES + source.ordinal();
        TypoIndex idx = BY_DATASET.get(k);
        if (idx == null) {
            idx = new TypoIndex(LanguageDataset.getEntries(language, source));
            BY_DATASET.set(k, idx);
        }
        return idx;
    }

    /** First position with a word length >= {@code length}. */
    int start(int length) {
        if (length <= 0) return 0;
        return length >= lengthStart.length ? byLength.length : lengthStart[length];
    }

    LanguageDataset.Entry entryAt(int position) {
        return entries.get(byLength[position]);
    }

    /** The segment index for distance {@code k}, built on first use (a race only builds it twice). */
    SegmentIndex segments(int k) {
        var s = segmentsByK.get(k);
        if (s == null) {
            segmentsByK.compareAndSet(k, null, SegmentIndex.build(this, k));
            s = segmentsByK.get(k);
        }
        return s;
    }

    /** One search: a word and a maximum distance, with the word's masks and a reusable DP row. */
    final class Query {
        final String word;
        final int maxDistance;
        final long mask;
        private final long bigramMask;
        private final byte[] histogram;
        private final int maxBits;
        /** Above 20 {@link DictionaryLookup#distanceWithin} reports a length difference, so no bound applies. */
        private final boolean bounded;
        private final int[] dp;

        Query(String word, int maxDistance) {
            this.word = word;
            this.maxDistance = maxDistance;
            this.mask = mask(word);
            this.bigramMask = bigrams(word);
            this.histogram = histogram(word);
            this.maxBits = 2 * maxDistance;
            this.bounded = maxDistance <= 20;
            int longest = Math.min(word.length() + maxDistance, lengthStart.length - 2);
            this.dp = new int[Math.max(longest, 0) + 1];
        }

        /** The band of positions whose length is within {@code maxDistance}. */
        int bandStart() {
            return start(word.length() - maxDistance);
        }

        int bandEnd() {
            return start(word.length() + maxDistance + 1);
        }

        /** The distance to the word at {@code p} when it is within {@code maxDistance}, else a larger value. */
        int distanceTo(int p) {
            if (bounded) {
                if (Long.bitCount(mask ^ masks[p]) > maxBits) return maxDistance + 1;
                if (!bigramsWithin(bigramMask, bigrams[p], maxBits)) return maxDistance + 1;
                if (histogramL1(histogram, hist, p) > maxBits) return maxDistance + 1;
            }
            return DictionaryLookup.distanceWithin(word, words[p], maxDistance, dp);
        }
    }

    /** Bit {@code c & 63} set for every character of the word. */
    static long mask(String s) {
        long m = 0;
        for (int k = 0; k < s.length(); k++) m |= 1L << (s.charAt(k) & 63);
        return m;
    }

    /** Bit {@code hash(c1, c2) & 63} set for every pair of adjacent characters (a collision only weakens the bound). */
    static long bigrams(String s) {
        long m = 0;
        for (int k = 1; k < s.length(); k++) {
            int h = ((s.charAt(k - 1) << 16) | s.charAt(k)) * 0x9E3779B1;
            m |= 1L << (h >>> 26);
        }
        return m;
    }

    /** Neither word has more than {@code maxBits} bigram bits the other lacks. */
    static boolean bigramsWithin(long a, long b, int maxBits) {
        return Long.bitCount(a & ~b) <= maxBits && Long.bitCount(b & ~a) <= maxBits;
    }

    /** Letter counts per bucket, clamped at 127 (clamping both sides never increases a difference). */
    static byte[] histogram(String s) {
        byte[] h = new byte[BUCKETS];
        for (int k = 0; k < s.length(); k++) {
            int b = s.charAt(k) & (BUCKETS - 1);
            if (h[b] < 127) h[b]++;
        }
        return h;
    }

    /** L1 distance between a query histogram and entry {@code i}'s. */
    static int histogramL1(byte[] q, byte[] all, int i) {
        int off = i * BUCKETS, sum = 0;
        for (int b = 0; b < BUCKETS; b++) sum += Math.abs(q[b] - all[off + b]);
        return sum;
    }
}
