package org.madatalk.malagasy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.madatalk.malagasy.model.MalagasyClassifyResponse.Via;
import org.madatalk.malagasy.model.MalagasyVerdict;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the document-level context rescue. No Spring, no 261-category
 * NSA warmup — the rule is a pure function of two parallel lists, which is
 * exactly why {@link MalagasyContextRule} is a separate class (same split as
 * {@link MalagasyMorphology} and, on the Polish side, InjectionPatternDetector).
 *
 * <p>The shapes tested here are the ones the measurement actually found:
 * a short token inside a run of Malagasy words (the constitution's {@code an},
 * {@code i}, {@code am}), the same token inside a foreign document, and the
 * abstention-dense stretches where NEUTRAL neighbours would otherwise vote.
 */
class MalagasyContextRuleTest {

    /** Production parameters: window +-3, 80% of at least 3 decided neighbours. */
    private static java.util.BitSet rescue(String pattern) {
        var verdicts = new ArrayList<MalagasyVerdict>();
        var vias = new ArrayList<Via>();
        for (char c : pattern.toCharArray()) {
            switch (c) {
                case 'M' -> { verdicts.add(MalagasyVerdict.MALAGASY); vias.add(Via.CATEGORY_DATASET); }
                case 'F' -> { verdicts.add(MalagasyVerdict.NON_MALAGASY); vias.add(Via.FOREIGN_DICT); }
                case 'r' -> { verdicts.add(MalagasyVerdict.NEUTRAL); vias.add(Via.ROUTER); }
                case 'n' -> { verdicts.add(MalagasyVerdict.NEUTRAL); vias.add(Via.NSA); }
                default -> throw new IllegalArgumentException("unknown token class: " + c);
            }
        }
        return MalagasyContextRule.rescue(verdicts, vias, 3, 0.8, 3);
    }

    @Test
    @DisplayName("a short token between Malagasy words is rescued")
    void rescuesRouterTokenAmongMalagasy() {
        var rescued = rescue("MMMrMMM");
        assertTrue(rescued.get(3));
        assertEquals(1, rescued.cardinality());
    }

    @Test
    @DisplayName("the same token between foreign words is NOT rescued")
    void leavesRouterTokenAmongForeign() {
        assertTrue(rescue("FFFrFFF").isEmpty());
    }

    @Test
    @DisplayName("80% threshold: one foreign neighbour in six rescues, two do not")
    void appliesThresholdToDecidedNeighbours() {
        assertTrue(rescue("MMFrMMM").get(3));         // 5/6 = 83% >= 80%
        assertTrue(rescue("MFFrMMM").isEmpty());      // 4/6 = 67%
    }

    @Test
    @DisplayName("too few decided neighbours: the rule abstains")
    void needsMinimumNeighbours() {
        assertTrue(rescue("MMr").isEmpty());          // only 2 neighbours
        assertFalse(rescue("MMMr").isEmpty());        // 3 neighbours, threshold met
    }

    @Test
    @DisplayName("a NEUTRAL neighbour does not vote, neither for nor against")
    void neutralNeighboursAbstain() {
        // Three Malagasy neighbours and two abstaining ones: if NEUTRAL counted as a vote against, the rule would
        // refuse exactly in the dense router stretches it exists for.
        assertTrue(rescue("nMMMrn").get(4));
    }

    @Test
    @DisplayName("ONLY router abstentions are rescued, not NSA abstentions")
    void onlyRouterAbstentionsAreEligible() {
        assertTrue(rescue("MMMnMMM").isEmpty());
    }

    @Test
    @DisplayName("the window ends at the document edges")
    void windowClampsAtDocumentEdges() {
        assertTrue(rescue("rMMM").get(0));
        assertTrue(rescue("MMMr").get(3));
    }

    @Test
    @DisplayName("neighbours come from the FIRST pass: a rescued token is not context")
    void rescuedTokensAreNotContextForOthers() {
        // If the rule read its own output, {@code r} at position 4 would be rescued by position 3 and the chain would
        // propagate. It reads the first pass, so position 4 has only two decided neighbours.
        var rescued = rescue("MMMrrrr");
        assertTrue(rescued.get(3));
        assertFalse(rescued.get(4));
        assertEquals(1, rescued.cardinality());
    }

    @Test
    @DisplayName("empty document and mismatched list lengths")
    void handlesEmptyAndMismatchedInput() {
        assertTrue(MalagasyContextRule.rescue(List.of(), List.of(), 3, 0.8, 3).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> MalagasyContextRule.rescue(
                List.of(MalagasyVerdict.MALAGASY), List.of(), 3, 0.8, 3));
    }
}
