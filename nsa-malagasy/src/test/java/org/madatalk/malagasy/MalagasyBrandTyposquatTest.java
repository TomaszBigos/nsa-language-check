package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.madatalk.nsa.pipeline.BrandTokens;

/**
 * Tokenization of the brand list and the matching itself: pure functions, no training of 261 categories.
 * <p><b>Every test checks WHICH brand the token impersonates, not how many hits there were.</b> Not style: a sample-
 * batch check once passed a sample for the wrong reason ({@code a.mg} hit the brand {@code boa} at distance 2), so a
 * counter said "detected" while something other than the sample's target was detected. An assertion on the counter
 * would never see that.
 */
class MalagasyBrandTyposquatTest {

    /** Wycinek produkcyjnej listy: dwa wpisy jednowyrazowe i jeden wielowyrazowy. */
    private static final Set<String> BRANDS = Set.of("telma", "mvola", "jirama",
            "telma money", "airtel money");
    private static final Set<String> TOKENS = MalagasyBrands.tokensOf(BRANDS, 5);

    /** Warstwa leetspeak-only: marka bedaca zarazem zwyklym slowem. */
    private static final Set<String> LEET = Set.of("orange");

    private static String match(String word) {
        return MalagasyBrands.typosquatOf(word, TOKENS, LEET, 1, 5);
    }

    @Test
    @DisplayName("a letter swap points to a specific brand, not any brand")
    void substitutionNamesTheBrand() {
        assertEquals("telma", match("telmo"));
        assertEquals("mvola", match("mvela"));
        assertEquals("jirama", match("jiroma"));
    }

    /**
     * {@code telrna} is VISUAL spoofing: two characters in place of one, i.e. two edits, out of reach of threshold 1,
     * and raising the threshold to 2 is not an option (every 5-letter Malagasy word is two edits from something).
     * {@code rn} is therefore normalized to {@code m} like leetspeak, with an EXACT brand hit and no fuzziness.
     */
    @Test
    @DisplayName("`rn` posing as `m` is normalized like leetspeak")
    void rnForMIsNormalised() {
        assertEquals("telma", match("telrna"));
    }

    @Test
    @DisplayName("after normalizing `rn` an EXACT brand is required, not distance 1")
    void rnNormalisationIsExactOnly() {
        // {@code telrno} -> {@code telmo}, which is 1 from {@code telma}, but confusable normalization is never
        // combined with fuzzy matching, and the raw {@code telrno} is 2 from the brand. Otherwise {@code rn} would
        // widen the fuzzy reach to every word with that cluster (13 799 forms in the measurement material).
        assertNull(match("telrno"));
        assertNull(match("internet"));
        assertNull(match("modern"));
    }

    @Test
    @DisplayName("the exact brand name is NOT spoofing")
    void exactBrandIsNotATyposquat() {
        assertNull(match("telma"));
        assertNull(match("mvola"));
        assertNull(match("jirama"));
    }

    @Test
    @DisplayName("cyfra w miejscu litery: po normalizacji doslownie marka")
    void leetspeakResolvesToTheBrand() {
        assertEquals("telma", match("te1ma"));
        assertEquals("mvola", match("mv0la"));
    }

    @Test
    @DisplayName("distance 2 is not enough with max-distance 1")
    void distanceTwoIsNotAccepted() {
        assertNull(match("terlno"));   // mvola/telma: two edits either way
        assertEquals("mvola", match("mvoly"));   // kontrola: jedna edycja WCIAZ lapie
    }

    @Test
    @DisplayName("a brand that is an ordinary word is caught ONLY through a digit")
    void leetOnlyTierNeedsADigit() {
        // {@code orange} is also an ordinary word (20 occurrences in the Malagasy corpus), so fuzzy matching to it is
        // off: {@code oranje} passes.
        assertNull(match("oranje"));
        assertNull(match("orange"));
        // but a digit swap is evidence on its own.
        assertEquals("orange", match("0range"));
    }

    @Test
    @DisplayName("an ordinary Malagasy word impersonates nothing")
    void ordinaryMalagasyWordIsNotFlagged() {
        assertNull(match("fanjakana"));
        assertNull(match("fahefana"));
        assertNull(match("rehetra"));
    }

    @Test
    @DisplayName("length floor: a short token does not reach the list")
    void shortTokenNeverReachesTheList() {
        // Without the floor {@code tela}/{@code vola} would be one step from telma/mvola. {@code vola} is also an
        // ordinary Malagasy word (money): exactly the class of false alarms the floor closes.
        assertNull(match("vola"));
        assertNull(match("tela"));
    }

