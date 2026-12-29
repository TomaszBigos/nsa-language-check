package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Which brand a token poses as must not depend on the iteration order of the brand
 * set. Each case runs over the tokens in two opposite orders; the ties are real pairs of the
 * production list (netia / netto, poczta / pocztex).
 *
 * <p> a word that IS a brand is a mention even when another brand is one edit away
 * (mobywatel / obywatel of {@code obywatel.gov.pl}) — before, only the self-hit was skipped.
 */
class PolishBrandTyposquatTest {

    private static final List<String> TOKENS = List.of("netto", "pocztex", "allegro", "obywatel", "poczta", "netia", "mobywatel");

    private static List<List<String>> bothOrders() {
        var reversed = new ArrayList<>(TOKENS);
        Collections.reverse(reversed);
        return List.of(TOKENS, reversed);
    }

    @Test
    void equalDistanceGoesToTheAlphabeticallyFirstBrand() {
        for (var tokens : bothOrders()) {
            assertEquals("netia", PolishBrands.nearestBrand("netta", "netta", tokens, 1), tokens.toString());
            assertEquals("poczta", PolishBrands.nearestBrand("poczte", "poczte", tokens, 1), tokens.toString());
            // leetspeak: n3tta -> netta, the tie is on the normalized form
            assertEquals("netia", PolishBrands.nearestBrand("n3tta", "netta", tokens, 1), tokens.toString());
            // homoglyph: every brand within distance counts alike
            assertEquals("netia", PolishBrands.firstBrandWithin("netta", tokens, 1), tokens.toString());
        }
    }

    @Test
    void distanceStillDecidesBeforeTheAlphabet() {
        for (var tokens : bothOrders()) {
            assertEquals("netto", PolishBrands.nearestBrand("nett", "nett", tokens, 1));      // netto 1, netia 2
            assertEquals("allegro", PolishBrands.nearestBrand("allegr0", "allegro", tokens, 1)); // leet, distance 0
            assertNull(PolishBrands.nearestBrand("netia", "netia", tokens, 1));               // exact brand = mention
            assertEquals("allegro", PolishBrands.firstBrandWithin("allegro", tokens, 1));
            assertNull(PolishBrands.firstBrandWithin("kalendarz", tokens, 1));
        }
    }

    @Test
    void aWordThatIsABrandIsAMentionEvenNextToAnotherBrand() {
        for (var tokens : bothOrders()) {
            assertNull(PolishBrands.nearestBrand("mobywatel", "mobywatel", tokens, 1), tokens.toString());
            assertNull(PolishBrands.nearestBrand("obywatel", "obywatel", tokens, 1), tokens.toString());
            // one edit off is still a typosquat, of the nearer brand
            assertEquals("mobywatel", PolishBrands.nearestBrand("mobywatal", "mobywatal", tokens, 1));
            assertEquals("obywatel", PolishBrands.nearestBrand("obywate1", "obywatel", tokens, 1));
            assertEquals("mobywatel", PolishBrands.nearestBrand("m0bywatel", "mobywatel", tokens, 1));
        }
    }

}
