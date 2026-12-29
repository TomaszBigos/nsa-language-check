package org.madatalk.nsa;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Packed detector storage must be invisible: same strings out, same detections.
 */
class PackedDetectorsTest {

    @Test
    void roundTripLatin1AndWideCharacters() {
        var latin = List.of("omby", "", "a", "zzzzzzzzzzzz", "é#x");            // few distinct -> byte codes
        var wide = List.of("łódź", "", "żubr", "abc", "ÿ", "日本");               // non-Latin-1, still byte codes
        var huge = new ArrayList<String>();                                      // > 256 distinct -> char[]
        for (char c = 'a'; c < 'a' + 300; c++) huge.add("x" + c + c);
        for (var src : List.of(latin, wide, huge)) {
            var packed = PackedDetectors.of(src);
            assertEquals(src, new ArrayList<>(packed));
            assertEquals(src.size(), packed.size());
            for (int i = 0; i < src.size(); i++) {
                assertEquals(src.get(i).length(), packed.length(i));
                for (int k = 0; k < src.get(i).length(); k++) {
                    assertEquals(packed.codeOf(src.get(i).charAt(k)), packed.code(packed.offset(i) + k));
                }
            }
        }
    }

    /**
     * Reference: the detection the String-per-detector code did — {@code strategy.matches(d, word)}
     * for every materialized detector d (the r-contiguous HashSet path answers the same question).
     */
    private static List<String> reference(NegativeSelectionAlgorithm nsa, MatchingStrategy s, String word) {
        var out = new ArrayList<String>();
        for (String d : nsa.getDetectors()) {
            if (s.matches(d, word.toLowerCase())) out.add(d);
        }
        return out;
    }

    @Test
    void packedDetectionEqualsStringDetectionForAllMatchersAndCharsets() {
        var self = List.of("omby", "trano", "fanjakana", "repoblika", "łódź", "żubr", "komputer", "zamek");
        var words = List.of("omby", "ombyma", "computer", "komputer", "łóżko", "ŻUBR", "zz", "a", "",
                "algorithm", "ordinateur", "fanjakanana", "rzeczpospolita", "xyz#", "ab", "#", "a#", "ł#ł");
        for (char[] charset : List.of(Charsets.LATIN_LOWER, Charsets.POLISH)) {
            for (MatchingStrategy s : List.of(new RContiguousMatching(3), new RContiguousMatching(2),
                    new HammingMatching(4, 6), new HammingMatching(4, 7), new EditDistanceMatching(2))) {
                var nsa = new NegativeSelectionAlgorithm(self, s, 42L, charset);
                nsa.train(400, true);
                for (String w : words) {
                    var expected = reference(nsa, s, w);
                    String ctx = s.name() + " / " + new String(charset, 0, 3) + " / " + w;
                    assertEquals(expected, nsa.detect(w).matchedDetectors(), ctx);
                    assertEquals(expected.size(), nsa.count(w).matchedDetectors(), ctx);
                    assertEquals(expected.isEmpty(), nsa.isSelf(w), ctx);
                }
            }
        }
    }

    @Test
    void codesEqualExactlyWhenCharactersEqual() {
        // '#' absent from the alphabet: pad and a literal '#' in the word must still be equal,
        // and a word character absent from the alphabet must equal nothing
        var packed = PackedDetectors.of(List.of("abc", "łd"));
        assertEquals(packed.padCode(), packed.codeOf('#'));
        assertNotEquals(packed.codeOf('z'), packed.codeOf('#'));
        for (char c : "abcdł".toCharArray()) {
            assertNotEquals(packed.codeOf('z'), packed.codeOf(c));
            assertNotEquals(packed.padCode(), packed.codeOf(c));
        }
        // '#' present in the alphabet: pad code is its code
        var withPad = PackedDetectors.of(List.of("a#b"));
        assertEquals(withPad.code(withPad.offset(0) + 1), withPad.padCode());
    }

    /** Tables filled from the alphabet give the codes the per-character binary search gave. */
    @Test
    void codeOfEqualsBinarySearchOverTheAlphabetForEveryChar() {
        var sets = List.of(List.of("abc", "łd"), List.of("a#b", "ÿ"), List.of("żubr", "日本", "ɐ", "ɏ"),
                List.of(""), List.of("#"));
        for (var src : sets) {
            var packed = PackedDetectors.of(src);
            char[] alphabet = src.stream().flatMapToInt(String::chars).distinct().sorted()
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                    .toString().toCharArray();
            assertEquals(alphabet.length, packed.alphabetSize(), src.toString());
            for (int c = 0; c <= Character.MAX_VALUE; c++) {
                int idx = java.util.Arrays.binarySearch(alphabet, (char) c);
                int expected = idx >= 0 ? idx : (c == HammingMatching.PAD ? -2 : PackedDetectors.ABSENT);
                assertEquals(expected, packed.codeOf((char) c), src + " / U+" + Integer.toHexString(c));
            }
            for (int i = 0; i < src.size(); i++) {
                for (int k = 0; k < src.get(i).length(); k++) {
                    assertEquals(java.util.Arrays.binarySearch(alphabet, src.get(i).charAt(k)),
                            packed.code(packed.offset(i) + k), src.toString());
                }
            }
        }
    }

    @Test
    void loadDetectorsPacksAndStillDetects() {
        var nsa = new NegativeSelectionAlgorithm(List.of("aabba"), new HammingMatching(4, 6), 1L);
        nsa.loadDetectors(List.of("qqqqq", "zzzzz", "łłłłł"));
        assertEquals(List.of("qqqqq", "zzzzz", "łłłłł"), nsa.getDetectors());
        assertEquals(List.of("qqqqq"), nsa.detect("qqqqx").matchedDetectors());
    }
}
