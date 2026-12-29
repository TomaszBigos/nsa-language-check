package org.madatalk.polish;

import morfologik.stemming.Dictionary;
import morfologik.stemming.DictionaryLookup;
import morfologik.stemming.WordData;
import morfologik.stemming.polish.PolishStemmer;

/**
 * The PoliMorf dictionary of Polish inflected forms (morfologik-polish, ~4.6 million forms in a compiled automaton).
 * The dictionary is immutable; morfologik's lookup keeps traversal buffers, so there is one per thread.
 */
final class Polimorf {

    private final ThreadLocal<DictionaryLookup> lookup;
    /** The form check without decoding base forms and tags; null when the dictionary does not allow it. */
    private final PolimorfForms forms;

    Polimorf() {
        Dictionary dictionary;
        try {
            dictionary = Dictionary.read(PolishStemmer.class.getResource("polish.dict"));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load morfologik polish.dict", e);
        }
        this.lookup = ThreadLocal.withInitial(() -> new DictionaryLookup(dictionary));
        this.forms = PolimorfForms.of(dictionary);
    }

    /** Whether {@code word} (lowercase) is a Polish inflected form. */
    boolean isForm(String word) {
        return forms != null ? forms.contains(word) : !lookup.get().lookup(word).isEmpty();
    }

    /** Whether PoliMorf tags {@code word} as an abbreviation written with a period ({@code brev:pun}: np, tzn, ok). */
    boolean isPeriodAbbreviation(String word) {
        for (WordData entry : lookup.get().lookup(word)) {
            CharSequence tag = entry.getTag();
            if (tag != null && tag.toString().contains("brev:pun")) return true;
        }
        return false;
    }
}
