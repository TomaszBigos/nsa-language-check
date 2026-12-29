package org.madatalk.language;

import org.madatalk.language.model.Verdict;
import org.madatalk.language.model.Via;
import org.madatalk.language.model.WordResult;
import org.madatalk.nsa.DictionaryLookup;
import org.madatalk.nsa.LowerCase;
import org.madatalk.nsa.pipeline.BrandMatching;
import org.madatalk.nsa.pipeline.CategoryPools;
import org.madatalk.nsa.pipeline.Confusables;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.MatcherKind;
import org.madatalk.nsa.pipeline.Scripts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The steps of one word, in the order of the {@code stages} key; the first that decides returns ({@code via} names
 * it), NSA closes the chain. The built-in steps:
 * <ul>
 *   <li>{@code whitelist}: a function word of the language;</li>
 *   <li>{@code dictionary}: a word of {@code dictionary.txt};</li>
 *   <li>{@code category-dataset}: a word of the category dataset;</li>
 *   <li>{@code affix}: the word minus up to {@code affix.max-strips} endings of {@code suffixes.txt} is a listed
 *       word, at least {@code affix.min-stem} letters long (agglutinative languages); not in the default order;</li>
 *   <li>{@code foreign-dict}: an exact form of the foreign word lists (after the language's own lists: a word both
 *       lists know is the language's own — keep the foreign lists free of it);</li>
 *   <li>{@code router-plain}: an ordinary short word (no digit, no confusable letter) carries no signal and abstains;
 *       short words with a digit or a confusable letter go on to the next two steps first;</li>
 *   <li>{@code homoglyph}: look-alike letters of another script inside a Latin word that, normalized, give a word of
 *       the language or a brand;</li>
 *   <li>{@code brand-typosquat}: within distance of a brand ("allegr0"), not the brand itself;</li>
 *   <li>{@code router}: the remaining short words abstain;</li>
 *   <li>{@code typo}: within edit distance of a dataset word;</li>
 *   <li>NSA (always last): fits at least min-fits categories = NATIVE, else FOREIGN when the word is in another
 *       script, else NEUTRAL.</li>
 * </ul>
 * A step whose switch is off ({@code foreign-dict}, {@code homoglyph}, {@code brand-typosquat}, {@code typo}) is
 * skipped wherever it stands. The default order is that of the Polish pipeline with the language's own lists first,
 * as in the Malagasy one.
 */
final class LanguageWordClassifier {

    static final String DEFAULT_STAGES =
            "whitelist,dictionary,category-dataset,foreign-dict,router-plain,homoglyph,brand-typosquat,router,typo";

    private final LanguageResources data;
    private final CategoryPools pools;
    private final int shortMaxLen;
    private final boolean brandTyposquat;
    private final int brandMaxDistance;
    private final int typoMaxDistance;
    private final int minFits;
    private final WordStage[] stages;
    private final List<String> stageNames;

    LanguageWordClassifier(LanguageConfig cfg, LanguageResources data, CategoryPools pools,
                           List<WordStageProvider> providers) {
        this.data = data;
        this.pools = pools;
        this.shortMaxLen = cfg.integer("router.short-max-len");
        this.brandTyposquat = cfg.bool("brand-typosquat");
        this.brandMaxDistance = cfg.integer("brand-typosquat.max-distance");
        this.typoMaxDistance = cfg.integer("typo.max-distance");
        this.minFits = cfg.integer("nsa.min-fits");

        Map<String, WordStageProvider> byName = new LinkedHashMap<>();
        for (var p : providers) {
            if (!p.name().matches("[a-z0-9][a-z0-9-]*")) throw new IllegalArgumentException("stage name: " + p.name());
            if (byName.put(p.name(), p) != null) throw new IllegalArgumentException("two stages named " + p.name());
        }
        var built = new ArrayList<WordStage>();
        var names = new ArrayList<String>();
        for (String raw : cfg.string("stages").split(",")) {
            String name = raw.trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) continue;
            if (names.contains(name)) throw new IllegalArgumentException("stage listed twice: " + name);
            WordStage s = builtIn(name, cfg);
            if (s == null && !BUILT_IN.contains(name)) {
                var p = byName.get(name);
                if (p == null) {
                    throw new IllegalArgumentException("unknown stage '" + name + "' (built-in: " + BUILT_IN
                            + ", providers: " + byName.keySet() + ")");
                }
                s = p.create(data);
            }
            names.add(name);
            if (s != null) built.add(s);
        }
        this.stages = built.toArray(WordStage[]::new);
        this.stageNames = List.copyOf(names);
    }

    static final Set<String> BUILT_IN = Set.of("whitelist", "dictionary", "category-dataset", "affix", "foreign-dict",
            "router-plain", "homoglyph", "brand-typosquat", "router", "typo");

    /** The built-in step, or null when the name is not built in or its switch is off. */
    private WordStage builtIn(String name, LanguageConfig cfg) {
        return switch (name) {
            case "whitelist" -> w -> data.functionWords.contains(w.text()) ? w.answer(Verdict.NATIVE, Via.WHITELIST, null) : null;
            case "dictionary" -> w -> data.dictionary.contains(w.text()) ? w.answer(Verdict.NATIVE, Via.DICTIONARY, null) : null;
            case "category-dataset" -> w -> data.categoryWords.contains(w.text())
                    ? w.answer(Verdict.NATIVE, Via.CATEGORY_DATASET, null) : null;
            case "affix" -> affix(data.lines("suffixes.txt"), cfg.integer("affix.min-stem"), cfg.integer("affix.max-strips"));
            case "foreign-dict" -> !cfg.bool("foreign-dict") ? null
                    : w -> data.foreignWords.containsKey(w.text()) ? w.answer(Verdict.FOREIGN, Via.FOREIGN_DICT, null) : null;
            case "router-plain" -> w -> w.shortWord() && !w.hasDigit() && !w.homoglyphCandidate() ? routed(w) : null;
            case "homoglyph" -> !cfg.bool("homoglyph") ? null : w -> {
                if (!w.homoglyphCandidate()) return null;
                String target = homoglyphTarget(w.text());
                return target == null ? null : w.answer(Verdict.HOMOGLYPH, Via.HOMOGLYPH, target);
            };
            case "brand-typosquat" -> !brandTyposquat ? null : w -> {
                String brand = BrandMatching.typosquatOf(w.text(), data.brands, brandMaxDistance);
                return brand == null ? null : w.answer(Verdict.BRAND_TYPOSQUAT, Via.BRAND_TYPOSQUAT, brand);
            };
            case "router" -> w -> w.shortWord() ? routed(w) : null;
            case "typo" -> !cfg.bool("typo") ? null : w -> {
                var nearest = DictionaryLookup.nearest(w.text(), typoMaxDistance, true, data.language, data.source);
                return nearest == null ? null : w.answer(Verdict.TYPO, Via.TYPO, nearest.entry().word());
            };
            default -> null;
        };
    }

    /**
     * Endings stripped from the end, longest first, up to {@code maxStrips} times; the first stem that is a listed
     * word of at least {@code minStem} characters decides (NATIVE, {@code related} = the stem). Depth first, so the
     * answer does not depend on anything but the word and the lists.
     */
    private WordStage affix(List<String> suffixList, int minStem, int maxStrips) {
        var suffixes = suffixList.stream().map(s -> s.toLowerCase(Locale.ROOT).replaceFirst("^-", ""))
                .filter(s -> !s.isEmpty()).distinct()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .toArray(String[]::new);
        return w -> {
            String stem = stemOf(w.text(), suffixes, minStem, maxStrips);
            return stem == null ? null : w.answer(Verdict.NATIVE, Via.AFFIX, stem);
        };
    }

    private String stemOf(String word, String[] suffixes, int minStem, int strips) {
        if (strips == 0) return null;
        for (String s : suffixes) {
            if (word.length() - s.length() < minStem || !word.endsWith(s)) continue;
            String stem = word.substring(0, word.length() - s.length());
            if (data.isListed(stem)) return stem;
            String deeper = stemOf(stem, suffixes, minStem, strips - 1);
            if (deeper != null) return deeper;
        }
        return null;
    }

    List<String> stageNames() {
        return stageNames;
    }

    /** @param firstFit document path: NSA stops at min-fits categories and lists none */
    WordResult classify(String word, MatcherKind kind, boolean firstFit) {
        String input = LowerCase.root(DocumentSupport.stripInvisible(word).trim());
        MatcherKind chosen = MatcherKind.orDefault(kind);
        var w = new WordStage.Word(input, chosen, input.length() <= shortMaxLen, Confusables.isCandidate(input));
        for (WordStage s : stages) {
            WordResult r = s.decide(w);
            if (r != null) return r;
        }
        List<String> fits = firstFit ? pools.fitsFirst(input, chosen, minFits) : pools.fitsAll(input, chosen);
        Verdict verdict = fits.size() >= minFits ? Verdict.NATIVE
                : isForeignScript(input, data.scripts) ? Verdict.FOREIGN : Verdict.NEUTRAL;
        return new WordResult(input, verdict, Via.NSA, fits.size(),
                firstFit ? List.of() : List.copyOf(fits.subList(0, Math.min(10, fits.size()))), null, chosen);
    }

    /**
     * The word the confusable-normalized word resolves to: a word of the language's lists (exactly), else a brand
     * within the brand distance, else a dataset word within the typo distance; null when it resolves to nothing.
     */
    private String homoglyphTarget(String word) {
        String normalized = Confusables.normalize(word);
        if (data.isListed(normalized)) return normalized;
        if (brandTyposquat) {
            String brand = BrandMatching.firstBrandWithin(normalized, data.brands, brandMaxDistance);
            if (brand != null) return brand;
        }
        var nearest = DictionaryLookup.nearest(normalized, typoMaxDistance, false, data.language, data.source);
        return nearest == null ? null : nearest.entry().word();
    }

    private WordResult routed(WordStage.Word w) {
        Verdict v = isForeignScript(w.text(), data.scripts) ? Verdict.FOREIGN : Verdict.NEUTRAL;
        return w.answer(v, Via.ROUTER, null);
    }

    /** A code point of a script that is not the language's own (COMMON and INHERITED are no script). */
    static boolean isForeignScript(String word, Set<Character.UnicodeScript> own) {
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            var sc = Scripts.script(cp);
            if (sc != Character.UnicodeScript.COMMON && sc != Character.UnicodeScript.INHERITED && !own.contains(sc)) {
                return true;
            }
        }
        return false;
    }
}
