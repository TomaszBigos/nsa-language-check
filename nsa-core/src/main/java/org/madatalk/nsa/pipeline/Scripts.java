package org.madatalk.nsa.pipeline;

import java.util.LinkedHashMap;

/**
 * The Unicode script of a token: the most frequent script among its code points, COMMON and INHERITED ignored.
 * HAN, HIRAGANA and KATAKANA count as one script, {@code HAN_KANA}, because Japanese writes one word in kanji and
 * kana. Ties go to the script met first; {@code null} when no code point has a script.
 */
public final class Scripts {

    private Scripts() {
    }

    private static final Character.UnicodeScript[] SCRIPTS = Character.UnicodeScript.values();

    /** {@link Character.UnicodeScript#of} of every BMP code point as an ordinal (it is a binary search per call). */
    private static final byte[] BMP_SCRIPT = new byte[0x10000];

    static {
        if (SCRIPTS.length > 256) throw new IllegalStateException(SCRIPTS.length + " scripts do not fit a byte");
        for (int cp = 0; cp < BMP_SCRIPT.length; cp++) BMP_SCRIPT[cp] = (byte) Character.UnicodeScript.of(cp).ordinal();
    }

    /** {@link Character.UnicodeScript#of(int)}. */
    public static Character.UnicodeScript script(int cp) {
        return cp >= 0 && cp < 0x10000 ? SCRIPTS[BMP_SCRIPT[cp] & 0xFF] : Character.UnicodeScript.of(cp);
    }

    public static String of(String token) {
        if (isAscii(token)) return hasAsciiLetter(token) ? "LATIN" : null;
        Character.UnicodeScript single = singleScript(token);
        if (single != MIXED) return single == null ? null : single == Character.UnicodeScript.HAN ? "HAN_KANA" : single.name();
        var counts = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            var sc = script(cp);
            if (sc != Character.UnicodeScript.COMMON && sc != Character.UnicodeScript.INHERITED) {
                counts.merge(switch (sc) {
                    case HIRAGANA, KATAKANA, HAN -> "HAN_KANA";
                    default -> sc.name();
                }, 1, Integer::sum);
            }
            i += Character.charCount(cp);
        }
        String best = null;
        int bestCount = 0;
        for (var e : counts.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    /** Marker of {@link #singleScript}: the token mixes scripts. */
    private static final Character.UnicodeScript MIXED = Character.UnicodeScript.UNKNOWN;

    /** The one script of all the token's letters (kana folded into HAN), {@code null} if none, {@link #MIXED} if more. */
    private static Character.UnicodeScript singleScript(String token) {
        Character.UnicodeScript only = null;
        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            var sc = script(cp);
            if (sc != Character.UnicodeScript.COMMON && sc != Character.UnicodeScript.INHERITED) {
                if (sc == Character.UnicodeScript.HIRAGANA || sc == Character.UnicodeScript.KATAKANA) {
                    sc = Character.UnicodeScript.HAN;
                }
                if (only == null) only = sc;
                else if (only != sc) return MIXED;
            }
            i += Character.charCount(cp);
        }
        return only;
    }

    private static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x80) return false;
        }
        return true;
    }

    private static boolean hasAsciiLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            int c = s.charAt(i) | 0x20;
            if (c >= 'a' && c <= 'z') return true;
        }
        return false;
    }
}
