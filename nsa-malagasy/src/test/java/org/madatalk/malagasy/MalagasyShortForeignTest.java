package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.ForeignWordDictionary;
import org.madatalk.nsa.pipeline.Tokenizer;

/**
 * The SHORT_FOREIGN stage: short English words with no Malagasy attestation, before the category set. Two things are
 * held here, without training 261 categories: the content of the shipped file (the attestation veto works both ways)
 * and the occurrence shape that skips the stage in a document.
 * <p>Recall and cost are NOT promised here; the quality gates of the measurement project measure them.
 */
class MalagasyShortForeignTest {

    private static final ForeignWordDictionary SHIPPED =
            ForeignWordDictionary.load("/data/malagasy/short_foreign_words.txt");

    private static Tokenizer.Token occurrence(String text, String word) {
        return Tokenizer.tokenize(text).stream()
                .filter(t -> t.lower().equals(word)).findFirst().orElseThrow();
    }

    /** Tokeny, ktore przerywaly okno w pudlach codeswitch_mg. */
    @Test
    @DisplayName("the file carries the words that broke the injection window")
    void carriesTheWindowBreakers() {
        assertTrue(SHIPPED.size() > 1000, "expected >1000 forms, got " + SHIPPED.size());
        for (String w : List.of("the", "main", "don", "all", "off", "now", "buy")) {
            assertTrue(SHIPPED.containsKey(w), w);
            assertTrue(SHIPPED.languagesOf(w).contains("en"), w);
        }
    }

    /**
     * The attestation veto: {@code be} ("much"), {@code any} ("there"), {@code ray} ("father", which fails the
     * lowercase-share criterion because it can be a name, and comes back through its neighbours), {@code sara}
     * ("fee"). Two-letter words ({@code ny}, {@code an}, {@code no}) are off the list by definition: {@code ny}
     * starts sentences and the lowercase criterion would lose it (measured: the constitution 99 -> 76%).
     */
    @Test
    @DisplayName("attested Malagasy words do NOT reach the list")
    void attestedMalagasyIsNotListed() {
        for (String w : List.of("be", "any", "ray", "sara", "ny", "an", "no")) {
            assertFalse(SHIPPED.containsKey(w), w);
        }
    }

    @Test
    @DisplayName("lowercase and sentence start: the stage decides")
    void appliesToLowercaseAndSentenceStart() {
        assertTrue(MalagasyDocumentClassifier.shortForeignApplies(
                occurrence("Mandehana dia turn off the main switch first.", "the")));
        assertTrue(MalagasyDocumentClassifier.shortForeignApplies(
                occurrence("Vita ny asa. The cover must remain closed.", "the")));
    }

    /**
     * Acronyms and names on the list ({@code CAT}, {@code MID}, {@code Jean}, {@code Marc}): without this condition,
     * +3 false alarms on Malagasy Wikipedia and +3 on legal acts at the same recall.
     */
    @Test
    @DisplayName("a capital letter mid-sentence skips the stage")
    void skipsMidSentenceCapitals() {
        assertFalse(MalagasyDocumentClassifier.shortForeignApplies(
                occurrence("Nomena an'i Jean ny tatitra.", "jean")));
        assertFalse(MalagasyDocumentClassifier.shortForeignApplies(
                occurrence("Ny sokajy CAT dia voafaritra.", "cat")));
    }
}
