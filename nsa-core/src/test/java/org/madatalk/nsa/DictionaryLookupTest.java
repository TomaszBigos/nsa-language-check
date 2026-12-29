package org.madatalk.nsa;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DictionaryLookupTest {

    /**
     * The test word is "omby" (Malagasy for "zebu/cattle"), not "zebu": the row "zebu,zebu" was one of ~9 600 entries
     * whose "Malagasy" column held a French or English word (the Malagasy alphabet has no c/q/u/w/x). The alphabet
     * filter removed it, and the whole zebu.csv category names the animal correctly as "omby".
     */


    private static final Language MG = Language.MALAGASY;
    private static final Source   S  = Source.CLAUDE;

    // ── editDistance ──────────────────────────────────────────────────────────

    @Test
    void editDistance_identical() {
        assertEquals(0, DictionaryLookup.editDistance("zebu", "zebu"));
    }

    @Test
    void editDistance_emptyVsWord() {
        assertEquals(3, DictionaryLookup.editDistance("", "abc"));
        assertEquals(3, DictionaryLookup.editDistance("abc", ""));
    }

    @Test
    void editDistance_insertion() {
        assertEquals(2, DictionaryLookup.editDistance("omby", "ombyma"));
    }

    @Test
    void editDistance_substitution() {
        assertEquals(2, DictionaryLookup.editDistance("zebu", "zeus"));
        assertEquals(1, DictionaryLookup.editDistance("cat", "bat"));
    }

    @Test
    void editDistance_deletion() {
        assertEquals(1, DictionaryLookup.editDistance("zebu", "zeb"));
    }

    @Test
    void editDistance_symmetric() {
        assertEquals(
                DictionaryLookup.editDistance("manahoana", "manana"),
                DictionaryLookup.editDistance("manana", "manahoana")
        );
    }

    @Test
    void editDistance_bothEmpty() {
        assertEquals(0, DictionaryLookup.editDistance("", ""));
    }

    // ── Exact match ───────────────────────────────────────────────────────────

    @Test
    void exactMatchFound() {
        var result = DictionaryLookup.lookup("omby", 3, MG, S);
        assertTrue(result.hasExact(), "\"omby\" must be found as an exact match");
        assertTrue(result.hasMatches());
    }

    @Test
    void exactMatchCategory() {
        var result = DictionaryLookup.lookup("omby", 0, MG, S);
        var exact = result.exact();
        assertFalse(exact.isEmpty());
        assertTrue(exact.stream().anyMatch(m -> m.entry().category().equals("zebu")),
                "omby should be found in category 'zebu'");
    }

    @Test
    void exactMatchHasZeroDistance() {
        var result = DictionaryLookup.lookup("manahoana", 0, MG, S);
        assertTrue(result.hasExact());
        result.exact().forEach(m -> assertEquals(0, m.editDistance()));
    }

    // ── Fuzzy match ───────────────────────────────────────────────────────────

    @Test
    void noExactForInventedWord() {
        var result = DictionaryLookup.lookup("ombyma", 3, MG, S);
        assertFalse(result.hasExact(), "\"ombyma\" must not have an exact match");
    }

    @Test
    void fuzzyMatchFindsNearestWord() {
        var result = DictionaryLookup.lookup("ombyma", 3, MG, S);
        assertTrue(result.hasMatches());
        var fuzzy = result.fuzzy();
        assertTrue(fuzzy.stream().anyMatch(m -> m.entry().word().equals("omby") && m.editDistance() == 2),
                "\"ombyma\" should fuzzy-match \"omby\" at distance 2");
    }

    @Test
    void zeroMaxDistGivesExactOnly() {
        var result = DictionaryLookup.lookup("omby", 0, MG, S);
        assertTrue(result.hasExact());
        assertTrue(result.fuzzy().isEmpty(), "max-dist=0 must return no fuzzy matches");
    }

    @Test
    void noMatchForExoticWord() {
        var result = DictionaryLookup.lookup("xkzqwvj", 0, MG, S);
        assertFalse(result.hasMatches());
    }

    // ── Sorting ───────────────────────────────────────────────────────────────

    @Test
    void matchesSortedByDistanceAscending() {
        var result = DictionaryLookup.lookup("ombyma", 3, MG, S);
        List<DictionaryLookup.Match> matches = result.matches();
        for (int i = 1; i < matches.size(); i++) {
            assertTrue(matches.get(i - 1).editDistance() <= matches.get(i).editDistance(),
                    "Matches must be sorted by editDistance ascending");
        }
    }

    // ── API convenience ───────────────────────────────────────────────────────

    @Test
    void queryPreserved() {
        var result = DictionaryLookup.lookup("Zebu", 3, MG, S);
        assertEquals("Zebu", result.query());
    }

    @Test
    void lookupIsCaseInsensitive() {
        var lower = DictionaryLookup.lookup("omby", 0, MG, S);
        var upper = DictionaryLookup.lookup("OMBY", 0, MG, S);
        assertEquals(lower.exact().size(), upper.exact().size());
    }

    // ── maxDistance parameter variants ────────────────────────────────────────

    @Test
    void maxDistanceOne_returnsExactAndCloseWords() {
        var result = DictionaryLookup.lookup("ombyma", 1, MG, S);
        assertFalse(result.hasExact());
        result.fuzzy().forEach(m ->
                assertTrue(m.editDistance() <= 1, "dist must be ≤ 1"));
    }

    @Test
    void maxDistanceFive_returnsManyMatches() {
        var result = DictionaryLookup.lookup("ombyma", 5, MG, S);
        assertTrue(result.hasMatches());
        assertTrue(result.fuzzy().stream()
                .anyMatch(m -> m.entry().word().equals("omby") && m.editDistance() == 2));
    }

    @Test
    void maxDistanceZero_exactOnlyOrNothing() {
        var result = DictionaryLookup.lookup("manahoana", 0, MG, S);
        assertTrue(result.hasExact());
        assertTrue(result.fuzzy().isEmpty());
    }

    @Test
    void defaultMaxDistanceFindsNearByWords() {
        var result = DictionaryLookup.lookup("ombyma", 3, MG, S);
        assertTrue(result.hasMatches());
    }

    // ── Bounded lookup == full-Levenshtein lookup ─────────────────

    @Test
    void distanceWithinEqualsEditDistanceUpToTheBound() {
        char[] alphabet = {'a', 'k', 'o', 'm', 'p', 'u', 't', 'e', 'r', 'ł', 'ż'};
        var rnd = new java.util.Random(20260925L);
        for (int n = 0; n < 50_000; n++) {
            String a = randomWord(rnd, alphabet, rnd.nextInt(12));
            String b = randomWord(rnd, alphabet, rnd.nextInt(12));
            int max = rnd.nextInt(5);
            int full = DictionaryLookup.editDistance(a, b);
            int bounded = DictionaryLookup.distanceWithin(a, b, max);
            if (full <= max) assertEquals(full, bounded, a + " / " + b + " max=" + max);
            else assertTrue(bounded > max, a + " / " + b + " max=" + max + " got " + bounded);
        }
        // the > 20 length-difference shortcut is kept, so a huge bound sees the old value
        String longWord = "a".repeat(30);
        assertEquals(DictionaryLookup.editDistance("a", longWord), DictionaryLookup.distanceWithin("a", longWord, 100));
    }

    @Test
    void sharedDpBufferGivesTheSameDistanceAsAFreshRow() {
        char[] alphabet = {'a', 'k', 'o', 'm', 'p', 'u', 't', 'e', 'r', 'ł', 'ż'};
        var rnd = new java.util.Random(20260928L);
        int[] dp = new int[13];   // reused dirty across calls, like one lookup's band sweep
        for (int n = 0; n < 50_000; n++) {
            String a = randomWord(rnd, alphabet, rnd.nextInt(12));
            String b = randomWord(rnd, alphabet, rnd.nextInt(16));   // some longer than the buffer
            int max = rnd.nextInt(5);
            assertEquals(DictionaryLookup.distanceWithin(a, b, max),
                    DictionaryLookup.distanceWithin(a, b, max, dp), a + " / " + b + " max=" + max);
        }
    }

    @Test
    void histogramBoundNeverExceedsTwiceTheEditDistance() {
        char[] alphabet = {'a', 'k', 'o', 'm', 'p', 'u', 't', 'e', 'r', 'ł', 'ż', 'ą', 'ó', 'q'};
        var rnd = new java.util.Random(20260926L);
        for (int n = 0; n < 50_000; n++) {
            String a = randomWord(rnd, alphabet, rnd.nextInt(14));
            String b = randomWord(rnd, alphabet, rnd.nextInt(14));
            byte[] hb = TypoIndex.histogram(b);
            int l1 = TypoIndex.histogramL1(TypoIndex.histogram(a), hb, 0);
            assertTrue(l1 <= 2 * DictionaryLookup.editDistance(a, b), a + " / " + b + " L1=" + l1);
            int maskBound = Long.bitCount(DictionaryLookup.mask(a) ^ DictionaryLookup.mask(b));
            assertTrue(maskBound <= 2 * DictionaryLookup.editDistance(a, b), a + " / " + b + " mask=" + maskBound);
            // Each word has at most 2·distance bigram bits the other lacks
            assertTrue(TypoIndex.bigramsWithin(TypoIndex.bigrams(a), TypoIndex.bigrams(b),
                    2 * DictionaryLookup.editDistance(a, b)), a + " / " + b + " bigrams");
        }
    }

    /** Random real dataset entries, mutated by 0–3 random edits, against the reference lookup. */
    @Test
    void lookupIsIdenticalToFullLevenshteinOnMutatedDatasetWords() {
        char[] alphabet = {'a', 'e', 'i', 'o', 'y', 'n', 'z', 'k', 'ł', 'ż', 'ę', 'x'};
        var rnd = new java.util.Random(26092026L);
        // Polish data: PolishDataCoreTest in nsa-polish (the core does not depend on nsa-data-polish).
        for (var c : List.<Object[]>of(new Object[]{MG, Source.MERGED})) {
            var lang = (Language) c[0];
            var src = (Source) c[1];
            var entries = org.madatalk.nsa.data.LanguageDataset.getEntries(lang, src);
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
                String w = sb.toString();
                for (int max : new int[]{1, 2, 25}) {
                    var expected = referenceLookup(w, max, lang, src);
                    assertEquals(expected, DictionaryLookup.lookup(w, max, lang, src).matches(),
                            lang + " " + w + " max=" + max);
                    assertNearestAgrees(expected, w, max, lang, src);
                }
            }
        }
    }

    /** Nearest() = first element of the sorted list (all / fuzzy only), without the list. */
    private static void assertNearestAgrees(List<DictionaryLookup.Match> sorted, String w, int max,
                                            Language lang, Source src) {
        assertEquals(sorted.isEmpty() ? null : sorted.get(0), DictionaryLookup.nearest(w, max, false, lang, src),
                "nearest " + lang + " " + w + " max=" + max);
        var fuzzy = sorted.stream().filter(m -> !m.isExact()).findFirst().orElse(null);
        assertEquals(fuzzy, DictionaryLookup.nearest(w, max, true, lang, src),
                "nearest fuzzy " + lang + " " + w + " max=" + max);
    }

    /** The pre- lookup: full Levenshtein + Match for every entry, then filter and sort. */
    private static List<DictionaryLookup.Match> referenceLookup(String word, int maxDistance,
                                                                Language language, Source source) {
        String w = word.toLowerCase().trim();
        var matches = new java.util.ArrayList<DictionaryLookup.Match>();
        for (var e : org.madatalk.nsa.data.LanguageDataset.getEntries(language, source)) {
            var m = new DictionaryLookup.Match(e, DictionaryLookup.editDistance(w, e.word().toLowerCase()));
            if (m.editDistance() <= maxDistance) matches.add(m);
        }
        java.util.Collections.sort(matches);
        return matches;
    }

    @Test
    void lookupIsIdenticalToFullLevenshteinOnRealDatasets() {
        // Polish data: PolishDataCoreTest in nsa-polish (the core does not depend on nsa-data-polish).
        var cases = List.<Object[]>of(
                new Object[]{MG, Source.MERGED,
                        List.of("omby", "ombyma", "trano", "fanjakana", "zebu", "ny", "computer", "repoblika")});
        for (Object[] c : cases) {
            var lang = (Language) c[0];
            var src = (Source) c[1];
            @SuppressWarnings("unchecked") var words = (List<String>) c[2];
            for (String w : words) {
                for (int max : new int[]{0, 1, 2, 3}) {
                    var expected = referenceLookup(w, max, lang, src);
                    var actual = DictionaryLookup.lookup(w, max, lang, src).matches();
                    assertEquals(expected, actual, lang + " " + w + " max=" + max);
                    assertNearestAgrees(expected, w, max, lang, src);
                }
            }
        }
    }

    private static String randomWord(java.util.Random rnd, char[] alphabet, int len) {
        var sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(alphabet[rnd.nextInt(alphabet.length)]);
        return sb.toString();
    }

    // ──: segment filter (pass-join) for nearest — on today's filters ─────────

    private static String mutate(java.util.Random rnd, String w, int edits) {
        var sb = new StringBuilder(w);
        String letters = "abdefghijklmnoprstvyzàôè";
        for (int e = 0; e < edits; e++) {
            int op = rnd.nextInt(3), pos = sb.isEmpty() ? 0 : rnd.nextInt(sb.length());
            char c = letters.charAt(rnd.nextInt(letters.length()));
            if (op == 0 || sb.isEmpty()) sb.insert(pos, c);
            else if (op == 1) sb.deleteCharAt(pos);
            else sb.setCharAt(pos, c);
        }
        return sb.toString();
    }

    /**
     * The segment path must return exactly what the band scan returns — same distance, same entry on ties
     * (duplicate words: the lower position) — for every maxDistance it serves. Words: dataset entries with 0–3 random edits (near hits, the case the filter must not lose),
     * random strings, edge shapes (shorter than k+1, empty, characters outside the dataset).
     */
    @Test
    void nearestSegmentsEqualBandSweep() {
        var rnd = new java.util.Random(29092026L);
        var all = org.madatalk.nsa.data.LanguageDataset.getEntries(Language.MALAGASY, Source.MERGED);
        var words = new java.util.ArrayList<String>(List.of("", "a", "ny", "omb", "omby", "Fanjakana", "zzzzzz",
                "ordinateur", "ab#cd", "tanàna", "x"));
        for (int i = 0; i < 700; i++) words.add(mutate(rnd, all.get(rnd.nextInt(all.size())).word(), rnd.nextInt(4)));
        for (int i = 0; i < 100; i++) words.add(mutate(rnd, "", 1 + rnd.nextInt(12)));
        int hits = 0;
        for (String w : words) {
            for (int k = 0; k <= SegmentIndex.MAX_K; k++) {
                for (boolean fuzzyOnly : new boolean[]{false, true}) {
                    var expected = DictionaryLookup.nearestInBand(w, k, fuzzyOnly, Language.MALAGASY, Source.MERGED);
                    var actual = DictionaryLookup.nearest(w, k, fuzzyOnly, Language.MALAGASY, Source.MERGED);
                    assertEquals(expected, actual, "word=" + w + " k=" + k + " fuzzyOnly=" + fuzzyOnly);
                    if (expected != null) {
                        assertSame(expected.entry(), actual.entry(), "tie resolved differently: " + w);
                        hits++;
                    }
                }
            }
        }
        // meaningful only if both answers occur often
        assertTrue(hits > 1000 && hits < words.size() * 8 - 1000, "hits " + hits);
    }

    /**
     * Every entry within k of the word — the full {@code lookup} — is a segment candidate.
     */
    @Test
    void everyEntryWithinKIsASegmentCandidate() {
        var rnd = new java.util.Random(13102026L);
        var all = org.madatalk.nsa.data.LanguageDataset.getEntries(Language.MALAGASY, Source.MERGED);
        var words = new java.util.ArrayList<String>(List.of("", "a", "ny", "omb", "omby", "Fanjakana", "zzzzzz",
                "ordinateur", "ab#cd", "tanàna", "x"));
        for (int i = 0; i < 700; i++) words.add(mutate(rnd, all.get(rnd.nextInt(all.size())).word(), rnd.nextInt(4)));
        for (int i = 0; i < 100; i++) words.add(mutate(rnd, "", 1 + rnd.nextInt(12)));
        long within = 0;
        for (String w : words) {
            for (int k = 0; k <= SegmentIndex.MAX_K; k++) {
                var expected = DictionaryLookup.lookup(w, k, Language.MALAGASY, Source.MERGED).matches();
                within += expected.size();
                var offered = java.util.Collections.newSetFromMap(
                        new java.util.IdentityHashMap<org.madatalk.nsa.data.LanguageDataset.Entry, Boolean>());
                offered.addAll(DictionaryLookup.segmentCandidates(w, k, Language.MALAGASY, Source.MERGED));
                for (var match : expected) {
                    assertTrue(offered.contains(match.entry()), "missed " + match.entry().word() + " for word=" + w + " k=" + k);
                }
            }
        }
        assertTrue(within > 2000, "within " + within);
    }

    /** Duplicate words of the dataset (the only compareTo ties) exist, so the tie rule above is exercised. */
    @Test
    void datasetHasDuplicateWordsForTheTieRule() {
        var seen = new java.util.HashSet<String>();
        long duplicates = org.madatalk.nsa.data.LanguageDataset.getEntries(Language.MALAGASY, Source.MERGED).stream()
                .filter(e -> !seen.add(e.word().toLowerCase(java.util.Locale.ROOT))).count();
        assertTrue(duplicates > 100, "duplicates " + duplicates);
    }
}
