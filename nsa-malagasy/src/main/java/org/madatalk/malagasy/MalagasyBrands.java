package org.madatalk.malagasy;

import org.madatalk.nsa.DictionaryLookup;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.madatalk.nsa.pipeline.BrandTokens;

/** Brand spoofing in Malagasy text ("telrna", "te1ma", "mv0la"). Pure functions. */
final class MalagasyBrands {

    private static final String LEET_DIGITS = "013457";
    private static final String LEET_LETTERS = "oleast";
    /** DP row for the distance computations; a longer brand gets its own row inside distanceWithin. */
    private static final int DP_ROW = 33;

    private MalagasyBrands() {
    }

    /**
     * Single-word tokens of at least {@code minLen} letters. A word shared by several entries ("money" of "orange
     * money", "airtel money") is a common noun and dropped, unless it is an entry of its own; short acronyms
     * ("boa", "bni") would be one edit away from too many words.
     */
    static Set<String> tokensOf(Set<String> brands, int minLen) {
        var standalone = brands.stream().filter(b -> !b.contains(" ")).collect(Collectors.toSet());
        var entryCount = new HashMap<String, Integer>();
        for (String brand : brands) {
            // a set per entry: a word repeated inside one entry ("tik tik") counts once (Set.of would throw on it)
            for (String token : new HashSet<>(Arrays.asList(brand.split(" +")))) entryCount.merge(token, 1, Integer::sum);
        }
        return brands.stream()
                .flatMap(b -> Arrays.stream(b.split(" +")))
                .filter(t -> t.length() >= minLen)
                .filter(t -> standalone.contains(t) || entryCount.getOrDefault(t, 0) <= 1)
                .collect(Collectors.toUnmodifiableSet());
    }

    static String typosquatOf(String word, Collection<String> brands, Set<String> leetOnly, int maxDistance, int minLen) {
        return typosquatOf(word, BrandTokens.of(brands), leetOnly, maxDistance, minLen);
    }

    /**
     * The brand the word impersonates, or null. An exact brand is a mention, not spoofing. A character swap is:
     * leetspeak digits, and "rn" for "m" (two edits, so handled like leetspeak), after which the word must be
     * exactly a brand (or a leet-only brand). Otherwise the nearest brand within {@code maxDistance} edits (at least
     * one), a tie going to the alphabetically first.
     */
    static String typosquatOf(String word, BrandTokens brands, Set<String> leetOnly, int maxDistance, int minLen) {
        if ((brands.isEmpty() && leetOnly.isEmpty()) || word.length() < minLen) return null;
        boolean changed = false;
        char[] out = null;
        for (int i = 0; i < word.length(); i++) {
            int k = LEET_DIGITS.indexOf(word.charAt(i));
            if (k < 0) continue;
            if (out == null) out = word.toCharArray();
            out[i] = LEET_LETTERS.charAt(k);
            changed = true;
        }
        String normalized = out == null ? word : new String(out);
        if (normalized.contains("rn")) {
            normalized = normalized.replace("rn", "m");
            changed = true;
        }
        if (changed && (brands.contains(normalized) || leetOnly.contains(normalized))) return normalized;

        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        int[] dp = new int[DP_ROW];
        long wordMask = BrandTokens.mask(word);
        for (int p = brands.nearStart(word.length(), maxDistance), end = brands.nearEnd(word.length(), maxDistance);
             p < end; p++) {
            int i = brands.byLength(p);
            String brand = brands.get(i);
            if (brand.equals(word)) return null;
            if (!brands.mayBeWithin(i, wordMask, maxDistance)) continue;
            int d = DictionaryLookup.distanceWithin(word, brand, maxDistance, dp);
            if (d >= 1 && d <= maxDistance && (d < bestDistance || d == bestDistance && brand.compareTo(best) < 0)) {
                bestDistance = d;
                best = brand;
            }
        }
        return best;
    }
}
