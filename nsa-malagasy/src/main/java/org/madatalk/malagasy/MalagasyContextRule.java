package org.madatalk.malagasy;

import org.madatalk.malagasy.model.MalagasyClassifyResponse.Via;
import org.madatalk.malagasy.model.MalagasyVerdict;

import java.util.BitSet;
import java.util.List;

/**
 * CONTEXT: the rescue of short words the length router abstained on. A short word carries no signal by itself, but
 * in a Malagasy document "an", "i", "am" stand between Malagasy words. A ROUTER word becomes MALAGASY when at least
 * {@code threshold} of its decided neighbours within {@code window} (and at least {@code minNeighbours} of them) are
 * MALAGASY.
 * <p>Neighbours are read from the first pass only, so a rescued word never becomes context for another (one seed
 * could otherwise spread along a foreign sentence); NEUTRAL neighbours are skipped, not counted against. The gate
 * that keeps the rule out of foreign documents is in {@link MalagasyDocumentClassifier}.
 */
final class MalagasyContextRule {

    private MalagasyContextRule() {
    }

    /**
     * @param verdicts      first-pass verdict per token, in document order
     * @param vias          first-pass stage per token, same order and size
     * @param window        how many tokens on each side count as context
     * @param threshold     required MALAGASY share of the decided neighbours
     * @param minNeighbours minimum decided neighbours before deciding anything
     * @return indices of the tokens that become MALAGASY {@code via=CONTEXT}
     */
    static BitSet rescue(List<MalagasyVerdict> verdicts, List<Via> vias,
                         int window, double threshold, int minNeighbours) {
        if (verdicts.size() != vias.size()) {
            throw new IllegalArgumentException(
                    "verdicts/vias size mismatch: " + verdicts.size() + " vs " + vias.size());
        }
        var rescued = new BitSet();
        int n = verdicts.size();
        for (int i = 0; i < n; i++) {
            // only the router's abstentions: a longer word NSA left NEUTRAL was judged on a real signal
            if (verdicts.get(i) != MalagasyVerdict.NEUTRAL || vias.get(i) != Via.ROUTER) {
                continue;
            }
            int decided = 0;
            int malagasy = 0;
            for (int j = Math.max(0, i - window); j < Math.min(n, i + window + 1); j++) {
                if (j == i) continue;
                var v = verdicts.get(j);
                if (v == MalagasyVerdict.NEUTRAL) continue;
                decided++;
                if (v == MalagasyVerdict.MALAGASY) malagasy++;
            }
            if (decided >= minNeighbours && (double) malagasy / decided >= threshold) {
                rescued.set(i);
            }
        }
        return rescued;
    }
}