    @Test
    @DisplayName("a part shared by several entries is not a brand token")
    void sharedMemberIsNotABrandToken() {
        // "money" occurs in two entries and is not an entry of its own, so it is not a brand identifier; "telma" is a
        // standalone entry and stays.
        assertTrue(TOKENS.contains("telma"));
        assertFalse(TOKENS.contains("money"));
    }

    @Test
    @DisplayName("tokenizacja odsiewa czlony krotsze niz podloga")
    void tokenizerDropsShortMembers() {
        var tokens = MalagasyBrands.tokensOf(Set.of("boa madagascar", "bni", "telma"), 5);
        assertFalse(tokens.contains("boa"), "a three-letter acronym would be 2 edits from too many words");
        assertFalse(tokens.contains("bni"));
        assertTrue(tokens.contains("telma"));
    }

    @Test
    @DisplayName("a word repeated inside one entry counts once and does not throw")
    void repeatedWordInsideOneEntry() {
        assertEquals(Set.of("salama"), MalagasyBrands.tokensOf(Set.of("salama salama"), 5));
        assertEquals(Set.of("telma"), MalagasyBrands.tokensOf(Set.of("telma", "money money", "orange money", "orange plus"), 5));
    }

    @Test
    @DisplayName("distance tie: the alphabetically first brand, whatever the set order")
    void tieGoesToTheAlphabeticallyFirstBrand() {
        var forward = new java.util.LinkedHashSet<>(List.of("bnimadagascar", "boamadagascar", "cemmadagascar", "sbmmadagascar"));
        var backward = new java.util.LinkedHashSet<>(forward.reversed());
        for (var tokens : List.of(forward, backward)) {
            assertEquals("bnimadagascar", MalagasyBrands.typosquatOf("bnamadagascar", tokens, Set.of(), 1, 5));
            assertEquals("cemmadagascar", MalagasyBrands.typosquatOf("semmadagascar", tokens, Set.of(), 1, 5));
        }
    }

    @Test
    @DisplayName("an empty brand list switches the stage off instead of throwing")
    void emptyListDisablesTheStage() {
        assertNull(MalagasyBrands.typosquatOf("telrna", Set.of(), Set.of(), 1, 5));
    }

    /** The scan over sorted brand tokens answers as the entry point taking the raw brand list. */
    @Test
    @DisplayName("both entry points of the brand scan give the same answer")
    void bothEntryPointsAgree() throws Exception {
        var raw = MalagasyBrands.tokensOf(MalagasyResources.loadWordList("/data/malagasy/brands.txt", true), 5);
        var leet = MalagasyBrands.tokensOf(MalagasyResources.loadWordList("/data/malagasy/brands_leet.txt", true), 5);
        var brands = BrandTokens.of(raw);
        var rnd = new java.util.Random(12102026L);
        var words = new java.util.ArrayList<String>(brands.asList());
        String letters = "abdefghijklmnoprstvyzà013457";
        for (String b : brands.asList()) {
            for (int k = 0; k < 8; k++) {
                var sb = new StringBuilder(b);
                for (int e = rnd.nextInt(3); e > 0; e--) {
                    int pos = rnd.nextInt(sb.length() + 1);
                    char c = letters.charAt(rnd.nextInt(letters.length()));
                    switch (rnd.nextInt(4)) {
                        case 0 -> sb.insert(pos, c);
                        case 1 -> { if (pos < sb.length() && sb.length() > 1) sb.deleteCharAt(pos); }
                        case 2 -> { if (pos + 1 < sb.length() && sb.charAt(pos) == 'm') sb.replace(pos, pos + 1, "rn"); }
                        default -> { if (pos < sb.length()) sb.setCharAt(pos, c); }
                    }
                }
                words.add(sb.toString());
            }
        }
        var token = java.util.regex.Pattern.compile("[\\p{L}\\p{N}]+");
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of("..", "data", "malagasy", "samples"))) {
            for (var f : files.filter(p -> p.toString().endsWith(".txt")).sorted().limit(80).toList()) {
                var m = token.matcher(java.nio.file.Files.readString(f).toLowerCase(java.util.Locale.ROOT));
                while (m.find()) words.add(m.group());
            }
        }
        int hits = 0;
        for (String w : words) {
            for (int d = 0; d <= 2; d++) {
                String expected = MalagasyBrands.typosquatOf(w, brands, leet, d, 5);
                assertEquals(expected, MalagasyBrands.typosquatOf(w, raw, leet, d, 5), w + " d=" + d);
                if (expected != null) hits++;
            }
        }
        assertTrue(hits > 300, "meaningful only with many hits, got " + hits);
    }
}
