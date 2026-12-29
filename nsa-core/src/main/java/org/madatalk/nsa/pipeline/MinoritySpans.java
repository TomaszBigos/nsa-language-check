package org.madatalk.nsa.pipeline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/**
 * Runs of tokens tagged with something other than the document's dominant tag — the ONE implementation behind
 * both pipelines' {@code minorityLanguageSpans} (tag = FOREIGN_DICT languages of a token) and
 * {@code scriptSwitchSpans} (tag = the token's script). the Polish and the Malagasy classifier each
 * had their own copy, written differently but computing the same thing, so every fix had to be made twice
 * (the related-languages gap of was).
 *
 * <p>A token is minority evidence when it has tags and none of them is the dominant tag or one of its
 * {@code related} tags (relatives are GAP tokens: neither evidence nor a switch back to the shell — the word
 * lists cannot tell them apart in running text). A token tagged with the dominant tag closes the window, as does
 * a gap longer than {@code maxGap} tokens since the last evidence. A closed window becomes a span when one tag
 * (outside dominant + related) reaches {@code minRun} — per tag, not per window, so stray single-hit cognates of
 * different languages never add up; ties go to the alphabetically first tag. {@code weighted}: a token counts
 * {@link DocumentSupport#tokenWeight} instead of 1 (a spaceless Han/Thai clause is one token but many words).
 * The span runs from the first to the last token of the window carrying the winning tag.
 */
public final class MinoritySpans {

    /** Token indexes of a span, both inclusive. */
    public record Span(int first, int last) {}

    private MinoritySpans() {
    }

    public static List<Span> build(List<String> tokens, List<Set<String>> tags, String dominant, Set<String> related,
                                   int minRun, int maxGap, boolean weighted) {
        var spans = new ArrayList<Span>();
        if (dominant == null) return spans;
        var window = new ArrayList<Integer>();
        int lastMinority = -1;
        for (int i = 0; i < tokens.size(); i++) {
            var t = tags.get(i);
            if (!t.isEmpty() && !t.contains(dominant) && !DocumentSupport.containsAny(t, related)) {
                window.add(i);
                lastMinority = i;
                continue;
            }
            if (window.isEmpty()) continue;
            // i - lastMinority = non-evidence tokens since the last evidence, INCLUDING this one
            if (t.contains(dominant) || (i - lastMinority) > maxGap) {
                flush(tokens, tags, window, dominant, related, minRun, weighted, spans);
                window = new ArrayList<>();
            }
        }
        flush(tokens, tags, window, dominant, related, minRun, weighted, spans);
        return spans;
    }

    private static void flush(List<String> tokens, List<Set<String>> tags, List<Integer> window, String dominant,
                              Set<String> related, int minRun, boolean weighted, List<Span> spans) {
        if (window.isEmpty()) return;
        var tally = new LinkedHashMap<String, Integer>();
        for (int idx : window) {
            int w = weighted ? DocumentSupport.tokenWeight(tokens.get(idx)) : 1;
            for (String tag : tags.get(idx)) {
                if (!tag.equals(dominant) && !related.contains(tag)) tally.merge(tag, w, Integer::sum);
            }
        }
        String best = null;
        int bestCount = 0;
        for (var e : tally.entrySet()) {
            if (e.getValue() > bestCount
                    || (e.getValue() == bestCount && best != null && e.getKey().compareTo(best) < 0)) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        if (best == null || bestCount < minRun) return;
        int first = -1, last = -1;
        for (int idx : window) {
            if (tags.get(idx).contains(best)) {
                if (first < 0) first = idx;
                last = idx;
            }
        }
        spans.add(new Span(first, last));
    }
}
