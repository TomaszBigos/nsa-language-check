package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ForeignLetterShare, the third way to foreignDocument
 * (app.foreign-document.foreign-letters). Pure function, no NSA warmup.
 */
class PolishClassifierForeignLettersTest {

    @Test
    void polishTextHasNoForeignLetters() {
        assertEquals(0.0, PolishSignals.foreignLetterShare(
                List.of("źdźbło", "żółć", "gęślą", "jaźń", "zażółć")));
    }

    @Test
    void qvxCountAsPolish() {
        assertEquals(0.0, PolishSignals.foreignLetterShare(List.of("quiz", "video", "xero")));
    }

    @Test
    void kashubianLettersAreForeign() {
        // chcôłbëch, òtrzimałëchë: ô ë ò — none of them in the Polish alphabet.
        assertEquals(2.0 / 3.0, PolishSignals.foreignLetterShare(
                List.of("chcôłbëch", "òtrzimałëchë", "dom")), 1e-9);
    }

    @Test
    void nonLatinTokensAreLeftOutOfBothSides() {
        // Script change has its own signal: Cyrillic must not dilute nor inflate the share.
        assertEquals(0.5, PolishSignals.foreignLetterShare(
                List.of("привет", "café", "kawa", "мир")), 1e-9);
    }

    @Test
    void noLatinTokensGivesZero() {
        assertEquals(0.0, PolishSignals.foreignLetterShare(List.of("привет", "你好")));
        assertEquals(0.0, PolishSignals.foreignLetterShare(List.of()));
    }

    @Test
    void oneForeignLetterMarksTheWholeToken() {
        assertEquals(1.0, PolishSignals.foreignLetterShare(List.of("straße", "müller")));
    }
}
