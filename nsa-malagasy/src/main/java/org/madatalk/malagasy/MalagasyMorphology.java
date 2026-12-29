package org.madatalk.malagasy;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Reverse Malagasy morphology: the base forms a surface word could derive from, so the vocabulary can confirm it.
 * <ul>
 *   <li><b>Compound mutation</b> ({@link #resolve}): Malagasy mutates the initial consonant of a compound's second
 *       element ({@code f} -&gt; {@code p}, {@code v} -&gt; {@code b}, {@code r} -&gt; {@code dr}, {@code s} -&gt;
 *       {@code ts}, ...) and the tokenizer cuts genitives at the apostrophe ({@code asan'ny} -&gt; {@code asan}), so
 *       {@code panjakana} is {@code fanjakana} and {@code asan} is {@code asa}. The initial (and the past {@code n-} /
 *       future {@code h-} prefix) and the linking ending are undone in both orders.</li>
 *   <li><b>Derivational affixes</b> ({@link #resolveAffix}): tense and voice prefixes and passive suffixes, so
 *       {@code noraisina} is a form of {@code raisina}.</li>
 * </ul>
 * Candidates are over-generated; precision comes from the vocabulary lookup. The length floors matter: short strings
 * are ambiguous across languages, and rewriting them makes Malagasy out of Polish function words ({@code jest} -&gt;
 * {@code zest}).
 */
final class MalagasyMorphology {

    /** Mutated initial → base initial. Two-character clusters must come first. */
    private static final String[][] MUTATIONS = {
            {"dr", "r"}, {"ts", "s"},
            {"p", "f"}, {"b", "v"}, {"d", "l"}, {"k", "h"}, {"g", "k"}, {"j", "z"},
    };

    /** Past {@code n-} / future {@code h-} both go back to the {@code m-} base. */
    private static final char[] TENSE_PREFIXES = {'n', 'h'};

    private MalagasyMorphology() {
    }

    /**
     * First candidate base form that the dataset knows, or {@code null}.
     *
     * @param word     already lowercased surface token
     * @param minLen   minimum token length; shorter tokens are refused outright
     * @param inDataset membership test against the category dataset
     */
    static String resolve(String word, int minLen, Predicate<String> inDataset) {
        if (word == null || word.length() < minLen) {
            return null;
        }
        // the candidates of candidates(word), in its order, tested as they are generated
        // (a repeated candidate is tested again: a miss again, so the first known one is the same)
        String[] ends = new String[4];
        String[] initials = new String[MUTATIONS.length + 2];
        int ne = endingVariants(word, ends);
        for (int i = 0; i < ne; i++) {
            int ni = initialVariants(ends[i], initials);
            for (int j = 0; j < ni; j++) {
                if (!initials[j].equals(word) && inDataset.test(initials[j])) return initials[j];
            }
        }
        int ni = initialVariants(word, initials);
        for (int j = 0; j < ni; j++) {
            ne = endingVariants(initials[j], ends);
            for (int i = 0; i < ne; i++) {
                if (!ends[i].equals(word) && inDataset.test(ends[i])) return ends[i];
            }
        }
        return null;
    }

    /**
     * A known word this token could derive from by stripping tense/voice affixes ({@code no-}, {@code na-}, {@code
     * ni-} past, {@code voa-} perfective passive, {@code maha-} abilitative, {@code i-} circumstantial, {@code -ina},
     * {@code -ana}, {@code -ena} passive), or null. The stem is accepted when it is known or resolves through
     * {@link #resolve}. The result is a possible base, not a guaranteed etymology ({@code nalamina} may resolve
     * through {@code malama}). The floor is higher than the mutation rule's: stripping shortens the word twice.
     *
     * @param word    already lowercased surface token
     * @param minLen  minimum token length (production: 6)
     * @param minStem minimum length of what is left after stripping (production: 4)
     * @param known   membership test — in production the category dataset ∪ the
     *                corpus dictionary, the same predicate {@link #resolve} gets
     */
    static String resolveAffix(String word, int minLen, int minStem, Predicate<String> known) {
        if (word == null || word.length() < minLen) {
            return null;
        }
        // affixCandidates(word, minStem) in its order, generated stem by stem (the word itself first)
        String found = affixStem(word, word, minStem, known);
        for (int p = 0; found == null && p < AFFIX_PREFIXES.length; p++) {
            String prefix = AFFIX_PREFIXES[p];
            if (word.startsWith(prefix) && word.length() - prefix.length() >= minStem) {
                found = affixStem(word, word.substring(prefix.length()), minStem, known);
            }
        }
        return found;
    }

    /** The candidates one stem contributes to {@link #affixCandidates}, in order, each tried as resolveAffix does. */
    private static String affixStem(String word, String stem, int minStem, Predicate<String> known) {
        String found = stem.equals(word) ? null : affixCandidate(word, stem, minStem, known);
        for (int s = 0; found == null && s < AFFIX_SUFFIXES.length; s++) {
            String suffix = AFFIX_SUFFIXES[s];
            if (stem.endsWith(suffix) && stem.length() - suffix.length() >= minStem) {
                String bare = stem.substring(0, stem.length() - suffix.length());
                found = affixCandidate(word, bare, minStem, known);
                if (found == null) found = affixCandidate(word, bare + "a", minStem, known);
                if (found == null) found = affixCandidate(word, bare + "y", minStem, known);
            }
        }
        return found;
    }

    private static String affixCandidate(String word, String candidate, int minStem, Predicate<String> known) {
        if (candidate.equals(word) || candidate.length() < minStem) return null;   // affixCandidates' two filters
        if (known.test(candidate)) return candidate;
        return resolve(candidate, minStem, known);
    }

    /** Tense/voice prefixes stripped by {@link #resolveAffix}. */
    private static final String[] AFFIX_PREFIXES = {"no", "na", "ni", "voa", "maha", "i", "a"};

    /** Voice suffixes, including the apostrophe-cut linking forms. */
    private static final String[] AFFIX_SUFFIXES = {"ina", "ana", "ena", "in", "an", "na"};

    /**
     * Deliberately over-generated, like {@link #candidates}: precision comes from
     * the dataset lookup, not from the rules. A stem that lost {@code -ina}/
     * {@code -ana} often ends in a consonant no Malagasy word ends in
     * ({@code raisina} → {@code rais}), so the vowel-restored variants
     * {@code -a}/{@code -y} are generated alongside the bare stem.
     */
    /** Reference definition of {@link #resolveAffix}'s candidate order (tests; resolveAffix generates it lazily). */
    static Set<String> affixCandidates(String word, int minStem) {
        var stems = new LinkedHashSet<String>();
        stems.add(word);
        for (String prefix : AFFIX_PREFIXES) {
            if (word.startsWith(prefix) && word.length() - prefix.length() >= minStem) {
                stems.add(word.substring(prefix.length()));
            }
        }
        var out = new LinkedHashSet<String>();
        for (String stem : stems) {
            if (!stem.equals(word)) {
                out.add(stem);
            }
            for (String suffix : AFFIX_SUFFIXES) {
                if (stem.endsWith(suffix) && stem.length() - suffix.length() >= minStem) {
                    String bare = stem.substring(0, stem.length() - suffix.length());
                    out.add(bare);
                    out.add(bare + "a");
                    out.add(bare + "y");
                }
            }
        }
        out.remove(word);
        out.removeIf(c -> c.length() < minStem);
        return out;
    }

    /**
     * Every base form {@code word} could be a surface realization of, itself
     * excluded (the caller has already tried the token as-is). Insertion-ordered
     * so the resolved base form is reproducible across runs.
     */
    static Set<String> candidates(String word) {
        Set<String> out = new LinkedHashSet<>();
        for (String ending : endingVariants(word)) {
            out.addAll(initialVariants(ending));
        }
        for (String initial : initialVariants(word)) {
            out.addAll(endingVariants(initial));
        }
        out.remove(word);
        return out;
    }

    /** {@link #initialVariants(String)} into {@code out}, in its order (repeats possible); returns the count. */
    private static int initialVariants(String w, String[] out) {
        int n = 0;
        out[n++] = w;
        for (String[] pair : MUTATIONS) {
            if (w.startsWith(pair[0])) out[n++] = pair[1] + w.substring(pair[0].length());
        }
        if (w.length() > 2) {
            for (char prefix : TENSE_PREFIXES) {
                if (w.charAt(0) == prefix) out[n++] = "m" + w.substring(1);
            }
        }
        return n;
    }

    /** {@link #endingVariants(String)} into {@code out} (at most 4), in its order; returns the count. */
    private static int endingVariants(String w, String[] out) {
        int n = 0;
        out[n++] = w;
        if (w.endsWith("n")) {
            out[n++] = w + "a";
            out[n++] = w.substring(0, w.length() - 1);
        }
        if (w.endsWith("m")) {
            String stem = w.substring(0, w.length() - 1);
            out[n++] = stem + "na";
            out[n++] = stem + "n";
            out[n++] = stem;
        }
        if (w.endsWith("k") || w.endsWith("tr")) out[n++] = w + "a";
        return n;
    }

    /** The word with its initial consonant mutation and/or tense prefix undone. */
    private static Set<String> initialVariants(String w) {
        Set<String> out = new LinkedHashSet<>();
        out.add(w);
        for (String[] pair : MUTATIONS) {
            if (w.startsWith(pair[0])) {
                out.add(pair[1] + w.substring(pair[0].length()));
            }
        }
        if (w.length() > 2) {
            for (char prefix : TENSE_PREFIXES) {
                if (w.charAt(0) == prefix) {
                    out.add("m" + w.substring(1));
                }
            }
        }
        return out;
    }

    /** The word with its compound linking ending undone. */
    private static Set<String> endingVariants(String w) {
        Set<String> out = new LinkedHashSet<>();
        out.add(w);
        if (w.endsWith("n")) {
            out.add(w + "a");                          // fanjakan  -> fanjakana
            out.add(w.substring(0, w.length() - 1));   // asan      -> asa
        }
        if (w.endsWith("m")) {
            out.add(w.substring(0, w.length() - 1) + "na");  // olom -> olona
            out.add(w.substring(0, w.length() - 1) + "n");
            out.add(w.substring(0, w.length() - 1));
        }
        if (w.endsWith("k")) {
            out.add(w + "a");
        }
        if (w.endsWith("tr")) {
            out.add(w + "a");
        }
        return out;
    }
}
