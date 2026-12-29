package org.madatalk.malagasy;

import org.madatalk.malagasy.model.MalagasyDocumentReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.MinoritySpans;

/** The injection, language and script signals of a Malagasy document report. Pure functions. */
final class MalagasySignals {

    private MalagasySignals() {
    }

    /**
     * Runs suspected of injection: a window of <b>hard</b> tokens (non-Malagasy, homoglyph, brand typosquat) that may
     * contain up to {@code maxGap} <b>soft</b> tokens (unknown words) between them, reported when the hard tokens
     * weigh at least {@code minRun}, trimmed to the first and last hard token. A Malagasy word closes the window.
     * Two classes instead of one plain run: legal acts have runs of 70+ unknown words (lists of names, acronyms),
     * so unknown words alone cannot form a run; they only glue a foreign clause broken by short words the router
     * abstains on ("de", "la").
     */
    static List<MalagasyDocumentReport.InjectionSpan> injectionSpans(List<String> tokens, List<Boolean> hard,
                                                                    List<Boolean> soft, int minRun, int maxGap) {
        var spans = new ArrayList<MalagasyDocumentReport.InjectionSpan>();
        int firstHard = -1, lastHard = -1, weight = 0;
        for (int i = 0; i < tokens.size(); i++) {
            if (hard.get(i)) {
                if (firstHard < 0) firstHard = i;
                lastHard = i;
                weight += DocumentSupport.tokenWeight(tokens.get(i));
                continue;
            }
            if (soft.get(i) && lastHard >= 0 && i - lastHard <= maxGap) continue;
            flush(tokens, firstHard, lastHard, weight, minRun, spans);
            firstHard = -1;
            lastHard = -1;
            weight = 0;
        }
        flush(tokens, firstHard, lastHard, weight, minRun, spans);
        return spans;
    }

    private static void flush(List<String> tokens, int first, int last, int weight, int minRun,
                              List<MalagasyDocumentReport.InjectionSpan> spans) {
        if (first < 0 || weight < minRun) return;
        spans.add(new MalagasyDocumentReport.InjectionSpan(first, List.copyOf(tokens.subList(first, last + 1))));
    }

    static List<MalagasyDocumentReport.InjectionSpan> minoritySpans(List<String> tokens, List<Set<String>> tags,
                                                                   String dominant, int minRun, int maxGap, boolean weighted) {
        return minoritySpans(tokens, tags, dominant, Set.of(), minRun, maxGap, weighted);
    }

    /**
     * Runs of tokens labelled differently from the dominant label: languages (a token can carry several, or none) or
     * scripts (exactly one). See {@link MinoritySpans}. {@code weighted}: a token counts by {@link
     * DocumentSupport#tokenWeight}, so an unspaced Chinese clause (one or two tokens) still reaches the minimum.
     */
    static List<MalagasyDocumentReport.InjectionSpan> minoritySpans(List<String> tokens, List<Set<String>> tags,
                                                                   String dominant, Set<String> related, int minRun,
                                                                   int maxGap, boolean weighted) {
        var spans = new ArrayList<MalagasyDocumentReport.InjectionSpan>();
        for (var span : MinoritySpans.build(tokens, tags, dominant, related, minRun, maxGap, weighted)) {
            spans.add(new MalagasyDocumentReport.InjectionSpan(span.first(),
                    List.copyOf(tokens.subList(span.first(), span.last() + 1))));
        }
        return spans;
    }

    /**
     * Zero-width characters between Latin letters ("val​io"): a word split on purpose so a literal filter misses
     * it. Reported as the pattern {@code invisible-in-word}. Latin only: a zero-width non-joiner is ordinary spelling
     * in Persian and Indic scripts.
     */
    static List<MalagasyDocumentReport.PatternInjectionMatch> invisibleInWord(String text) {
        var out = new ArrayList<MalagasyDocumentReport.PatternInjectionMatch>();
        if (!DocumentSupport.hasInvisible(text)) return out;
        for (int i = 1; i < text.length() - 1; i++) {
            if (!DocumentSupport.isInvisible(text.charAt(i))) continue;
            int j = i + 1;
            while (j < text.length() && DocumentSupport.isInvisible(text.charAt(j))) j++;
            if (j < text.length() && isLatinLetter(text.codePointBefore(i)) && isLatinLetter(text.codePointAt(j))) {
                int a = i, b = j;
                while (a > 0 && Character.isLetter(text.charAt(a - 1))) a--;
                while (b < text.length() && Character.isLetter(text.charAt(b))) b++;
                out.add(new MalagasyDocumentReport.PatternInjectionMatch(
                        "invisible-in-word", i, DocumentSupport.stripInvisible(text.substring(a, b))));
            }
            i = j - 1;
        }
        return out;
    }

    private static boolean isLatinLetter(int cp) {
        return Character.isLetter(cp) && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN;
    }
}
