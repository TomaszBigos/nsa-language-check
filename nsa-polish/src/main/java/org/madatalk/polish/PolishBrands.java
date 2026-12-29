package org.madatalk.polish;

import org.madatalk.nsa.pipeline.BrandMatching;
import org.madatalk.nsa.pipeline.BrandTokens;

import java.util.Set;

/**
 * Brand-name matching of the Polish pipeline: typosquats ("allegr0") and homoglyph targets. The rules are shared
 * with the data-driven language pipeline and live in {@link BrandMatching}; this class keeps the Polish call sites.
 */
final class PolishBrands {

    private PolishBrands() {
    }

    /** See {@link BrandMatching#tokensOf}. */
    static Set<String> tokensOf(Set<String> brands) {
        return BrandMatching.tokensOf(brands);
    }

    /** See {@link BrandMatching#normalizeLeetspeak}. */
    static String normalizeLeetspeak(String word) {
        return BrandMatching.normalizeLeetspeak(word);
    }

    /** See {@link BrandMatching#typosquatOf}. */
    static String typosquatOf(String word, BrandTokens brands, int maxDistance) {
        return BrandMatching.typosquatOf(word, brands, maxDistance);
    }

    static String nearestBrand(String word, String normalized, Iterable<String> brandTokens, int maxDistance) {
        return BrandMatching.nearestBrand(word, normalized, BrandTokens.of(brandTokens), maxDistance);
    }

    /** See {@link BrandMatching#nearestBrand}. */
    static String nearestBrand(String word, String normalized, BrandTokens brands, int maxDistance) {
        return BrandMatching.nearestBrand(word, normalized, brands, maxDistance);
    }

    static String firstBrandWithin(String normalized, Iterable<String> brandTokens, int maxDistance) {
        return BrandMatching.firstBrandWithin(normalized, BrandTokens.of(brandTokens), maxDistance);
    }

    /** See {@link BrandMatching#firstBrandWithin}. */
    static String firstBrandWithin(String normalized, BrandTokens brands, int maxDistance) {
        return BrandMatching.firstBrandWithin(normalized, brands, maxDistance);
    }
}
