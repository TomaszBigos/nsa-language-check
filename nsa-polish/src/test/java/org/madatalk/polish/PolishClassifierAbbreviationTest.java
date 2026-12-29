package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.Tokenizer;

/**
 * Sentence boundaries after an abbreviation (app.abbreviations).
 * Exercises the static tokenizer with a fixed predicate, so no NSA warmup and
 * no PoliMorf: which words ARE abbreviations is isAbbreviation's job, measured
 * by the quality gates.
 */
class PolishClassifierAbbreviationTest {

    private static final Set<String> ABBR = Set.of("malg", "np");

    private static Tokenizer.Token find(String text, String lower) {
        return Tokenizer.tokenize(text, ABBR::contains).stream()
                .filter(o -> o.lower().equals(lower)).findFirst().orElseThrow();
    }

    @Test
    void capitalizedWordAfterAbbreviationIsNotSentenceInitial() {
        var occ = find("Madagaskar (malg. Madagasikara) to wyspa.", "madagasikara");
        assertTrue(occ.capitalized());
        assertFalse(occ.sentenceInitial());
    }

    @Test
    void ordinarySentenceEndStaysABoundary() {
        assertTrue(find("Wrócił do domu. Potem spał.", "potem").sentenceInitial());
    }

    @Test
    void withoutPredicateEveryPeriodIsABoundary() {
        var occ = Tokenizer.tokenize("(malg. Madagasikara)", null).stream()
                .filter(o -> o.lower().equals("madagasikara")).findFirst().orElseThrow();
        assertTrue(occ.sentenceInitial());
    }

    @Test
    void otherBoundariesAreUntouched() {
        assertTrue(find("Czy wiesz? Madagasikara to nazwa.", "madagasikara").sentenceInitial());
    }
}
