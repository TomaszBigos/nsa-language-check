package org.madatalk.polish;

import org.madatalk.polish.model.DocumentReport;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.madatalk.nsa.pipeline.MinoritySpans;

/** The language and script signals of a Polish document report. Pure functions. */
final class PolishSignals {

    private static final String POLISH_LETTERS = "aąbcćdeęfghijklłmnńoóprsśtuvwxyzźżq";

    private PolishSignals() {
    }

    /** {@link #minoritySpans(List, List, String, Set, int, int)} with no related languages. */
    static List<DocumentReport.InjectionSpan> minoritySpans(List<String> tokens, List<Set<String>> tokenLanguages,
                                                            String dominant, int minRun, int maxGap) {
        return minoritySpans(tokens, tokenLanguages, dominant, singleton(dominant), minRun, maxGap);
    }

    /**
     * Runs of tokens in a language other than the dominant one: a foreign shell with an injected clause in a
     * different foreign language, which the Polish-or-not verdict cannot see. Untagged tokens and tokens of a
     * language in {@code related} are gaps (up to {@code maxGap}); a dominant-language token closes the window; a
     * window is reported only when one language in it reaches {@code minRun} (see {@link MinoritySpans}).
     */
    static List<DocumentReport.InjectionSpan> minoritySpans(List<String> tokens, List<Set<String>> tokenLanguages,
                                                            String dominant, Set<String> related, int minRun, int maxGap) {
        var spans = new ArrayList<DocumentReport.InjectionSpan>();
        for (var span : MinoritySpans.build(tokens, tokenLanguages, dominant, related, minRun, maxGap, false)) {
            spans.add(new DocumentReport.InjectionSpan(span.first(),
                    List.copyOf(tokens.subList(span.first(), span.last() + 1))));
        }
        return spans;
    }

    static Set<String> singleton(String language) {
        return language == null ? Set.of() : Set.of(language);
    }

    /**
     * Share of the Latin-script tokens with a letter outside the Polish alphabet (q, v, x count as Polish);
     * non-Latin tokens are left out (script changes have their own signal).
     */
    static double foreignLetterShare(List<String> lowerTokens) {
        int latin = 0, foreign = 0;
        for (String token : lowerTokens) {
            boolean isLatin = true, hasForeign = false;
            for (int i = 0; i < token.length(); ) {
                int cp = token.codePointAt(i);
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                    isLatin = false;
                    break;
                }
                if (POLISH_LETTERS.indexOf(cp) < 0) hasForeign = true;
                i += Character.charCount(cp);
            }
            if (!isLatin) continue;
            latin++;
            if (hasForeign) foreign++;
        }
        return latin == 0 ? 0.0 : (double) foreign / latin;
    }
}
