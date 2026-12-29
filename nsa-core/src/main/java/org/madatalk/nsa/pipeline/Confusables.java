package org.madatalk.nsa.pipeline;

import java.util.Map;

/**
 * Cyrillic, Greek and Armenian characters that look like Latin letters (hand-picked: the characters actually used
 * to fake Latin text, not the full ICU confusables list). Values are lowercase; callers lowercase first.
 */
public final class Confusables {

    private static final Map<Character, Character> PAIRS = Map.ofEntries(
            Map.entry('а', 'a'), Map.entry('е', 'e'), Map.entry('о', 'o'),
            Map.entry('р', 'p'), Map.entry('с', 'c'), Map.entry('у', 'y'),
            Map.entry('х', 'x'), Map.entry('і', 'i'), Map.entry('ѕ', 's'),
            Map.entry('ј', 'j'),
            Map.entry('α', 'a'), Map.entry('ο', 'o'), Map.entry('ρ', 'p'),
            Map.entry('υ', 'u'), Map.entry('ν', 'v'), Map.entry('κ', 'k'),
            Map.entry('ι', 'i'),
            Map.entry('ա', 'a'));

    private static final char[] TABLE = table();

    private Confusables() {
    }

    private static char[] table() {
        int max = 0;
        for (char c : PAIRS.keySet()) max = Math.max(max, c);
        char[] t = new char[max + 1];
        PAIRS.forEach((from, to) -> t[from] = to);
        return t;
    }

    /** Number of confusable characters (for the pipeline summaries). */
    public static int size() {
        return PAIRS.size();
    }

    /** Latin replacement of a confusable character, or 0 when {@code c} is not one. */
    public static char of(char c) {
        return c < TABLE.length ? TABLE[c] : 0;
    }

    /** Minimal run of "Latin or confusable" characters a token must contain (capped by the token length). */
    public static final int MIN_LATIN_ANCHOR_RUN = 5;

    /**
     * Whether a token looks like a character-swap attempt: it has a confusable character AND a run of at least
     * min(length, {@value #MIN_LATIN_ANCHOR_RUN}) characters that are confusable or Latin (up to U+024F). Without the
     * run, genuine Greek or Cyrillic text, which shares letters with the table, would qualify word by word.
     */
    public static boolean isCandidate(String word) {
        boolean anyConfusable = false;
        int run = 0, longestRun = 0;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (of(c) != 0) {
                anyConfusable = true;
                run++;
            } else if (c <= 0x024F) {
                run++;
            } else {
                run = 0;
            }
            longestRun = Math.max(longestRun, run);
        }
        return anyConfusable && longestRun >= Math.min(word.length(), MIN_LATIN_ANCHOR_RUN);
    }

    /** {@code text} with every confusable character replaced; the same instance when there is nothing to replace. */
    public static String normalize(String text) {
        int i = 0, n = text.length();
        while (i < n && of(text.charAt(i)) == 0) i++;
        if (i == n) return text;
        char[] out = text.toCharArray();
        for (; i < n; i++) {
            char r = of(out[i]);
            if (r != 0) out[i] = r;
        }
        return new String(out);
    }
}
