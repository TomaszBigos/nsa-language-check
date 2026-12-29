package org.madatalk.nsa;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.List;
import java.util.RandomAccess;

/**
 * A trained detector set stored as one array of character codes plus offsets, instead of one {@link String} per
 * detector (a set has 3000 detectors of ~7 characters, a pipeline 256–522 sets).
 * <p>A code is the character's index in the set's sorted alphabet (a few dozen letters, one byte each); a set with
 * more than 256 distinct characters keeps plain {@code char}s. A word is {@link #encode encoded} once per set into
 * the same codes, so matching compares codes and never decodes: a word character outside the alphabet gets {@link
 * #ABSENT}, which equals no code, and the Hamming pad {@code '#'} gets {@link #padCode()} on both sides.
 * <p>It is still a {@code List<String>}: {@link #get} builds a String on demand.
 */
final class PackedDetectors extends AbstractList<String> implements RandomAccess {

    /** Code of a word character that does not occur in any detector of this set. */
    static final int ABSENT = -1;
    /** Pad code when the pad character itself is not in the alphabet. */
    private static final int PAD_ABSENT = -2;

    private final byte[] codes;      // non-null when the set has <= 256 distinct chars
    private final char[] alphabet;   // sorted; code -> char, paired with codes
    private final char[] chars;      // non-null otherwise (code == char)
    private final int[] offsets;     // size() + 1 entries; detector i = [offsets[i], offsets[i+1])
    private final short[] table;     // codeOf for chars < TABLE_SIZE (null when codes == null)

    /**
     * Direct character → code table below U+0250 (Latin up to Latin Extended-B), per set, ~1.2 KB: {@link #encode}
     * runs once per word and set, and a binary search per character was measurable.
     */
    static final int TABLE_SIZE = 0x250;

    private PackedDetectors(byte[] codes, char[] alphabet, char[] chars, int[] offsets) {
        this.codes = codes;
        this.alphabet = alphabet;
        this.chars = chars;
        this.offsets = offsets;
        if (codes != null) {
            short[] t = new short[TABLE_SIZE];
            Arrays.fill(t, (short) ABSENT);
            t[HammingMatching.PAD] = PAD_ABSENT;
            for (int i = 0; i < alphabet.length && alphabet[i] < TABLE_SIZE; i++) t[alphabet[i]] = (short) i;
            this.table = t;
        } else {
            this.table = null;
        }
    }

    static PackedDetectors of(List<String> detectors) {
        int n = detectors.size();
        int[] offsets = new int[n + 1];
        var seen = new java.util.BitSet(Character.MAX_VALUE + 1);
        for (int i = 0; i < n; i++) {
            String d = detectors.get(i);
            offsets[i + 1] = offsets[i] + d.length();
            for (int k = 0; k < d.length(); k++) seen.set(d.charAt(k));
        }
        int total = offsets[n];
        if (seen.cardinality() <= 256) {
            char[] alphabet = new char[seen.cardinality()];
            // Char -> code by direct index instead of a binary search per detector character
            // (3000 detectors x ~7 chars per set, 512 / 1044 sets at every start). Codes are the
            // alphabet indices either way; the table only needs to reach the highest char used.
            byte[] codeOf = new byte[seen.length()];
            int a = 0;
            for (int c = seen.nextSetBit(0); c >= 0; c = seen.nextSetBit(c + 1)) {
                codeOf[c] = (byte) a;
                alphabet[a++] = (char) c;
            }
            byte[] b = new byte[total];
            for (int i = 0; i < n; i++) {
                String d = detectors.get(i);
                int off = offsets[i];
                for (int k = 0; k < d.length(); k++) b[off + k] = codeOf[d.charAt(k)];
            }
            return new PackedDetectors(b, alphabet, null, offsets);
        }
        char[] c = new char[total];
        for (int i = 0; i < n; i++) {
            String d = detectors.get(i);
            d.getChars(0, d.length(), c, offsets[i]);
        }
        return new PackedDetectors(null, null, c, offsets);
    }

    /** Number of byte codes in use, or -1 when the set is stored as raw chars (> 256 distinct). */
    int alphabetSize() { return codes != null ? alphabet.length : -1; }

    int offset(int i) { return offsets[i]; }

    int length(int i) { return offsets[i + 1] - offsets[i]; }

    /** Code at absolute position {@code pos} of the packed buffer. */
    int code(int pos) {
        return codes != null ? codes[pos] & 0xFF : chars[pos];
    }

    /** Code of character {@code c} in this set's code space (see class comment). */
    int codeOf(char c) {
        if (codes == null) return c;
        if (c < TABLE_SIZE) return table[c];
        int idx = Arrays.binarySearch(alphabet, c);
        if (idx >= 0) return idx;
        return c == HammingMatching.PAD ? PAD_ABSENT : ABSENT;
    }

    /** Code of the Hamming pad character {@code '#'}. */
    int padCode() {
        return codeOf(HammingMatching.PAD);
    }

    /** The word in this set's code space, one code per character. */
    int[] encode(String word) {
        int[] out = new int[word.length()];
        encodeInto(word, out);
        return out;
    }

    /** {@link #encode} into a caller-owned buffer of exactly {@code word.length()} ({@link NsaQuery}). */
    void encodeInto(String word, int[] out) {
        for (int k = 0; k < out.length; k++) out[k] = codeOf(word.charAt(k));
    }

    @Override
    public String get(int i) {
        int off = offsets[i], len = offsets[i + 1] - off;
        if (codes != null) {
            char[] c = new char[len];
            for (int k = 0; k < len; k++) c[k] = alphabet[codes[off + k] & 0xFF];
            return new String(c);
        }
        return new String(chars, off, len);
    }

    @Override
    public int size() {
        return offsets.length - 1;
    }
}
