package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the reverse-compound-morphology stage. No Spring, no 261-category
 * NSA warmup — the rules are a pure function of the token and a membership test,
 * which is exactly why {@link MalagasyMorphology} is a separate class.
 *
 * <p>The words used here are the real ones the measurement found in the Malagasy
 * constitution, with their real occurrence counts noted, rather than invented
 * examples: {@code panjakana} 117x, {@code pahefana} 66x, {@code pivoriana} 17x,
 * {@code tsosialy} 18x, {@code pitsipika} 13x.
 */
class MalagasyMorphologyTest {

    /** Stand-in for the category dataset. */
    private static final Set<String> DATASET = Set.of(
            "fanjakana", "fahefana", "fivoriana", "fitsipika", "sosialy",
            "asa", "zo", "olona", "lalana", "harena", "manana", "fasana");

    private static String resolve(String word) {
        return MalagasyMorphology.resolve(word, 5, DATASET::contains);
    }

    @Test
    @DisplayName("mutacja p->f: panjakana -> fanjakana")
    void undoesPToF() {
        assertEquals("fanjakana", resolve("panjakana"));
        assertEquals("fahefana", resolve("pahefana"));
        assertEquals("fivoriana", resolve("pivoriana"));
        assertEquals("fitsipika", resolve("pitsipika"));
    }

    @Test
    @DisplayName("mutacja ts->s: tsosialy -> sosialy")
    void undoesTsToS() {
        assertEquals("sosialy", resolve("tsosialy"));
    }

    @Test
    @DisplayName("mutacja k->h: karena -> harena")
    void undoesKToH() {
        assertEquals("harena", resolve("karena"));
    }

    @Test
    @DisplayName("mutacja d->l: dalana -> lalana")
    void undoesDToL() {
        assertEquals("lalana", resolve("dalana"));
    }

    @Test
    @DisplayName("forma łącznikowa: fanjakan (z fanjakan'ny) -> fanjakana")
    void undoesLinkingFormMissingFinalVowel() {
        assertEquals("fanjakana", resolve("fanjakan"));
    }

    @Test
    @DisplayName("forma łącznikowa: doda -n do samogłoskowego rdzenia (asan -> asa nie przechodzi progu, lalanan -> lalana)")
    void stripsLinkingN() {
        assertEquals("lalana", resolve("lalanan"));
    }

    @Test
    @DisplayName("asymilacja n->m przed wargową: olom -> olona, ale poniżej progu produkcyjnego")
    void undoesLabialAssimilation() {
        // The rule itself handles it...
        assertEquals("olona", MalagasyMorphology.resolve("olom", 4, DATASET::contains));
        // ...but `olom` (from olom-pirenena) is 4 chars, i.e. below the mandatory
        // production floor of 5. Documented limitation, not an oversight: the floor
        // is what keeps Polish `jest`/`ten` out, and it costs this case. Tokens that
        // short are the length router's job (data/malagasy/function_words.txt has
        // `olom` on the whitelist for exactly this reason).
        assertNull(resolve("olom"));
    }

    @Test
    @DisplayName("mutacja i forma łącznikowa naraz: panjakan -> fanjakana")
    void combinesInitialAndEndingRules() {
        assertEquals("fanjakana", resolve("panjakan"));
    }

    @Test
    @DisplayName("podmiana czasu: nanana/hanana -> manana")
    void undoesTensePrefix() {
        assertEquals("manana", resolve("nanana"));
        assertEquals("manana", resolve("hanana"));
    }

    @Test
    @DisplayName("length floor: a shorter token never enters the rule")
    void refusesShortTokens() {
        // `jest` -> `zest` and `ten` -> `tena` are the real Polish-constitution
        // false positives that forced the floor; with it, the rule never runs.
        assertNull(MalagasyMorphology.resolve("jest", 5, w -> true));
        assertNull(MalagasyMorphology.resolve("ten", 5, w -> true));
        assertNull(MalagasyMorphology.resolve("asan", 5, DATASET::contains));
        // ...and the floor is a parameter, not a constant: at 4 the same token resolves.
        assertEquals("asa", MalagasyMorphology.resolve("asan", 4, DATASET::contains));
    }

    @Test
    @DisplayName("a word outside the set gets no verdict")
    void returnsNullWhenNoCandidateIsKnown() {
        assertNull(resolve("komputerowy"));
        assertNull(resolve("panjakanax"));
    }

    @Test
    @DisplayName("a token already in the set is not its own candidate")
    void doesNotProposeTheTokenItself() {
        assertTrue(MalagasyMorphology.candidates("fanjakana").stream()
                .noneMatch(c -> c.equals("fanjakana")));
    }

    @Test
    @DisplayName("null and an empty token do not break the rule")
    void handlesNullAndEmpty() {
        assertNull(MalagasyMorphology.resolve(null, 5, w -> true));
        assertNull(MalagasyMorphology.resolve("", 5, w -> true));
    }

    @Test
    @DisplayName("kandydaci są deterministyczni co do kolejności")
    void candidatesAreOrderStable() {
        assertEquals(MalagasyMorphology.candidates("panjakan").stream().toList(),
                MalagasyMorphology.candidates("panjakan").stream().toList());
    }

    // --- derivational affixes ---
    // Real forms from measurement again, not invented: {@code noraisina}, {@code natsangana}, {@code nofidin}, {@code
    // ahafahany} were the largest items of the bucket "the FORM is missing, not the word".

    /**
     * Stems the set/dictionary knows: the production predicate is {@code categories ∪ dictionary}.
     */
    private static final Set<String> ROOTS = Set.of(
            "raisina", "tsangana", "fidy", "fahana", "antoka", "asa", "lamina", "haja");

