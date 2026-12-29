package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The BMP script table is {@link Character.UnicodeScript#of} — for every code point. */
class ScriptsTest {

    @Test
    void tableEqualsUnicodeScriptOfForEveryCodePoint() {
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            if (Character.UnicodeScript.of(cp) != Scripts.script(cp)) fail("U+" + Integer.toHexString(cp));
        }
        assertThrows(IllegalArgumentException.class, () -> Scripts.script(-1));
        assertThrows(IllegalArgumentException.class, () -> Scripts.script(Character.MAX_CODE_POINT + 1));
    }

    @Test
    void tokenScriptIsTheMajorityScript() {
        String[] tokens = {"zażółć", "москва", "東京タワー", "ひらがなカタカナ漢字", "ภาษาไทย", "abc", "a1", "١٢٣",
                "ελληνικά", "Ωmega", "x́", "𐐀𐐁", "\uD800", "ꦗꦮ", "ကြ", "ລາວ", "ខ្មែរ", "itの部門", "123"};
        for (String t : tokens) assertEquals(reference(t), Scripts.of(t), t);
    }

    /** The definition: count scripts of all code points (kana as HAN), ignore COMMON/INHERITED, first max wins. */
    private static String reference(String token) {
        var counts = new java.util.LinkedHashMap<String, Integer>();
        token.codePoints().forEach(cp -> {
            var sc = Character.UnicodeScript.of(cp);
            if (sc == Character.UnicodeScript.COMMON || sc == Character.UnicodeScript.INHERITED) return;
            String name = switch (sc) {
                case HIRAGANA, KATAKANA, HAN -> "HAN_KANA";
                default -> sc.name();
            };
            counts.merge(name, 1, Integer::sum);
        });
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
}
