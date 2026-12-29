package org.madatalk.language;

import org.madatalk.nsa.data.LanguageDataset.Language;

import java.util.List;
import java.util.Set;

/** What a {@link WordStageProvider} may read: the language's lists and its own files in the data directory. */
public interface LanguageData {

    Language language();

    /** {@code function_words.txt} (empty when {@code whitelist} is off). */
    Set<String> functionWords();

    /** {@code dictionary.txt} (empty when {@code dictionary} is off). */
    Set<String> dictionary();

    /** The words of the category dataset, lowercase. */
    Set<String> categoryWords();

    /** A word of any of the three lists above. */
    default boolean isListed(String word) {
        return functionWords().contains(word) || dictionary().contains(word) || categoryWords().contains(word);
    }

    /** The language's own scripts. */
    Set<Character.UnicodeScript> scripts();

    /** The lines of a file of the language (UTF-8, trimmed, blank lines skipped); missing or empty = an error. */
    List<String> lines(String file);
}