    private static String affix(String word) {
        return MalagasyMorphology.resolveAffix(word, 6, 4, ROOTS::contains);
    }

    @Test
    @DisplayName("prefiks czasu przeszłego: noraisina -> raisina, natsangana -> tsangana")
    void stripsTensePrefix() {
        assertEquals("raisina", affix("noraisina"));
        assertEquals("tsangana", affix("natsangana"));
    }

    @Test
    @DisplayName("wariant z przywróconą samogłoską po zdjęciu -ina")
    void restoresFinalVowelOnStrippedStem() {
        // {@code noraisina} -> {@code raisina} -> {@code rais}: the stem left after removing -ina ends in a consonant
        // no Malagasy word ends in, so -a/-y variants are generated next to the bare stem.
        assertEquals("raisa", MalagasyMorphology.resolveAffix(
                "noraisina", 6, 4, Set.of("raisa")::contains));
        assertEquals("raisy", MalagasyMorphology.resolveAffix(
                "noraisina", 6, 4, Set.of("raisy")::contains));
    }

    @Test
    @DisplayName("min-stem 4 cuts forms with a short stem: nofidin does not pass")
    void shortStemsAreRefused() {
        // Removing {@code no-} and {@code -in} leaves the 3-letter {@code fid}. NOT an oversight: the same threshold
        // costs +0.02 instead of +0.06 pp on foreign controls.
        assertNull(MalagasyMorphology.resolveAffix("nofidin", 6, 4, Set.of("fidy")::contains));
    }

    @Test
    @DisplayName("voa- i maha- też są zdejmowane")
    void stripsVoaAndMaha() {
        assertEquals("haja", affix("voahaja"));
        assertEquals("fahana", affix("mahafahana"));
    }

    @Test
    @DisplayName("the length floor of 6 is mandatory, as for mutation")
    void enforcesLengthFloor() {
        assertNull(MalagasyMorphology.resolveAffix("noasa", 6, 4, ROOTS::contains));
        assertNull(MalagasyMorphology.resolveAffix(null, 6, 4, ROOTS::contains));
    }

    @Test
    @DisplayName("a stem shorter than min-stem is not a candidate")
    void enforcesStemFloor() {
        // {@code nolasa} without {@code no-} gives a 4-letter stem: it passes at min-stem 4 and fails at 5, the same
        // dial the cost on controls was measured with.
        assertEquals("lasa", MalagasyMorphology.resolveAffix("nolasa", 6, 4, Set.of("lasa")::contains));
        assertNull(MalagasyMorphology.resolveAffix("nolasa", 6, 5, Set.of("lasa")::contains));
    }

    @Test
    @DisplayName("afiksy składają się z regułą mutacji złożeń")
    void composesWithCompoundMutation() {
        // {@code nopanjakana}: removing {@code no-} gives {@code panjakana}, which the set does not know; only the
        // mutation rule p->f reaches {@code fanjakana}.
        assertEquals("fanjakana", MalagasyMorphology.resolveAffix(
                "nopanjakana", 6, 4, DATASET::contains));
    }

    @Test
    @DisplayName("a foreign word does not strip down to anything known")
    void leavesForeignWordsAlone() {
        assertNull(affix("instrukcja"));
        assertNull(affix("nachrichten"));
    }

    /**
     * Resolve and resolveAffix generate their candidates lazily — the answer must be the
     * first known candidate of the reference sets ({@code candidates}, {@code affixCandidates}) for every word of
     * the Malagasy samples, under predicates that know different subsets of the candidates.
     */
    @Test
    void lazyCandidatesGiveTheReferenceAnswer() throws Exception {
        var words = new java.util.TreeSet<String>();
        var token = java.util.regex.Pattern.compile("\\p{L}+");
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of("..", "data", "malagasy", "samples"))) {
            for (var f : files.filter(p -> p.toString().endsWith(".txt")).toList()) {
                var m = token.matcher(java.nio.file.Files.readString(f).toLowerCase(java.util.Locale.ROOT));
                while (m.find()) words.add(m.group());
            }
        }
        assertTrue(words.size() > 5000, "words " + words.size());
        int hits = 0;
        for (int mod : new int[]{2, 5, 17, 101}) {
            java.util.function.Predicate<String> known = c -> Math.floorMod(c.hashCode(), mod) == 0;
            for (String w : words) {
                String expected = w.length() < 5 ? null
                        : MalagasyMorphology.candidates(w).stream().filter(known).findFirst().orElse(null);
                assertEquals(expected, MalagasyMorphology.resolve(w, 5, known), "resolve " + w + " mod " + mod);
                String expectedAffix = null;
                if (w.length() >= 6) {
                    for (String c : MalagasyMorphology.affixCandidates(w, 4)) {
                        if (known.test(c)) { expectedAffix = c; break; }
                        String viaMutation = referenceResolve(c, 4, known);
                        if (viaMutation != null) { expectedAffix = viaMutation; break; }
                    }
                }
                assertEquals(expectedAffix, MalagasyMorphology.resolveAffix(w, 6, 4, known), "affix " + w + " mod " + mod);
                if (expectedAffix != null) hits++;
            }
        }
        assertTrue(hits > 1000, "affix hits " + hits);
    }

    private static String referenceResolve(String w, int minLen, java.util.function.Predicate<String> known) {
        return w.length() < minLen ? null : MalagasyMorphology.candidates(w).stream().filter(known).findFirst().orElse(null);
    }
}
