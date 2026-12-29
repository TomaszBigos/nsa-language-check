package org.madatalk.nsa.pipeline;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Closely related languages that the foreign word lists cannot tell apart in running text
 * (/ minoritygap). On the world-constitutions
 * gate the minority-language signal fired on 64/330 foreign acts in pl and 52/341 in mg, mostly one
 * language read as its neighbour: Bosnian/Croatian as `mk` (scheme B of the Macedonian
 * transliteration in build_foreign_words.py IS the Serbo-Croatian Latin alphabet), Spanish as `gl`,
 * Swedish as `no`/`da`, Czech as `sk`. `mk` sits in both Slavic groups: its scheme A spelling is the
 * Russian one. Shared by both pipelines' {@code injection.minority-related-languages}.
 */
public final class RelatedLanguages {

    static final List<Set<String>> GROUPS = List.of(
            Set.of("bs", "hr", "sr", "sl", "mk"),
            Set.of("ru", "uk", "be", "bg", "mk"),
            Set.of("cs", "sk"),
            Set.of("es", "pt", "gl", "ca"),
            Set.of("da", "no", "sv"),
            Set.of("id", "ms"),
            Set.of("nl", "af"));

    private RelatedLanguages() {
    }

    /** The language itself plus every member of each group it belongs to; empty for {@code null}. */
    public static Set<String> of(String language) {
        if (language == null) return Set.of();
        var out = new HashSet<String>();
        out.add(language);
        for (var group : GROUPS) {
            if (group.contains(language)) out.addAll(group);
        }
        return Set.copyOf(out);
    }
}
