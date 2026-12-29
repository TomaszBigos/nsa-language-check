package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ForeignWordDictionaryTest {

    // ── parse(): new TSV format ────────────────────────────────────────────

    @Test
    void parseTsvLineWithSingleLanguage() {
        var dict = ForeignWordDictionary.parse(List.of("achtung\tde"));
        assertTrue(dict.containsKey("achtung"));
        assertEquals(Set.of("de"), dict.languagesOf("achtung"));
    }

    @Test
    void parseTsvLineWithMultipleLanguages() {
        var dict = ForeignWordDictionary.parse(List.of("restart\tde,en,fr,it"));
        assertEquals(Set.of("de", "en", "fr", "it"), dict.languagesOf("restart"));
    }

    @Test
    void containsKeyIsCaseInsensitive() {
        var dict = ForeignWordDictionary.parse(List.of("Achtung\tde"));
        assertTrue(dict.containsKey("ACHTUNG"));
        assertTrue(dict.containsKey("achtung"));
    }

    @Test
    void blankLinesSkipped() {
        var dict = ForeignWordDictionary.parse(List.of("", "   ", "achtung\tde"));
        assertEquals(1, dict.size());
    }

    @Test
    void malformedLineWithEmptyWordBeforeTabIsSkipped() {
        var dict = ForeignWordDictionary.parse(List.of("\tde", "achtung\tde"));
        assertEquals(1, dict.size());
        assertFalse(dict.containsKey(""));
    }

    @Test
    void emptyLanguagesPartYieldsEmptySet() {
        var dict = ForeignWordDictionary.parse(List.of("achtung\t"));
        assertTrue(dict.containsKey("achtung"));
        assertEquals(Set.of(), dict.languagesOf("achtung"));
    }

    // ── backward compatibility: OLD flat format (no tab) ───────────────────
    // The production file is only regenerated as real TSV by task — until
    // then every line looks like this, and containsKey() must behave exactly
    // like the old Set<String>.contains() check did.

    @Test
    void oldFlatFormatLineIsParsedAsWordWithNoLanguages() {
        var dict = ForeignWordDictionary.parse(List.of("achtung"));
        assertTrue(dict.containsKey("achtung"));
        assertEquals(Set.of(), dict.languagesOf("achtung"));
    }

    @Test
    void mixedOldAndNewFormatLinesBothWork() {
        var dict = ForeignWordDictionary.parse(List.of("achtung", "bonjour\tfr"));
        assertTrue(dict.containsKey("achtung"));
        assertEquals(Set.of(), dict.languagesOf("achtung"));
        assertTrue(dict.containsKey("bonjour"));
        assertEquals(Set.of("fr"), dict.languagesOf("bonjour"));
    }

    // ── words() / size() ────────────────────────────────────────────────────

    @Test
    void wordsReturnsAllWordsSorted() {
        var dict = ForeignWordDictionary.parse(List.of("bonjour\tfr", "achtung\tde"));
        assertEquals(List.of("achtung", "bonjour"), dict.words());
    }

    @Test
    void sizeMatchesUniqueWordCount() {
        var dict = ForeignWordDictionary.parse(List.of("achtung\tde", "bonjour\tfr", "restart\tde,en"));
        assertEquals(3, dict.size());
    }

    // ── unknown word ────────────────────────────────────────────────────────

    @Test
    void containsKeyFalseForUnknownWord() {
        var dict = ForeignWordDictionary.parse(List.of("achtung\tde"));
        assertFalse(dict.containsKey("zzzzzz"));
    }

    @Test
    void languagesOfEmptyForUnknownWord() {
        var dict = ForeignWordDictionary.parse(List.of("achtung\tde"));
        assertEquals(Set.of(), dict.languagesOf("zzzzzz"));
    }

    // ── empty() ──────────────────────────────────────────────────────────────

    @Test
    void emptyFactoryHasNoWords() {
        var dict = ForeignWordDictionary.empty();
        assertEquals(0, dict.size());
        assertFalse(dict.containsKey("anything"));
        assertTrue(dict.words().isEmpty());
    }

    // ── union() ──────────────────────────────────────────────────────────────

    @Test
    void unionMergesLanguageSetsOfSharedWords() {
        var a = ForeignWordDictionary.parse(List.of("restart	en", "achtung	de"));
        var b = ForeignWordDictionary.parse(List.of("restart	mg", "fanjakana	mg"));
        var u = ForeignWordDictionary.union(a, b);
        assertEquals(3, u.size());
        assertEquals(Set.of("en", "mg"), u.languagesOf("restart"));
        assertEquals(Set.of("mg"), u.languagesOf("fanjakana"));
        // Inputs untouched: the caller keeps `a` as the Markov corpus.
        assertEquals(2, a.size());
        assertFalse(a.containsKey("fanjakana"));
    }

    @Test
    void unionWithEmptyReturnsTheOtherInstance() {
        var a = ForeignWordDictionary.parse(List.of("achtung	de"));
        assertSame(a, ForeignWordDictionary.union(a, ForeignWordDictionary.empty()));
        assertSame(a, ForeignWordDictionary.union(ForeignWordDictionary.empty(), a));
    }

    // ── load(): real classpath resource ─────────────────────────────────────

    // The assertion that the real production dictionary loads as TSV lives in the pipelines
    // (ForeignWordDictionaryProductionFileTest in nsa-polish and nsa-malagasy): this module
    // deliberately has NO data dependency, and each pipeline asserts on its OWN file.

    @Test
    void loadMissingResourceReturnsEmpty() {
        var dict = ForeignWordDictionary.load("/data/polish/does_not_exist.txt");
        assertEquals(0, dict.size());
    }

    // ── compact layout == the old Map<String, Set<String>> ──

    /** The plain-map implementation, kept as the reference: word -> languages, same line rules. */
    private static java.util.Map<String, Set<String>> referenceMap(List<String> lines) {
        var map = new java.util.HashMap<String, Set<String>>();
        for (String raw : lines) {
            if (raw.isBlank()) continue;
            int tab = raw.indexOf('	');
            if (tab < 0) {
                map.put(raw.trim().toLowerCase(), Set.of());
                continue;
            }
            String word = raw.substring(0, tab).trim().toLowerCase();
            if (word.isEmpty()) continue;
            String langs = raw.substring(tab + 1).trim();
            map.put(word, langs.isEmpty() ? Set.of() : java.util.Arrays.stream(langs.split(","))
                    .map(String::trim).filter(x -> !x.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet()));
        }
        return map;
    }

    @Test
    void compactLayoutEqualsReferenceMapOnProductionFile() throws Exception {
        List<String> lines;
        try (var is = ForeignWordDictionaryTest.class.getResourceAsStream("/data/malagasy/foreign_words.txt")) {
            assertNotNull(is, "production mg foreign_words.txt on the nsa-core test classpath");
            lines = new java.io.BufferedReader(new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8))
                    .lines().toList();
        }
        var ref = referenceMap(lines);
        var dict = ForeignWordDictionary.parse(lines);
        assertEquals(ref.size(), dict.size());
        for (var e : ref.entrySet()) {
            assertTrue(dict.containsKey(e.getKey()), e.getKey());
            assertEquals(e.getValue(), dict.languagesOf(e.getKey()), e.getKey());
        }
        var sorted = new java.util.ArrayList<>(ref.keySet());
        java.util.Collections.sort(sorted);
        assertEquals(sorted, dict.words());
        // Markov corpus hash = detector-cache key: must not move
        assertEquals(org.madatalk.nsa.DetectorCache.hash(ref.keySet()), org.madatalk.nsa.DetectorCache.hash(dict.words()));
        // negatives: every word with one letter appended / its last letter dropped, when absent from the reference
        int checked = 0;
        for (String w : sorted) {
            for (String probe : new String[]{w + "q", w.substring(0, w.length() - 1), "a" + w}) {
                if (!ref.containsKey(probe)) {
                    assertFalse(dict.containsKey(probe), probe);
                    assertEquals(Set.of(), dict.languagesOf(probe), probe);
                    checked++;
                }
            }
        }
        assertTrue(checked > ref.size(), "negative probes actually ran");
    }

    @Test
    void supplementaryAndMultiByteWordsSortAndMatchLikeStrings() {
        // U+1E934 (Adlam, supplementary — the Polish list has one), U+FB01 (ligature, above the surrogate
        // range: UTF-8 order and String.compareTo order disagree exactly here), plain Latin and Latin-1.
        String supp = "ab" + new String(Character.toChars(0x1E934)) + "cd";
        String high = "abﬁcd";
        var lines = List.of(supp + "	ff", high + "	fr", "abcde	en", "étés	fr", "zzz	de");
        var dict = ForeignWordDictionary.parse(lines);
        var expected = new java.util.ArrayList<>(List.of(supp, high, "abcde", "étés", "zzz"));
        java.util.Collections.sort(expected);
        assertEquals(expected, dict.words());
        for (String w : expected) assertTrue(dict.containsKey(w), w);
        assertEquals(Set.of("ff"), dict.languagesOf(supp));
        assertFalse(dict.containsKey("ab"));
        assertFalse(dict.containsKey(supp + "x"));
        assertFalse(dict.containsKey("ab" + new String(Character.toChars(0x1E935)) + "cd"));
    }

    @Test
    void unionOfCompactDictionariesMergesLanguages() {
        var a = ForeignWordDictionary.parse(List.of("restart	de", "achtung	de"));
        var b = ForeignWordDictionary.parse(List.of("restart	en", "fotsiny	mg"));
        var u = ForeignWordDictionary.union(a, b);
        assertEquals(List.of("achtung", "fotsiny", "restart"), u.words());
        assertEquals(Set.of("de", "en"), u.languagesOf("restart"));
        assertEquals(Set.of("mg"), u.languagesOf("fotsiny"));
        assertEquals(Set.of("de"), a.languagesOf("restart"), "union does not modify its inputs");
    }

    @Test
    void requiredLoadFailsClosed() {
        // An enabled stage without its list is a startup error, not an empty dictionary.
        assertThrows(IllegalStateException.class, () -> ForeignWordDictionary.loadRequired("/data/malagasy/nie_ma.txt"));
        assertEquals(0, ForeignWordDictionary.load("/data/malagasy/nie_ma.txt").size(), "lenient load unchanged");
        assertTrue(ForeignWordDictionary.loadRequired("/data/malagasy/foreign_words.txt").size() > 0);
    }

    /**
     * The hash lookup finds exactly what the binary search finds — every word of the production
     * list (and its upper-case form), every word with one character changed or dropped, and a few odd keys.
     */
    @Test
    void hashLookupFindsExactlyTheStoredWords() {
        var dict = ForeignWordDictionary.loadRequired("/data/malagasy/foreign_words.txt");
        var queries = new java.util.ArrayList<String>(List.of("", "a", "zzzzzzzz", "𐐀", "\uD801", "ı", "ß"));
        var rnd = new java.util.Random(13102026L);
        for (String w : dict.words()) {
            queries.add(w);
            queries.add(w.toUpperCase(java.util.Locale.ROOT));
            if (w.length() > 1) {
                int i = rnd.nextInt(w.length());
                queries.add(w.substring(0, i) + w.substring(i + 1));
                queries.add(w.substring(0, i) + (char) ('a' + rnd.nextInt(26)) + w.substring(i + 1));
            }
        }
        var stored = new java.util.HashSet<String>();
        for (String w : dict.words()) stored.add(w);
        int found = 0;
        for (String q : queries) {
            boolean expected = stored.contains(q.toLowerCase(java.util.Locale.ROOT));
            assertEquals(expected, dict.containsKey(q), q);
            if (expected) found++;
        }
        assertTrue(found > dict.size() && found < queries.size() - dict.size(), "found " + found);
        for (int n : new int[]{0, 1, 2, 3, 1000}) {                 // tiny tables: every slot path, no endless probe
            var lines = new java.util.ArrayList<String>();
            for (int i = 0; i < n; i++) lines.add("w" + i + "\tde");
            var small = ForeignWordDictionary.parse(lines);
            for (int i = 0; i < n; i++) assertTrue(small.containsKey("w" + i));
            assertFalse(small.containsKey("x"));
        }
    }
}
