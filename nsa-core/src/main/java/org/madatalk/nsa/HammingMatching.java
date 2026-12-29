package org.madatalk.nsa;

/**
 * Hamming distance on strings normalized to a fixed length (shorter ones padded with '#'). Two strings match when the
 * distance is at most the effective threshold, which scales with the longer string: {@code max(1, maxDistance *
 * max(la, lb) / normalizedLength)}, capped at the normalized length (0 stays 0). So a short word cannot match through
 * padding alone.
 */
public class HammingMatching implements MatchingStrategy {

    static final char PAD = '#';

    private final int maxDistance;
    private final int normalizedLength;

    public HammingMatching(int maxDistance, int normalizedLength) {
        this.maxDistance = maxDistance;
        this.normalizedLength = normalizedLength;
    }

    /**
     * Compares the strings as if padded, without building padded copies; past the longer string both sides are
     * padding, so the loop stops there.
     */
    @Override
    public boolean matches(String a, String b) {
        int threshold = effectiveThreshold(a, b);
        int la = a.length(), lb = b.length();
        int end = Math.min(normalizedLength, Math.max(la, lb));
        int dist = 0;
        for (int i = 0; i < end; i++) {
            char ca = i < la ? a.charAt(i) : PAD;
            char cb = i < lb ? b.charAt(i) : PAD;
            if (ca != cb && ++dist > threshold) return false;
        }
        return true;
    }

    /**
     * {@code matches(detectors.get(i), word)} on codes: {@code wordCodes = detectors.encode(word)}
     * and {@code pad = detectors.padCode()}, computed once per scan. Codes are equal exactly when
     * the characters are (see {@link PackedDetectors}), so this is the same loop as
     * {@link #matches(String, String)} with no String and no per-character decoding.
     */
    boolean matches(PackedDetectors detectors, int i, int[] wordCodes, int pad) {
        int off = detectors.offset(i), la = detectors.length(i), lb = wordCodes.length;
        int threshold = effectiveThreshold(la, lb);
        int end = Math.min(normalizedLength, Math.max(la, lb));
        int dist = 0;
        for (int k = 0; k < end; k++) {
            int ca = k < la ? detectors.code(off + k) : pad;
            int cb = k < lb ? wordCodes[k] : pad;
            if (ca != cb && ++dist > threshold) return false;
        }
        return true;
    }

    int effectiveThreshold(String a, String b) {
        return effectiveThreshold(a.length(), b.length());
    }

    int normalizedLength() {
        return normalizedLength;
    }

    int effectiveThreshold(int la, int lb) {
        if (maxDistance == 0) return 0;
        int effLen = Math.min(normalizedLength, Math.max(la, lb));
        if (effLen == 0) return 0;
        return Math.max(1, maxDistance * effLen / normalizedLength);
    }

    /** Reference definition of the normalization {@link #matches} applies virtually (used by tests). */
    String normalize(String s) {
        if (s.length() >= normalizedLength) return s.substring(0, normalizedLength);
        return s + String.valueOf(PAD).repeat(normalizedLength - s.length());
    }

    @Override
    public String name() {
        return "hamming (max-distance=" + maxDistance + ", length=" + normalizedLength + ", scaled-threshold)";
    }
}