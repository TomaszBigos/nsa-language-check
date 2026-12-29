package org.madatalk.nsa;

import java.util.Locale;

/**
 * {@code toLowerCase(Locale.ROOT)} that returns an already-lowercase string unchanged after one table lookup per
 * character. Words are lowercased by the tokenizer and again by several stages, so most calls have nothing to change.
 */
public final class LowerCase {

    private LowerCase() {
    }

    /** Bit {@code c} set when {@code Character.toLowerCase(c) == c} and {@code c} is not a surrogate. */
    private static final long[] STABLE = new long[0x10000 / 64];

    static {
        for (int c = 0; c < 0x10000; c++) {
            if (!Character.isSurrogate((char) c) && Character.toLowerCase(c) == c) STABLE[c >>> 6] |= 1L << c;
        }
    }

    /** Whether lowercasing changes no character of {@code s} (false on any surrogate). */
    static boolean isLower(String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if ((STABLE[c >>> 6] & (1L << c)) == 0) return false;
        }
        return true;
    }

    /** {@code s.toLowerCase(Locale.ROOT)}. */
    public static String root(String s) {
        return isLower(s) ? s : s.toLowerCase(Locale.ROOT);
    }
}
