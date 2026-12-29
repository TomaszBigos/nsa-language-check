package org.madatalk.nsa.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PipelineConfigTest {

    static final class TestConfig extends PipelineConfig<TestConfig> {
        TestConfig() {
            super(defaults());
        }

        static Map<String, Object> defaults() {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("flag", true);
            d.put("count", 3);
            d.put("seed", 42L);
            d.put("ratio", 0.5);
            d.put("name", "claude");
            return d;
        }
    }

    @Test
    void defaultsAreReadable() {
        var c = new TestConfig();
        assertEquals(true, c.bool("flag"));
        assertEquals(3, c.integer("count"));
        assertEquals(42L, c.longValue("seed"));
        assertEquals(0.5, c.decimal("ratio"));
        assertEquals("claude", c.string("name"));
    }

    @Test
    void setParsesToTheTypeOfTheDefault() {
        var c = new TestConfig().setAll(Map.of("flag", "FALSE", "count", " 7 ", "seed", "99", "ratio", "0.8", "name", "merged"));
        assertFalse(c.bool("flag"));
        assertEquals(7, c.integer("count"));
        assertEquals(99L, c.longValue("seed"));
        assertEquals(0.8, c.decimal("ratio"));
        assertEquals("merged", c.string("name"));
    }

    @Test
    void unknownKeyFails() {
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("flga", "true"));
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().bool("flga"));
    }

    @Test
    void wrongTypeFails() {
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("flag", "yes"));
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("count", "3.5"));
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("ratio", "abc"));
    }

    @Test
    void instancesDoNotShareState() {
        var a = new TestConfig().set("count", "9");
        assertEquals(3, new TestConfig().integer("count"));
        assertEquals(9, a.integer("count"));
    }

    //a: NaN as a ratio threshold used to be accepted and made the gate silently inactive.

    static final class RangedConfig extends PipelineConfig<RangedConfig> {
        RangedConfig() {
            super(TestConfig.defaults(), Map.of("ratio", Range.RATIO, "count", Range.atLeast(1)));
        }
    }

    @Test
    void doublesMustBeFinite() {
        for (String v : new String[]{"NaN", "Infinity", "-Infinity"}) {
            var e = assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("ratio", v));
            assertTrue(e.getMessage().contains("not a finite number"), e.getMessage());
        }
    }

    @Test
    void numbersWithoutARangeMustBeNonNegative() {
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("count", "-1"));
        assertThrows(IllegalArgumentException.class, () -> new TestConfig().set("ratio", "-0.1"));
        assertEquals(0, new TestConfig().set("count", "0").integer("count"));
        assertEquals(-7L, new TestConfig().set("seed", "-7").longValue("seed"), "a Long (the seed) is free");
    }

    @Test
    void declaredRangesAreEnforcedAtTheBounds() {
        var e = assertThrows(IllegalArgumentException.class, () -> new RangedConfig().set("ratio", "1.5"));
        assertTrue(e.getMessage().contains("[0, 1]"), e.getMessage());
        assertEquals(1.0, new RangedConfig().set("ratio", "1").decimal("ratio"));
        assertEquals(0.0, new RangedConfig().set("ratio", "0").decimal("ratio"));
        e = assertThrows(IllegalArgumentException.class, () -> new RangedConfig().set("count", "0"));
        assertTrue(e.getMessage().contains(">= 1"), e.getMessage());
        assertEquals(1, new RangedConfig().set("count", "1").integer("count"));
    }

    @Test
    void aRejectedValueLeavesTheOldOne() {
        var c = new RangedConfig();
        assertThrows(IllegalArgumentException.class, () -> c.set("ratio", "NaN"));
        assertEquals(0.5, c.decimal("ratio"));
    }

    @Test
    void defaultsAndRangesAreCheckedAtConstruction() {
        final class BadDefault extends PipelineConfig<BadDefault> {
            BadDefault() {
                super(TestConfig.defaults(), Map.of("ratio", new Range(0.6, 1)));
            }
        }
        final class RangeOnAString extends PipelineConfig<RangeOnAString> {
            RangeOnAString() {
                super(TestConfig.defaults(), Map.of("name", Range.RATIO));
            }
        }
        assertThrows(IllegalArgumentException.class, BadDefault::new);
        assertThrows(IllegalArgumentException.class, RangeOnAString::new);
    }
}
