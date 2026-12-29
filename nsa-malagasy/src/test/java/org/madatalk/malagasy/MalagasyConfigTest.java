package org.madatalk.malagasy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**a: the production table passes its own range checks, and nonsense values fail at {@code set}. */
class MalagasyConfigTest {

    @Test
    void productionDefaultsAreInRange() {
        assertEquals(0.8, MalagasyConfig.defaults().decimal("context.threshold"));
    }

    @Test
    void nonsenseValuesFail() {
        assertThrows(IllegalArgumentException.class, () -> MalagasyConfig.defaults().set("context.threshold", "NaN"));
        assertThrows(IllegalArgumentException.class, () -> MalagasyConfig.defaults().set("context.min-document-ratio", "1.2"));
        assertThrows(IllegalArgumentException.class, () -> MalagasyConfig.defaults().set("detectors", "0"));
        assertThrows(IllegalArgumentException.class, () -> MalagasyConfig.defaults().set("router.short-max-len", "-1"));
    }

    @Test
    void boundaryValuesPass() {
        assertEquals(0, MalagasyConfig.defaults().set("router.short-max-len", "0").integer("router.short-max-len"));
        assertEquals(1.0, MalagasyConfig.defaults().set("injection.foreign-document-ratio", "1").decimal("injection.foreign-document-ratio"));
    }
}
