package org.madatalk.malagasy;

import org.madatalk.nsa.LowerCase;
import org.madatalk.malagasy.model.MalagasyClassifyResponse;
import org.madatalk.malagasy.model.MalagasyClassifyResponse.Via;
import org.madatalk.malagasy.model.MalagasyVerdict;
import org.madatalk.nsa.pipeline.MatcherKind;

import java.util.List;
import org.madatalk.nsa.pipeline.CategoryPools;
import org.madatalk.nsa.pipeline.Confusables;

/**
 * The stages of one Malagasy word, in order; the first that decides returns ({@code via} names it):
 * <ol>
 *   <li>WHITELIST: closed-class forms;</li>
 *   <li>SHORT_FOREIGN: short English words never attested in Malagasy, before the category set (which calls "the"
 *       "tea"); a document skips it for capitalized mid-sentence words (names and acronyms);</li>
 *   <li>CATEGORY_DATASET, DICTIONARY, LEGAL: the vocabulary;</li>
 *   <li>MORPHOLOGY, AFFIX: the word derives from a known one (compound mutation, tense and voice affixes); before
 *       FOREIGN_DICT, because short Malagasy linking forms collide with the foreign lists;</li>
 *   <li>FOREIGN_DICT: an exact form of the foreign lists;</li>
 *   <li>HOMOGLYPH, BRAND_TYPOSQUAT: character swaps; before the router, because the targets are short ("amin",
 *       "ary");</li>
 *   <li>ROUTER: a short word without confusable letters abstains;</li>
 *   <li>NSA: fits at least min-fits categories = MALAGASY, else NEUTRAL.</li>
 * </ol>
 */
final class MalagasyWordClassifier {

    private final MalagasyResources data;
    private final CategoryPools pools;
    private final boolean morphology;
    private final int morphologyMinLen;
    private final boolean affixes;
    private final int affixMinLen;
    private final int affixMinStem;
    private final boolean homoglyph;
    private final int homoglyphMinLen;
    private final boolean brandTyposquat;
    private final int brandMaxDistance;
    private final int brandMinLen;
    private final int shortMaxLen;
    private final int minFits;

    MalagasyWordClassifier(MalagasyConfig cfg, MalagasyResources data, CategoryPools pools) {
        this.data = data;
        this.pools = pools;
        this.morphology = cfg.bool("morphology");
        this.morphologyMinLen = cfg.integer("morphology.min-len");
        this.affixes = cfg.bool("affixes");
        this.affixMinLen = cfg.integer("affixes.min-len");
        this.affixMinStem = cfg.integer("affixes.min-stem");
        this.homoglyph = cfg.bool("homoglyph");
        this.homoglyphMinLen = cfg.integer("homoglyph.min-len");
        this.brandTyposquat = cfg.bool("brand-typosquat");
        this.brandMaxDistance = cfg.integer("brand-typosquat.max-distance");
        this.brandMinLen = cfg.integer("brand-typosquat.min-len");
        this.shortMaxLen = cfg.integer("router.short-max-len");
        this.minFits = cfg.integer("nsa.min-fits");
    }

    /**
     * @param shortForeign whether SHORT_FOREIGN may decide
     * @param firstFit     document path: NSA stops at min-fits categories and lists none
     */
    MalagasyClassifyResponse classify(String word, MatcherKind kind, boolean shortForeign, boolean firstFit) {
        long t0 = System.currentTimeMillis();
        String input = LowerCase.root(word.trim());
        MatcherKind chosen = MatcherKind.orDefault(kind);

        if (data.functionWords.contains(input)) return decided(input, MalagasyVerdict.MALAGASY, chosen, t0, Via.WHITELIST, null);
        if (shortForeign && data.shortForeign.containsKey(input)) {
            return decided(input, MalagasyVerdict.NON_MALAGASY, chosen, t0, Via.SHORT_FOREIGN, null);
        }
        Via lexical = data.lexicon.get(input);
        if (lexical != null) return decided(input, MalagasyVerdict.MALAGASY, chosen, t0, lexical, null);
        if (morphology) {
            String base = MalagasyMorphology.resolve(input, morphologyMinLen, this::known);
            if (base != null) return decided(input, MalagasyVerdict.MALAGASY, chosen, t0, Via.MORPHOLOGY, base);
        }
        if (affixes) {
            String base = MalagasyMorphology.resolveAffix(input, affixMinLen, affixMinStem, this::known);
            if (base != null) return decided(input, MalagasyVerdict.MALAGASY, chosen, t0, Via.AFFIX, base);
        }
        if (data.foreignWords.containsKey(input)) {
            return decided(input, MalagasyVerdict.NON_MALAGASY, chosen, t0, Via.FOREIGN_DICT, null);
        }
        if (homoglyph) {
            String target = homoglyphTarget(input);
            if (target != null) return decided(input, MalagasyVerdict.HOMOGLYPH, chosen, t0, Via.HOMOGLYPH, target);
        }
        if (brandTyposquat) {
            String brand = MalagasyBrands.typosquatOf(input, data.brands, data.leetOnlyBrands, brandMaxDistance, brandMinLen);
            if (brand != null) return decided(input, MalagasyVerdict.BRAND_TYPOSQUAT, chosen, t0, Via.BRAND_TYPOSQUAT, brand);
        }
        if (input.length() <= shortMaxLen && !isHomoglyphCandidate(input, homoglyphMinLen)) {
            return decided(input, MalagasyVerdict.NEUTRAL, chosen, t0, Via.ROUTER, null);
        }

        var fits = firstFit ? pools.fitsFirst(input, chosen, minFits) : pools.fitsAll(input, chosen);
        var verdict = fits.size() >= minFits ? MalagasyVerdict.MALAGASY : MalagasyVerdict.NEUTRAL;
        return new MalagasyClassifyResponse(input, verdict, fits.size(),
                firstFit ? List.of() : fits.stream().limit(10).toList(), chosen,
                System.currentTimeMillis() - t0, Via.NSA);
    }

    /**
     * Whether the word looks like a character swap at all (confusable letters in a Latin word). The length floor
     * keeps one- and two-letter Greek and Bulgarian words ("να" normalizes to "va") from hitting the whitelist.
     */
    static boolean isHomoglyphCandidate(String word, int minLen) {
        return word.length() >= minLen && Confusables.isCandidate(word);
    }

    /**
     * The known word the token becomes only after undoing the swap (exactly, possibly through the compound
     * morphology), or null. Exact, not by edit distance: this pipeline has no typo stage.
     */
    private String homoglyphTarget(String word) {
        if (!isHomoglyphCandidate(word, homoglyphMinLen)) return null;
        String normalized = Confusables.normalize(word);
        if (normalized.equals(word)) return null;
        if (known(normalized) || data.functionWords.contains(normalized)) return normalized;
        if (morphology && normalized.length() >= morphologyMinLen
                && MalagasyMorphology.resolve(normalized, morphologyMinLen, this::known) != null) {
            return normalized;
        }
        return null;
    }

    /** A word of the vocabulary (the base-form check of MORPHOLOGY and AFFIX). */
    private boolean known(String word) {
        return data.lexicon.containsKey(word);
    }

    private static MalagasyClassifyResponse decided(String input, MalagasyVerdict verdict, MatcherKind chosen, long t0,
                                                    Via via, String suggestion) {
        long latency = System.currentTimeMillis() - t0;
        return suggestion == null
                ? new MalagasyClassifyResponse(input, verdict, 0, List.of(), chosen, latency, via)
                : new MalagasyClassifyResponse(input, verdict, 0, List.of(), chosen, latency, via, suggestion);
    }
}
