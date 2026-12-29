package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Cross-document verdict cache — never over capacity, recent entries survive, 0 = off. */
class VerdictCacheTest {

    @Test
    void disabledCacheStoresNothing() {
        var c = new VerdictCache<String, Integer>(0);
        assertFalse(c.enabled());
        c.put("a", 1);
        assertNull(c.get("a"));
        assertEquals(0, c.size());
    }

    @Test
    void neverHoldsMoreThanCapacityAndReturnsWhatWasPut() {
        var c = new VerdictCache<Integer, Integer>(100);
        for (int i = 0; i < 10_000; i++) {
            c.put(i, i * 7);
            assertTrue(c.size() <= 100, "size " + c.size() + " after " + i);
            Integer v = c.get(i);
            assertEquals(i * 7, v);
        }
        // every hit is the value stored under that key, never another key's
        for (int i = 0; i < 10_000; i++) {
            Integer v = c.get(i);
            if (v != null) assertEquals(i * 7, v);
        }
    }

    @Test
    void recentlyReadEntrySurvivesRotation() {
        var c = new VerdictCache<Integer, String>(10);   // generations of 5
        c.put(-1, "hot");
        for (int i = 0; i < 100; i++) {
            c.put(i, "x");
            assertEquals("hot", c.get(-1), "evicted after " + i);   // read = promoted to current
        }
    }

    @Test
    void pinnedEntriesSurviveAnyNumberOfRotations() {
        var c = new VerdictCache<Integer, String>(10);
        for (int i = 0; i < 100; i++) c.putPinned(-1 - i, "warm" + i);
        for (int i = 0; i < 10_000; i++) c.put(i, "x");
        for (int i = 0; i < 100; i++) assertEquals("warm" + i, c.get(-1 - i));
        assertTrue(c.size() <= 10, "pinned entries must not count toward rotation: " + c.size());
        var off = new VerdictCache<Integer, String>(0);
        off.putPinned(1, "x");
        assertNull(off.get(1));
    }

    @Test
    void concurrentUseKeepsValuesConsistent() {
        var c = new VerdictCache<Integer, Integer>(1000);
        IntStream.range(0, 200_000).parallel().forEach(i -> {
            int k = i % 3000;
            Integer v = c.get(k);
            if (v != null) assertEquals(k + 1, v);
            else c.put(k, k + 1);
        });
        assertTrue(c.size() <= 1000 + 64, "size " + c.size());   // a racing put may land after a rotation check
    }
}
