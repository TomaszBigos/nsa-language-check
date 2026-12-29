package org.madatalk.nsa;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Core-algorithm tests on the POLISH dataset, moved here from nsa-core: the core goes
 * out with the open-source Malagasy artifact and must not need nsa-data-polish, so its own tests run
 * on Malagasy data only. Same assertions as DetectorIndexTest / DictionaryLookupTest /
 * LanguageDatasetTest had for {@code Language.POLISH}; same package, so package-private API is reachable.
 */
class PolishDataCoreTest {

    private static final Language PL = Language.POLISH;

    // ── from LanguageDatasetTest ────────────────────────────────────────────

    @Test
    void claudeInflectedHasMoreWordsThanClaudeAlone() {
        assertTrue(LanguageDataset.size(PL, Source.CLAUDE_INFLECTED) > LanguageDataset.size(PL, Source.CLAUDE),
                "CLAUDE_INFLECTED should add PoliMorf-derived forms on top of CLAUDE");
    }

    @Test
    void claudeInflectedUsesSame256Categories() {
        assertEquals(LanguageDataset.getCategories(PL, Source.CLAUDE).size(),
                LanguageDataset.getCategories(PL, Source.CLAUDE_INFLECTED).size(),
                "CLAUDE_INFLECTED should cover the same category set as CLAUDE");
    }

    // ── from DetectorIndexTest ──────────────────────────────────────────────

    private static int assertSameAnswers(NegativeSelectionAlgorithm nsa, List<String> words, String what) {
        int self = 0;
        for (String w : words) {
            boolean expected = !nsa.detect(w).isAnomaly();
            assertEquals(expected, nsa.isSelf(w), what + " word=" + w);
            assertEquals(expected, nsa.isSelf(NsaQuery.of(w)), what + " query word=" + w);
            if (expected) self++;
        }
        return self;
    }

    private static String word(Random rnd, String alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet.charAt(rnd.nextInt(alphabet.length())));
        return sb.toString();
    }

    @Test
    void oneQuerySharedAcrossManyCategories() {
        var rnd = new Random(27092026L);
        var cats = LanguageDataset.getCategories(PL, Source.CLAUDE);
        var all = LanguageDataset.getEntries(PL, Source.CLAUDE);
        for (var s : List.<MatchingStrategy>of(new HammingMatching(4, 6), new RContiguousMatching(3))) {
            var sets = new ArrayList<NegativeSelectionAlgorithm>();
            for (int k = 0; k < 8; k++) {
                var nsa = new NegativeSelectionAlgorithm(
                        LanguageDataset.getWordsByCategory(PL, Source.CLAUDE, cats.get(rnd.nextInt(cats.size()))), s, 42L + k);
                nsa.train(3000);
                sets.add(nsa);
            }
            int self = 0, total = 0;
            for (int i = 0; i < 600; i++) {
                String w = i % 5 == 0 ? word(rnd, "abcdefghijklmnoprstuwyząęó#Q", 1 + rnd.nextInt(12))
                        : all.get(rnd.nextInt(all.size())).word();
                var q = NsaQuery.of(w);
                for (var nsa : sets) {
                    boolean expected = nsa.isSelf(w);
                    assertEquals(expected, nsa.isSelf(q), s.name() + " word=" + w);
                    if (expected) self++;
                    total++;
                }
            }
            assertTrue(self > 50 && self < total - 50, "self " + self + " of " + total);
        }
    }

    @Test
    void realPolishCategoriesBothMatchers() {
        var rnd = new Random(26092026L);
        var cats = LanguageDataset.getCategories(PL, Source.CLAUDE);
        var all = LanguageDataset.getEntries(PL, Source.CLAUDE);
        var words = new ArrayList<String>();
        for (int i = 0; i < 1500; i++) words.add(all.get(rnd.nextInt(all.size())).word());
        words.addAll(List.of("komputer", "algorithm", "ordinateur", "Straße", "fanjakana", "a#b", "", "q", "zzzzzzzzzzzzzzzzzzzz"));
        for (var s : List.<MatchingStrategy>of(new HammingMatching(4, 6), new RContiguousMatching(3))) {
            for (int k = 0; k < 3; k++) {
                String cat = cats.get(rnd.nextInt(cats.size()));
                var nsa = new NegativeSelectionAlgorithm(LanguageDataset.getWordsByCategory(PL, Source.CLAUDE, cat), s, 42L);
                nsa.train(3000);
                assertTrue(assertSameAnswers(nsa, words, cat + " " + s.name()) > 0, "no word fits " + cat);
            }
        }
    }

    // ── from DictionaryLookupTest ───────────────────────────────────────────

    /** The pre- lookup: full Levenshtein + Match for every entry, then filter and sort. */
    private static List<DictionaryLookup.Match> referenceLookup(String word, int maxDistance) {
        String w = word.toLowerCase().trim();
        var matches = new ArrayList<DictionaryLookup.Match>();
        for (var e : LanguageDataset.getEntries(PL, Source.CLAUDE)) {
            var m = new DictionaryLookup.Match(e, DictionaryLookup.editDistance(w, e.word().toLowerCase()));
            if (m.editDistance() <= maxDistance) matches.add(m);
        }
        java.util.Collections.sort(matches);
        return matches;
    }

    private static void assertLookupAndNearest(String w, int max) {
        var expected = referenceLookup(w, max);
        assertEquals(expected, DictionaryLookup.lookup(w, max, PL, Source.CLAUDE).matches(), w + " max=" + max);
        assertEquals(expected.isEmpty() ? null : expected.get(0),
                DictionaryLookup.nearest(w, max, false, PL, Source.CLAUDE), "nearest " + w + " max=" + max);
        var fuzzy = expected.stream().filter(m -> !m.isExact()).findFirst().orElse(null);
        assertEquals(fuzzy, DictionaryLookup.nearest(w, max, true, PL, Source.CLAUDE),
                "nearest fuzzy " + w + " max=" + max);
    }

    @Test
    void lookupIsIdenticalToFullLevenshteinOnPolishWords() {
        for (String w : List.of("kompuuter", "komputer", "Kot", "algorithm", "zamek", "ksiazka", "a", "", "ordinateur",
                "konstytucja", "rzeczpospolitej", "xyz", "ołówek", "SAMOCHÓD")) {
            for (int max : new int[]{0, 1, 2, 3}) assertLookupAndNearest(w, max);
        }
    }

    @Test
    void lookupIsIdenticalToFullLevenshteinOnMutatedPolishWords() {
        char[] alphabet = {'a', 'e', 'i', 'o', 'y', 'n', 'z', 'k', 'ł', 'ż', 'ę', 'x'};
        var rnd = new Random(26092026L);
        var entries = LanguageDataset.getEntries(PL, Source.CLAUDE);
        for (int n = 0; n < 60; n++) {
            var sb = new StringBuilder(entries.get(rnd.nextInt(entries.size())).word());
            for (int e = rnd.nextInt(4); e > 0; e--) {
                int pos = sb.isEmpty() ? 0 : rnd.nextInt(sb.length());
                switch (rnd.nextInt(3)) {
                    case 0 -> sb.insert(pos, alphabet[rnd.nextInt(alphabet.length)]);
                    case 1 -> { if (!sb.isEmpty()) sb.deleteCharAt(pos); }
                    default -> { if (!sb.isEmpty()) sb.setCharAt(pos, alphabet[rnd.nextInt(alphabet.length)]); }
                }
            }
            for (int max : new int[]{1, 2, 25}) assertLookupAndNearest(sb.toString(), max);
        }
    }
}
