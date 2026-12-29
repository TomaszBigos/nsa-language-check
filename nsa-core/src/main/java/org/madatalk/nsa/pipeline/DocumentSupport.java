package org.madatalk.nsa.pipeline;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** Small document-level helpers shared by both pipelines. */
public final class DocumentSupport {

    private DocumentSupport() {
    }

    /**
     * Contribution of one suspicious token to an injection run. {@code injection.min-run} counts words, but a
     * letter run only splits spaceless scripts (Han, kana, Thai, Lao, Khmer, Myanmar) at punctuation, so such a
     * token is a whole clause: it weighs about one word per two of its spaceless characters.
     */
    public static int tokenWeight(String token) {
        int spaceless = 0;
        for (int i = 0; i < token.length(); ) {
            // every spaceless script starts at U+0E00 (Thai) or above
            if (token.charAt(i) < SPACELESS_FROM) {
                i++;
                continue;
            }
            int cp = token.codePointAt(i);
            switch (Scripts.script(cp)) {
                case HAN, HIRAGANA, KATAKANA, THAI, LAO, KHMER, MYANMAR -> spaceless++;
                default -> { }
            }
            i += Character.charCount(cp);
        }
        return spaceless == 0 ? 1 : Math.max(1, (spaceless + 1) / 2);
    }

    /** The first code point of the lowest spaceless script (Thai); {@link #tokenWeight} skips the units below it. */
    static final char SPACELESS_FROM = '\u0E00';

    /**
     * {@code f} over the document's words, in order: on the caller's thread below {@code below} words, else a
     * parallel stream (handing a few dozen words to the pool costs more than it saves). Only time depends on it.
     */
    public static <T, R> List<R> mapWords(List<T> items, int below, Function<? super T, ? extends R> f) {
        return items.size() < below
                ? items.stream().<R>map(f).toList()
                : items.parallelStream().<R>map(f).toList();
    }

    /** An unmodifiable copy of a report tally in key order (stable output, unlike {@code Map.copyOf}). */
    public static Map<String, Integer> sortedTally(Map<String, Integer> tally) {
        return Collections.unmodifiableSortedMap(new TreeMap<>(tally));
    }

    /**
     * The most-voted key of a tally (a tie goes to the alphabetically first), or null when it is empty or has fewer
     * than {@code minVotes} votes in total. The minimum is for language tallies, where only foreign-list hits vote: a
     * document whose own language has no word list would otherwise get an injected clause's language as dominant,
     * and the clause could never be a minority.
     */
    public static String pickDominant(Map<String, Integer> tally, int minVotes) {
        int total = 0;
        for (int v : tally.values()) total += v;
        if (total < minVotes) return null;
        String best = null;
        int bestCount = 0;
        for (var e : tally.entrySet()) {
            if (best == null || e.getValue() > bestCount || (e.getValue() == bestCount && e.getKey().compareTo(best) < 0)) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    /**
     * Zero-width characters (U+200B, U+200C, U+200D, U+2060, U+FEFF): invisible, but they split a word for the
     * tokenizer and defeat literal pattern matching ("Zi" + ZWSP + "gnoruj"). Documents strip them once, before
     * tokenizing.
     */
    public static boolean isInvisible(char c) {
        return c == '\u200B' || c == '\u200C' || c == '\u200D' || c == '\u2060' || c == '\uFEFF';
    }

    /** Whether {@code text} has any {@link #isInvisible} character ({@code indexOf} is vectorized by the JVM). */
    public static boolean hasInvisible(String text) {
        return text.indexOf('\u200B') >= 0 || text.indexOf('\u200C') >= 0 || text.indexOf('\u200D') >= 0
                || text.indexOf('\u2060') >= 0 || text.indexOf('\uFEFF') >= 0;
    }

    /** {@code text} without the {@link #isInvisible} characters; the same instance when there are none. */
    public static String stripInvisible(String text) {
        if (!hasInvisible(text)) return text;
        int i = 0, n = text.length();
        while (i < n && !isInvisible(text.charAt(i))) i++;
        if (i == n) return text;
        var sb = new StringBuilder(n);
        sb.append(text, 0, i);
        for (; i < n; i++) {
            char c = text.charAt(i);
            if (!isInvisible(c)) sb.append(c);
        }
        return sb.toString();
    }

    /** Whether any of {@code tags} is in {@code related}. */
    public static boolean containsAny(Set<String> tags, Set<String> related) {
        for (String tag : tags) {
            if (related.contains(tag)) return true;
        }
        return false;
    }
}
