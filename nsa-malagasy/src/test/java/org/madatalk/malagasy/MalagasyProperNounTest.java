package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.Tokenizer;

/**
 * The sentence context the PROPER_NOUN verdict relies on: a pure function, no training of 261 categories. The verdict
 * itself is this shape AND no decision; the shape is held here because it is the heuristic.
 * <p><b>What these tests do NOT promise.</b> PROPER_NOUN in this pipeline is a report field and does not enter the
 * denominator of {@code malagasyRatio}: the Polish variant (exclusion) was measured twice and rejected, because the
 * cross-language reading grew more than the target one. No test can replace that; the flag {@code proper-
 * noun.exclude-from-ratio} exists so the measurement can be repeated.
 */
class MalagasyProperNounTest {

    private static List<Tokenizer.Token> parse(String text) {
        return Tokenizer.tokenize(text);
    }

    @Test
    @DisplayName("a capital letter mid-sentence = the shape of a proper noun")
    void capitalMidSentence() {
        var toks = parse("Nomena ny tatitra i Berthin androany.");
        var berthin = toks.stream().filter(t -> t.lower().equals("berthin")).findFirst().orElseThrow();
        assertTrue(berthin.capitalized());
        assertFalse(berthin.sentenceInitial());
    }

    @Test
    @DisplayName("the first token of a sentence is NOT the shape of a proper noun")
    void capitalAtSentenceStart() {
        var toks = parse("Nomena ny tatitra.");
        assertTrue(toks.get(0).capitalized());
        assertTrue(toks.get(0).sentenceInitial());
    }

    @Test
    @DisplayName("token po kropce zaczyna zdanie, mimo wielkiej litery")
    void afterFullStop() {
        var toks = parse("Vita ny asa. Nomena ny tatitra.");
        var nomena = toks.stream().filter(t -> t.lower().equals("nomena")).findFirst().orElseThrow();
        assertTrue(nomena.sentenceInitial());
    }

    /**
     * A load-bearing choice: legal acts consist largely of item lines (table headers, list items), each starting with
     * a capital letter unrelated to any surname. Without this condition a proper noun would fire on every such line.
     */
    @Test
    @DisplayName("a line start counts as a sentence start")
    void lineStartCountsAsSentenceStart() {
        var toks = parse("Tetibola 2026\nFanampiana ho an'ny mpianatra");
        var fanampiana = toks.stream().filter(t -> t.lower().equals("fanampiana")).findFirst().orElseThrow();
        assertTrue(fanampiana.capitalized());
        assertTrue(fanampiana.sentenceInitial(), "a line start carries no surname signal");
    }

    @Test
    @DisplayName("dwukropek i srednik tez konczą zdanie")
    void colonAndSemicolon() {
        for (String text : List.of("Lisitra: Michael no voalohany.", "Vita; Michael no manaraka.")) {
            var michael = parse(text).stream()
                    .filter(t -> t.lower().equals("michael")).findFirst().orElseThrow();
            assertTrue(michael.sentenceInitial(), text);
        }
    }

    @Test
    @DisplayName("spaces and tabs before the token do not break boundary detection")
    void whitespaceBeforeToken() {
        var toks = parse("Vita ny asa.   \tNomena ny tatitra.");
        var nomena = toks.stream().filter(t -> t.lower().equals("nomena")).findFirst().orElseThrow();
        assertTrue(nomena.sentenceInitial());
    }

    @Test
    @DisplayName("a lowercase token is never the shape of a proper noun")
    void lowercaseNeverProperNoun() {
        assertTrue(parse("nomena ny tatitra").stream().noneMatch(
                Tokenizer.Token::capitalized));
    }

    @Test
    @DisplayName("tokenization with context gives the same tokens as without")
    void sameTokensAsPlainTokenizer() {
        // A digit inside a token must survive ({@code mv0la.mg}): the same pattern that was fixed for the brand
        // stage.
        var toks = parse("Tsidiho ny tranokala mv0la.mg androany.");
        assertEquals(List.of("tsidiho", "ny", "tranokala", "mv0la", "mg", "androany"),
                toks.stream().map(Tokenizer.Token::lower).toList());
    }

    @Test
    @DisplayName("an apostrophe does not break the sentence boundary")
    void apostropheInsideToken() {
        var toks = parse("Fanampiana ho an'ny mpianatra i Jeannine.");
        var jeannine = toks.stream().filter(t -> t.lower().equals("jeannine")).findFirst().orElseThrow();
        assertTrue(jeannine.capitalized());
        assertFalse(jeannine.sentenceInitial());
    }
}
