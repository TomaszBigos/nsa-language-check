package org.madatalk.polish;

import org.madatalk.polish.model.RankResponse.Entry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 *Set.of/Map.of audit: rank ties must not depend on the order the entries arrive in — they came out of an
 * unordered parallel stream, in an order set by the common pool's parallelism.
 */
class PolishRankOrderTest {

    private static Entry entry(String category, int matched) {
        return new Entry(category, matched == 0, matched, 150);
    }

    @Test
    void fewerMatchedDetectorsFirstAndTiesByCategoryName() {
        var expected = List.of(entry("desserts", 0), entry("given-names", 0), entry("law", 0),
                entry("apiculture", 3), entry("radio", 3), entry("proverbs", 7));
        var random = new Random(42);
        for (int i = 0; i < 20; i++) {
            var shuffled = new ArrayList<>(expected);
            Collections.shuffle(shuffled, random);
            assertEquals(expected, shuffled.stream().sorted(PolishClassifier.RANK_ORDER).toList(), shuffled.toString());
            assertEquals(expected, shuffled.parallelStream().sorted(PolishClassifier.RANK_ORDER).toList());
        }
    }
}
