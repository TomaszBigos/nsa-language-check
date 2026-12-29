package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** {@link LowerCase#root} is {@code toLowerCase(Locale.ROOT)} — every BMP character, random text. */
class LowerCaseTest {

    @Test
    void everyBmpCharacterAloneAndInsideAWord() {
        for (int c = 0; c < 0x10000; c++) {
            int cc = c;
            String one = String.valueOf((char) c);
            assertEquals(one.toLowerCase(Locale.ROOT), LowerCase.root(one), () -> "U+" + Integer.toHexString(cc));
            String word = "ab" + one + "ę";
            assertEquals(word.toLowerCase(Locale.ROOT), LowerCase.root(word), () -> "U+" + Integer.toHexString(cc));
        }
    }

    @Test
    void alreadyLowercaseIsReturnedAsIs() {
        for (String w : new String[]{"", "zażółć", "москва", "ελληνικά", "東京", "a1-b"}) {
            assertSame(w, LowerCase.root(w), w);
        }
        // a final sigma context, dotted capital I, a supplementary letter: the JDK decides
        for (String w : new String[]{"ΟΔΟΣ", "İstanbul", "𐐀𐐁", "a\uD801", "\uDC00b", "KelvinK"}) {
            assertEquals(w.toLowerCase(Locale.ROOT), LowerCase.root(w), w);
        }
    }

    @Test
    void randomStringsEqualTheJdk() {
        var rnd = new Random(11);
        char[] pool = "aAzZąĄęĘłŁóÓ ΣσςΑαДдİıſKK𐐀ǅǄǆßẞ1-".toCharArray();
        for (int t = 0; t < 200_000; t++) {
            var sb = new StringBuilder();
            int len = rnd.nextInt(8);
            for (int i = 0; i < len; i++) {
                sb.append(rnd.nextInt(4) == 0 ? (char) rnd.nextInt(0x10000) : pool[rnd.nextInt(pool.length)]);
            }
            String s = sb.toString();
            assertEquals(s.toLowerCase(Locale.ROOT), LowerCase.root(s), s);
        }
    }
}
