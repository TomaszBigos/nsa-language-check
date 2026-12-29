package org.madatalk.nsa.data;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class LanguageDatasetTest {

    private static final Language MG = Language.MALAGASY;

    @Test
    void datasetIsNonEmpty() {
        assertTrue(LanguageDataset.size(MG, Source.CLAUDE) > 0);
    }

    @Test
    void sizeMatchesWordListSize() {
        assertEquals(LanguageDataset.size(MG, Source.CLAUDE),
                LanguageDataset.getWords(MG, Source.CLAUDE).size());
    }

    @Test
    void allEntriesHaveNonBlankFields() {
        for (LanguageDataset.Entry e : LanguageDataset.getEntries(MG, Source.CLAUDE)) {
            assertFalse(e.word().isBlank(),     "word must not be blank");
            assertFalse(e.english().isBlank(),  "english translation must not be blank for: " + e.word());
            assertFalse(e.category().isBlank(), "category must not be blank for: " + e.word());
        }
    }

    @Test
    void findEntryReturnsKnownWord() {
        LanguageDataset.Entry entry = LanguageDataset.findEntry(MG, Source.CLAUDE, "manahoana");
        assertNotNull(entry, "expected 'manahoana' in dataset");
        assertEquals("manahoana", entry.word());
    }

    @Test
    void findEntryIsCaseInsensitive() {
        LanguageDataset.Entry lower = LanguageDataset.findEntry(MG, Source.CLAUDE, "manahoana");
        LanguageDataset.Entry upper = LanguageDataset.findEntry(MG, Source.CLAUDE, "MANAHOANA");
        assertNotNull(lower);
        assertNotNull(upper);
        assertEquals(lower.word(), upper.word());
    }

    @Test
    void findEntryReturnsNullForUnknownWord() {
        assertNull(LanguageDataset.findEntry(MG, Source.CLAUDE, "__definitely_not_a_word__"));
    }

    @Test
    void multipleDistinctCategoriesPresent() {
        Set<String> categories = LanguageDataset.getEntries(MG, Source.CLAUDE).stream()
                .map(LanguageDataset.Entry::category)
                .collect(Collectors.toSet());
        assertTrue(categories.size() >= 40, "expected at least 40 categories, got: " + categories.size());
    }

    @Test
    void geographyAndFaunaCategoriesPresent() {
        Set<String> categories = LanguageDataset.getEntries(MG, Source.CLAUDE).stream()
                .map(LanguageDataset.Entry::category)
                .collect(Collectors.toSet());
        assertTrue(categories.contains("rivers"),          "rivers category missing");
        assertTrue(categories.contains("mountains"),       "mountains category missing");
        assertTrue(categories.contains("endemic-animals"), "endemic-animals category missing");
    }

    @Test
    void cityWordsPresent() {
        List<LanguageDataset.Entry> cities = LanguageDataset.getEntries(MG, Source.CLAUDE).stream()
                .filter(e -> e.category().equals("towns"))
                .toList();
        assertTrue(cities.size() >= 50, "expected at least 50 city entries, got: " + cities.size());
    }

    // ── Category API ─────────────────────────────────────────────────────────────

    @Test
    void getCategoriesReturnsManyCategories() {
        List<String> cats = LanguageDataset.getCategories(MG, Source.CLAUDE);
        assertTrue(cats.size() >= 40, "expected at least 40 categories, got: " + cats.size());
    }

    @Test
    void getCategoriesIsSorted() {
        List<String> cats = LanguageDataset.getCategories(MG, Source.CLAUDE);
        for (int i = 1; i < cats.size(); i++)
            assertTrue(cats.get(i - 1).compareTo(cats.get(i)) <= 0,
                    "categories not sorted at index " + i);
    }

    @Test
    void getWordsByCategoryReturnsNonEmpty() {
        List<String> words = LanguageDataset.getWordsByCategory(MG, Source.CLAUDE, "greetings");
        assertFalse(words.isEmpty(), "greetings category should have words");
    }

    @Test
    void getWordsByCategoryIsCaseInsensitive() {
        List<String> lower = LanguageDataset.getWordsByCategory(MG, Source.CLAUDE, "greetings");
        List<String> upper = LanguageDataset.getWordsByCategory(MG, Source.CLAUDE, "GREETINGS");
        assertEquals(lower.size(), upper.size());
    }

    @Test
    void getWordsByCategoryUnknownReturnsEmpty() {
        List<String> words = LanguageDataset.getWordsByCategory(MG, Source.CLAUDE, "__no_such_category__");
        assertTrue(words.isEmpty());
    }

    @Test
    void getWordsByCategoryIsSubsetOfAll() {
        List<String> allWords = LanguageDataset.getWords(MG, Source.CLAUDE);
        List<String> catWords = LanguageDataset.getWordsByCategory(MG, Source.CLAUDE, "astronomy");
        assertFalse(catWords.isEmpty());
        assertTrue(allWords.containsAll(catWords),
                "category words should be a subset of all words");
    }

    @Test
    void datasetHas256Categories() {
        List<String> cats = LanguageDataset.getCategories(MG, Source.CLAUDE);
        assertEquals(256, cats.size(), "expected exactly 256 categories");
    }

    @Test
    void datasetHasExpectedWordCount() {
        int size = LanguageDataset.size(MG, Source.CLAUDE);
        // 23 136 after the Malagasy alphabet filter: it removed 9 632 of 32 768 rows whose "Malagasy" column held a
        // French or English word (c/q/u/w/x do not exist in the Malagasy alphabet).
        assertTrue(size >= 23000, "expected at least 23 000 words, got: " + size);
    }

    @Test
    void wordListContainsOnlyLatinCharacters() {
        List<String> words = LanguageDataset.getWords(MG, Source.CLAUDE);
        for (String w : words) {
            assertFalse(w.codePoints().anyMatch(cp -> cp > 0x024F),
                    "word contains non-Latin characters: " + w);
        }
    }

    // ── Source.MERGED ────────────────────────────────────────────────────────

    @Test
    void mergedSourceHasEntries() {
        assertTrue(LanguageDataset.size(MG, Source.MERGED) > 0);
    }

    @Test
    void mergedSourceHas261Categories() {
        List<String> cats = LanguageDataset.getCategories(MG, Source.MERGED);
        assertEquals(261, cats.size(), "merged source should have 261 categories");
    }

    @Test
    void mergedSourceHasMoreWordsThanClaude() {
        int merged = LanguageDataset.size(MG, Source.MERGED);
        int claude = LanguageDataset.size(MG, Source.CLAUDE);
        assertTrue(merged > claude,
                "merged (%d) should exceed claude (%d)".formatted(merged, claude));
    }

    @Test
    void mergedAllEntriesHaveNonBlankFields() {
        for (LanguageDataset.Entry e : LanguageDataset.getEntries(MG, Source.MERGED)) {
            assertFalse(e.word().isBlank(),     "word must not be blank");
            assertFalse(e.english().isBlank(),  "english must not be blank for: " + e.word());
            assertFalse(e.category().isBlank(), "category must not be blank for: " + e.word());
        }
    }

    // ── Source.BOTH ──────────────────────────────────────────────────────────

    @Test
    void bothSourceHasAtLeastAsManyCategoriesAsClaude() {
        int both   = LanguageDataset.size(MG, Source.BOTH);
        int claude = LanguageDataset.size(MG, Source.CLAUDE);
        assertTrue(both >= claude, "BOTH should have at least as many words as CLAUDE");
    }

    @Test
    void bothSourceSizeDoesNotExceedSum() {
        int both     = LanguageDataset.size(MG, Source.BOTH);
        int claude   = LanguageDataset.size(MG, Source.CLAUDE);
        int deepseek = LanguageDataset.size(MG, Source.DEEPSEEK);
        assertTrue(both <= claude + deepseek,
                "BOTH (%d) should not exceed CLAUDE+DEEPSEEK (%d)".formatted(both, claude + deepseek));
    }

    // ── Source.CLAUDE_INFLECTED ─────────────────────────────────────────────

    // claudeInflectedHasMoreWordsThanClaudeAlone / claudeInflectedUsesSame256Categories czytaja polskie
    // data: moved to PolishDataCoreTest in nsa-polish (the core does not depend on nsa-data-polish).

    @Test
    void claudeInflectedFallsBackGracefullyForMalagasy() {
        // No data/malagasy/inflected/ folder exists — should not throw. Size may be slightly
        // below plain CLAUDE because CLAUDE_INFLECTED dedups by (word|category), while the raw
        // CLAUDE loader does not — so it can only be <= CLAUDE, never greater, when inflected/
        // contributes nothing.
        int inflected = LanguageDataset.size(MG, Source.CLAUDE_INFLECTED);
        int claude    = LanguageDataset.size(MG, Source.CLAUDE);
        assertTrue(inflected <= claude,
                "Without an inflected/ folder, CLAUDE_INFLECTED should not exceed CLAUDE");
    }

    @Test
    void parseClaudeInflectedAliases() {
        assertEquals(Source.CLAUDE_INFLECTED, Source.parse("claude-inflected"));
        assertEquals(Source.CLAUDE_INFLECTED, Source.parse("inflected"));
        assertEquals(Source.CLAUDE_INFLECTED, Source.parse("64k"));
    }

    // ── Source.DEEPSEEK ──────────────────────────────────────────────────────

    @Test
    void deepseekSourceHasEntries() {
        assertTrue(LanguageDataset.size(MG, Source.DEEPSEEK) > 0);
    }

    @Test
    void deepseekSourceHas256Categories() {
        List<String> cats = LanguageDataset.getCategories(MG, Source.DEEPSEEK);
        assertEquals(256, cats.size(), "deepseek source should use the same 256 categories as claude");
    }

    @Test
    void categoryCacheIsSourceAware() {
        List<String> claudeCats = LanguageDataset.getCategories(MG, Source.CLAUDE);
        List<String> mergedCats = LanguageDataset.getCategories(MG, Source.MERGED);
        assertNotEquals(claudeCats.size(), mergedCats.size(),
                "CLAUDE and MERGED category lists should have different sizes");
    }

    // ── Source.parse() ───────────────────────────────────────────────────────

    @Test
    void parseNullReturnsClaude() {
        assertEquals(Source.CLAUDE, Source.parse(null));
    }

    @Test
    void parseKnownSourceNames() {
        assertEquals(Source.CLAUDE,   Source.parse("claude"));
        assertEquals(Source.DEEPSEEK, Source.parse("deepseek"));
        assertEquals(Source.BOTH,     Source.parse("both"));
        assertEquals(Source.MERGED,   Source.parse("merged"));
    }

    @Test
    void parseAliasesReturnBoth() {
        assertEquals(Source.BOTH, Source.parse("all"));
        assertEquals(Source.BOTH, Source.parse("claude+deepseek"));
    }

    @Test
    void parseCaseInsensitive() {
        assertEquals(Source.CLAUDE,   Source.parse("CLAUDE"));
        assertEquals(Source.DEEPSEEK, Source.parse("DeepSeek"));
        assertEquals(Source.BOTH,     Source.parse("BOTH"));
        assertEquals(Source.MERGED,   Source.parse("MERGED"));
    }

    @Test
    void parseUnknownStringThrows() {
        assertThrows(IllegalArgumentException.class, () -> Source.parse("unknown"));
        assertThrows(IllegalArgumentException.class, () -> Source.parse(""));
    }

    // ── Language enum ────────────────────────────────────────────────────────

    @Test
    void parseLanguageMalagasy() {
        assertEquals(Language.MALAGASY, Language.parse("malagasy"));
        assertEquals(Language.MALAGASY, Language.parse("MALAGASY"));
        assertEquals(Language.MALAGASY, Language.parse("mg"));
    }

    @Test
    void parseLanguagePolish() {
        assertEquals(Language.POLISH, Language.parse("polish"));
        assertEquals(Language.POLISH, Language.parse("POLISH"));
        assertEquals(Language.POLISH, Language.parse("pl"));
    }

    @Test
    void parseLanguageNullThrows() {
        assertThrows(IllegalArgumentException.class, () -> Language.parse(null));
    }

    @Test
    void parseLanguageUnknownThrows() {
        assertThrows(IllegalArgumentException.class, () -> Language.parse("french"));
    }

    @Test
    void languageKeyReturnsLowerCaseName() {
        assertEquals("malagasy", Language.MALAGASY.key());
        assertEquals("polish",   Language.POLISH.key());
    }
}
