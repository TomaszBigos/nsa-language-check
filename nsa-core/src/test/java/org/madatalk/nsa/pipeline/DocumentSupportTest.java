package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DocumentSupportTest {

    /**Set.of/Map.of audit: the report tally iterates in key order, whatever order it was filled in. */
    @Test
    void sortedTallyIteratesInKeyOrder() {
        var filled = new LinkedHashMap<String, Integer>();
        for (String key : List.of("ru", "en", "pl", "de", "sk", "cs")) filled.put(key, key.length());
        var tally = DocumentSupport.sortedTally(filled);
        assertEquals(List.of("cs", "de", "en", "pl", "ru", "sk"), List.copyOf(tally.keySet()));
        assertEquals(filled, tally);
        assertEquals(List.of("HAN_KANA", "LATIN"),
                List.copyOf(DocumentSupport.sortedTally(Map.of("LATIN", 9, "HAN_KANA", 2)).keySet()));
        assertThrows(UnsupportedOperationException.class, () -> tally.put("fr", 1));
    }

    /**
     * {@code hasInvisible} (five {@code String.indexOf}) == the per-character scan, on Latin-1 and UTF-16
     * strings with each invisible character at the start, inside and at the end, and on random strings.
     */
    @Test
    void hasInvisibleEqualsTheCharacterScan() {
        char[] invisibles = {'​', '‌', '‍', '⁠', '﻿'};
        var bases = List.of("", "a", "zao ny lalàna", "Konstytucja Rzeczypospolitej Ąę", "日本国憲法", "x⁡y z");
        for (String base : bases) {
            assertEquals(scan(base), DocumentSupport.hasInvisible(base), base);
            assertSame(base, DocumentSupport.stripInvisible(base));
            for (char c : invisibles) {
                for (String t : List.of(c + base, base + c, base.isEmpty() ? "" + c : base.charAt(0) + "" + c + base.substring(1))) {
                    assertEquals(true, DocumentSupport.hasInvisible(t), t);
                    assertEquals(base, DocumentSupport.stripInvisible(t));
                }
            }
        }
        var random = new java.util.Random(7);
        for (int k = 0; k < 20_000; k++) {
            var sb = new StringBuilder();
            for (int i = random.nextInt(40); i > 0; i--) {
                sb.append(random.nextInt(8) == 0 ? (char) (0x2000 + random.nextInt(0x70))
                        : random.nextInt(50) == 0 ? '﻿' : (char) random.nextInt(0x300));
            }
            String t = sb.toString();
            assertEquals(scan(t), DocumentSupport.hasInvisible(t), t);
        }
    }

    private static boolean scan(String t) {
        for (int i = 0; i < t.length(); i++) {
            if (DocumentSupport.isInvisible(t.charAt(i))) return true;
        }
        return false;
    }

    /** No code point below SPACELESS_FROM is of a spaceless script; the weight = the full scan. */
    @Test
    void tokenWeightSkipsOnlyNonSpacelessUnits() {
        for (int cp = 0; cp < DocumentSupport.SPACELESS_FROM; cp++) {
            switch (Scripts.script(cp)) {
                case HAN, HIRAGANA, KATAKANA, THAI, LAO, KHMER, MYANMAR -> throw new AssertionError("U+" + Integer.toHexString(cp));
                default -> { }
            }
        }
        var random = new java.util.Random(13);
        char[] pool = "aZ ąłЖж日本語ひらカタไทยລາວខ្មែរမြန်\u0dff\u0e00\ud840\udc00".toCharArray();
        for (int k = 0; k < 20_000; k++) {
            var sb = new StringBuilder();
            for (int i = random.nextInt(30); i > 0; i--) sb.append(pool[random.nextInt(pool.length)]);
            String t = sb.toString();
            assertEquals(fullWeight(t), DocumentSupport.tokenWeight(t), t);
        }
    }

    private static int fullWeight(String token) {
        int spaceless = 0;
        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            switch (Scripts.script(cp)) {
                case HAN, HIRAGANA, KATAKANA, THAI, LAO, KHMER, MYANMAR -> spaceless++;
                default -> { }
            }
            i += Character.charCount(cp);
        }
        return spaceless == 0 ? 1 : Math.max(1, (spaceless + 1) / 2);
    }
}
