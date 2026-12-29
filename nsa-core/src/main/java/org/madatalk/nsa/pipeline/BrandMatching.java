package org.madatalk.nsa.pipeline;

import org.madatalk.nsa.DictionaryLookup;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Brand-name matching: typosquats ("allegr0", "telrna") and the brand a normalized homoglyph word resolves to. Pure
 * functions over {@link BrandTokens}; the Polish pipeline and the data-driven language pipeline use them (the Malagasy
 * pipeline has its own rules for brands that are ordinary words).
 */
public final class BrandMatching {

    /** Leetspeak digits used in typosquat domains ("allegr0", "a11egro"); applied only inside the brand check. */
    private static final String LEET_DIGITS = "013457";
    private static final String LEET_LETTERS = "oleast";
    /** DP row for the distance computations; a longer brand gets its own row inside distanceWithin. */
    private static final int DP_ROW = 33;

    private BrandMatching() {
    }

    /**
     * Single-word brand tokens of length &gt;= 3 from multi-word entries ("pko bp"). A word shared by several
     * entries ("bank" of "alior bank", "bank millennium") is a generic qualifier and dropped, unless it is a brand
     * entry of its own ("dhl" of "dhl" and "dhl parcel"): otherwise a correct "mbank" would be a typosquat of "bank".
     */
    public static Set<String> tokensOf(Set<String> brands) {
        var split = Pattern.compile("[^\\p{L}]+");
        var standalone = brands.stream()
                .map(b -> b.toLowerCase(Locale.ROOT))
                .filter(b -> split.split(b).length == 1)
                .collect(Collectors.toUnmodifiableSet());
        var entriesByToken = brands.stream()
                .flatMap(b -> split.splitAsStream(b.toLowerCase(Locale.ROOT)).distinct())
                .collect(Collectors.groupingBy(t -> t, Collectors.counting()));
        return brands.stream()
                .flatMap(b -> split.splitAsStream(b.toLowerCase(Locale.ROOT)))
                .distinct()
                .filter(t -> t.length() >= 3)
                .filter(t -> standalone.contains(t) || entriesByToken.getOrDefault(t, 0L) <= 1)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** {@code word} with its leetspeak digits replaced by letters; the word itself when it has none. */
    public static String normalizeLeetspeak(String word) {
        char[] out = null;
        for (int i = 0; i < word.length(); i++) {
            int k = LEET_DIGITS.indexOf(word.charAt(i));
            if (k < 0) continue;
            if (out == null) out = word.toCharArray();
            out[i] = LEET_LETTERS.charAt(k);
        }
        return out == null ? word : new String(out);
    }

    /** The brand {@code word} typosquats, or null; see {@link #nearestBrand(String, String, BrandTokens, int)}. */
    public static String typosquatOf(String word, BrandTokens brands, int maxDistance) {
        return nearestBrand(word, normalizeLeetspeak(word), brands, maxDistance);
    }

    /**
     * The nearest brand within {@code maxDistance} of the word or of its leetspeak form, or null. A word that IS a
     * brand is a mention, not a typosquat (null). The leetspeak form may be at distance 0 when it differs from the
     * word. An equal distance goes to the alphabetically first brand.
     */
    public static String nearestBrand(String word, String normalized, BrandTokens brands, int maxDistance) {
        boolean leeted = !normalized.equals(word);
        long wordMask = BrandTokens.mask(word);
        long normalizedMask = leeted ? BrandTokens.mask(normalized) : 0;
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        int[] dp = new int[DP_ROW];
        // only brands within the distance in length (the leetspeak form has the word's length)
        for (int p = brands.nearStart(word.length(), maxDistance), end = brands.nearEnd(word.length(), maxDistance);
             p < end; p++) {
            int i = brands.byLength(p);
            String brand = brands.get(i);
            if (brands.mayBeWithin(i, wordMask, maxDistance)) {
                int d = DictionaryLookup.distanceWithin(word, brand, maxDistance, dp);
                if (d == 0) return null;
                if (d <= maxDistance && closer(d, brand, bestDist, best)) {
                    best = brand;
                    bestDist = d;
                }
            }
            if (leeted && brands.mayBeWithin(i, normalizedMask, maxDistance)) {
                int d = DictionaryLookup.distanceWithin(normalized, brand, maxDistance, dp);
                if (d <= maxDistance && closer(d, brand, bestDist, best)) {
                    best = brand;
                    bestDist = d;
                }
            }
        }
        return best;
    }

    private static boolean closer(int d, String brand, int bestDist, String best) {
        return d < bestDist || (d == bestDist && brand.compareTo(best) < 0);
    }

    /** The alphabetically first brand within {@code maxDistance} of {@code normalized}, or null. */
    public static String firstBrandWithin(String normalized, BrandTokens brands, int maxDistance) {
        long mask = BrandTokens.mask(normalized);
        int[] dp = new int[DP_ROW];
        int first = -1;   // the scan goes by length; the tokens are sorted, so the smallest index wins
        for (int p = brands.nearStart(normalized.length(), maxDistance), end = brands.nearEnd(normalized.length(), maxDistance);
             p < end; p++) {
            int i = brands.byLength(p);
            if ((first < 0 || i < first) && brands.mayBeWithin(i, mask, maxDistance)
                    && DictionaryLookup.distanceWithin(normalized, brands.get(i), maxDistance, dp) <= maxDistance) {
                first = i;
            }
        }
        return first < 0 ? null : brands.get(first);
    }
}
