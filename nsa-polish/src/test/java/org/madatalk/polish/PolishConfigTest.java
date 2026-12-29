package org.madatalk.polish;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**a: the production table passes its own range checks, and nonsense values fail at {@code set}. */
class PolishConfigTest {

    @Test
    void productionDefaultsAreInRange() {
        assertEquals(0.5, PolishConfig.defaults().decimal("foreign-demote.min-document-ratio"));
    }

    @Test
    void nonsenseValuesFail() {
        assertThrows(IllegalArgumentException.class, () -> PolishConfig.defaults().set("foreign-demote.min-document-ratio", "NaN"));
        assertThrows(IllegalArgumentException.class, () -> PolishConfig.defaults().set("abbreviations.min-document-ratio", "1.5"));
        assertThrows(IllegalArgumentException.class, () -> PolishConfig.defaults().set("detectors", "0"));
        assertThrows(IllegalArgumentException.class, () -> PolishConfig.defaults().set("typo.max-distance", "-2"));
    }

    @Test
    void boundaryValuesPass() {
        assertEquals(0, PolishConfig.defaults().set("router.short-max-len", "0").integer("router.short-max-len"));
        assertEquals(0.0, PolishConfig.defaults().set("foreign-document.dominant-language.max-ratio", "0")
                .decimal("foreign-document.dominant-language.max-ratio"));
    }
}
