package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The category-set exclusion list: a contract of the FILE, no training of 261 categories.
 * <p>The tests hold what must be true for the stage to make sense, not specific words: the list is generated and must
 * be regenerable after any change of the set or the corpus. Two properties carry the weight:
 * <ul>
 * <li><b>everything on the list is in the category set</b>: excluding a word the set does not contain would be a dead
 * entry and a silent sign that the builder and production read different sources;</li>
 * <li><b>nothing on the list is on the function-word whitelist</b>: the two lists say opposite things about the same
 * token, and the whitelist is an earlier stage, so a collision would be invisible in operation and show up only as a
 * hole in recall.</li>
 * </ul>
 */
class MalagasyLoanwordExclusionTest {

    private static Set<String> load(String resource) {
        try (var is = MalagasyLoanwordExclusionTest.class.getResourceAsStream(resource)) {
            if (is == null) return Set.of();
            try (var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                return reader.lines()
                        .map(String::trim)
                        .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                        .map(String::toLowerCase)
                        .collect(Collectors.toUnmodifiableSet());
            }
        } catch (Exception e) {
            throw new AssertionError("could not read " + resource, e);
        }
    }

    private static Set<String> categoryWords() {
        var words = new HashSet<String>();
        for (var entry : org.madatalk.nsa.data.LanguageDataset.getEntries(
                org.madatalk.nsa.data.LanguageDataset.Language.MALAGASY,
                org.madatalk.nsa.data.LanguageDataset.Source.MERGED)) {
            words.add(entry.word().toLowerCase());
        }
        return words;
    }

    @Test
    @DisplayName("the list loads from the classpath and is not empty")
    void listLoads() {
        assertFalse(load("/data/malagasy/loanword_exclusions.txt").isEmpty(),
                "loanword_exclusions.txt did not load from the classpath");
    }

    @Test
    @DisplayName("every excluded word is actually in the category set")
    void everyExclusionIsInTheDataset() {
        var dataset = categoryWords();
        var dead = load("/data/malagasy/loanword_exclusions.txt").stream()
                .filter(w -> !dataset.contains(w))
                .sorted()
                .toList();
        assertTrue(dead.isEmpty(),
                "dead entries: the builder and production read different sets: " + dead);
    }

    @Test
    @DisplayName("no excluded word is on the function-word whitelist")
    void noCollisionWithWhitelist() {
        var whitelist = load("/data/malagasy/function_words.txt");
        var clash = load("/data/malagasy/loanword_exclusions.txt").stream()
                .filter(whitelist::contains)
                .sorted()
                .toList();
        assertTrue(clash.isEmpty(),
                "the whitelist is an earlier stage, so a collision would be invisible: " + clash);
    }

    @Test
    @DisplayName("the list has no multi-word or empty entries")
    void singleTokensOnly() {
        for (String word : load("/data/malagasy/loanword_exclusions.txt")) {
            assertFalse(word.contains(" "), "wpis wielowyrazowy: " + word);
            assertFalse(word.isBlank(), "pusty wpis");
        }
    }
}
