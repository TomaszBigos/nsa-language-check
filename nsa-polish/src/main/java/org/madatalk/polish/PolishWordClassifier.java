package org.madatalk.polish;

import org.madatalk.nsa.DictionaryLookup;
import org.madatalk.nsa.LowerCase;
import org.madatalk.polish.model.ClassifyResponse;
import org.madatalk.polish.model.ClassifyResponse.Via;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.polish.model.Verdict;

import java.util.List;
import org.madatalk.nsa.pipeline.CategoryPools;
import org.madatalk.nsa.pipeline.Confusables;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;

/**
 * The stages of one Polish word, in order; the first that decides returns ({@code via} names it). The order matters:
 * <ol>
 *   <li>WHITELIST: closed-class forms;</li>
 *   <li>DICTIONARY: a PoliMorf form is Polish by definition;</li>
 *   <li>FOREIGN_DICT: an exact form of the foreign lists (built without PoliMorf collisions) is foreign;</li>
 *   <li>CATEGORY_DATASET: curated words PoliMorf lacks ("paczkomat"); after FOREIGN_DICT, whose curated loanwords
 *       ("malware", "firewall") also stand in the dataset;</li>
 *   <li>ROUTER, first half: an ordinary short word (no digit, no confusable letter) carries no signal and abstains;
 *       short words with a digit or a confusable letter ("dh1", "рzu") go on to the next two stages first;</li>
 *   <li>HOMOGLYPH: Cyrillic/Greek look-alikes inside a Latin word that, normalized, give a Polish word or a brand;</li>
 *   <li>BRAND_TYPOSQUAT: within distance of a brand ("allegr0"), before TYPO so the security verdict wins;</li>
 *   <li>ROUTER, second half: the remaining short words abstain (too short for the matchers to carry signal);</li>
 *   <li>TYPO: within edit distance of a category-dataset word;</li>
 *   <li>NSA: fits at least min-fits categories = POLISH, else NON_POLISH (non-Latin script) or NEUTRAL.</li>
 * </ol>
 */
final class PolishWordClassifier {

    private final PolishResources data;
    private final CategoryPools pools;
    private final int shortMaxLen;
    private final boolean foreignDict;
    private final boolean homoglyph;
    private final boolean brandTyposquat;
    private final int brandMaxDistance;
    private final boolean typo;
    private final int typoMaxDistance;
    private final int minFits;

    PolishWordClassifier(PolishConfig cfg, PolishResources data, CategoryPools pools) {
        this.data = data;
        this.pools = pools;
        this.shortMaxLen = cfg.integer("router.short-max-len");
        this.foreignDict = cfg.bool("foreign-dict");
        this.homoglyph = cfg.bool("homoglyph");
        this.brandTyposquat = cfg.bool("brand-typosquat");
        this.brandMaxDistance = cfg.integer("brand-typosquat.max-distance");
        this.typo = cfg.bool("typo");
        this.typoMaxDistance = cfg.integer("typo.max-distance");
        this.minFits = cfg.integer("nsa.min-fits");
    }

    /**
     * @param foreign  the dictionary FOREIGN_DICT consults (the document path picks it per occurrence)
     * @param firstFit document path: NSA stops at min-fits categories and lists none
     */
    ClassifyResponse classify(String word, MatcherKind kind, ForeignWordDictionary foreign, boolean firstFit) {
        long t0 = System.currentTimeMillis();
        String input = LowerCase.root(DocumentSupport.stripInvisible(word).trim());
        MatcherKind chosen = MatcherKind.orDefault(kind);

        if (data.functionWords.contains(input)) return decided(input, Verdict.POLISH, chosen, t0, Via.WHITELIST, null);
        if (data.polimorf.isForm(input)) return decided(input, Verdict.POLISH, chosen, t0, Via.DICTIONARY, null);
        if (foreignDict && foreign.containsKey(input)) {
            return decided(input, Verdict.NON_POLISH, chosen, t0, Via.FOREIGN_DICT, null);
        }
        if (data.categoryWords.contains(input)) return decided(input, Verdict.POLISH, chosen, t0, Via.CATEGORY_DATASET, null);

        boolean shortWord = input.length() <= shortMaxLen;
        boolean homoglyphCandidate = Confusables.isCandidate(input);
        if (shortWord && !hasDigit(input) && !homoglyphCandidate) return routed(input, chosen, t0);
        if (homoglyph && homoglyphCandidate) {
            String target = homoglyphTarget(input);
            if (target != null) return decided(input, Verdict.HOMOGLYPH, chosen, t0, Via.HOMOGLYPH, target);
        }
        if (brandTyposquat) {
            String brand = PolishBrands.typosquatOf(input, data.brands, brandMaxDistance);
            if (brand != null) return decided(input, Verdict.BRAND_TYPOSQUAT, chosen, t0, Via.BRAND_TYPOSQUAT, brand);
        }
        if (shortWord) return routed(input, chosen, t0);
        if (typo) {
            var nearest = DictionaryLookup.nearest(input, typoMaxDistance, true, data.language, data.source);
            if (nearest != null) {
                return decided(input, Verdict.TYPO, chosen, t0, Via.TYPO, nearest.entry().word());
            }
        }

        List<String> fits = firstFit ? pools.fitsFirst(input, chosen, minFits) : pools.fitsAll(input, chosen);
        Verdict verdict = fits.size() >= minFits ? Verdict.POLISH
                : hasNonLatinScript(input) ? Verdict.NON_POLISH : Verdict.NEUTRAL;
        return new ClassifyResponse(input, verdict, fits.size(),
                firstFit ? List.of() : fits.stream().limit(10).toList(), chosen,
                System.currentTimeMillis() - t0, Via.NSA);
    }

    /**
     * The word the confusable-normalized word resolves to ("kоmputer" with Cyrillic о: "komputer"): a PoliMorf form
     * (exactly), else a brand within the brand distance, else a category-dataset word within the typo distance;
     * null when it resolves to nothing.
     */
    private String homoglyphTarget(String word) {
        String normalized = Confusables.normalize(word);
        if (data.polimorf.isForm(normalized)) return normalized;
        String brand = PolishBrands.firstBrandWithin(normalized, data.brands, brandMaxDistance);
        if (brand != null) return brand;
        var nearest = DictionaryLookup.nearest(normalized, typoMaxDistance, false, data.language, data.source);
        return nearest == null ? null : nearest.entry().word();
    }

    private static ClassifyResponse decided(String input, Verdict verdict, MatcherKind chosen, long t0, Via via,
                                            String suggestion) {
        long latency = System.currentTimeMillis() - t0;
        return suggestion == null
                ? new ClassifyResponse(input, verdict, 0, List.of(), chosen, latency, via)
                : new ClassifyResponse(input, verdict, 0, List.of(), chosen, latency, via, suggestion);
    }

    private static ClassifyResponse routed(String input, MatcherKind chosen, long t0) {
        Verdict v = hasNonLatinScript(input) ? Verdict.NON_POLISH : Verdict.NEUTRAL;
        return decided(input, v, chosen, t0, Via.ROUTER, null);
    }

    private static boolean hasDigit(String word) {
        return word.chars().anyMatch(Character::isDigit);
    }

    /** A character beyond Latin Extended-B (U+024F). */
    static boolean hasNonLatinScript(String word) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (cp > 0x024F) return true;
            i += Character.charCount(cp);
        }
        return false;
    }
}
