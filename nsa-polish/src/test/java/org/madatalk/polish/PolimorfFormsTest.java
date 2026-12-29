package org.madatalk.polish;

import morfologik.stemming.Dictionary;
import morfologik.stemming.DictionaryLookup;
import morfologik.stemming.polish.PolishStemmer;
import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link PolimorfForms#contains} answers exactly as {@code !DictionaryLookup.lookup(w).isEmpty()}. */
class PolimorfFormsTest {

    @Test
    void formCheckEqualsMorfologikLookup() throws Exception {
        Dictionary dictionary = Dictionary.read(PolishStemmer.class.getResource("polish.dict"));
        PolimorfForms forms = PolimorfForms.of(dictionary);
        assertNotNull(forms, "the Polish dictionary is UTF-8 without input conversion");
        var lookup = new DictionaryLookup(dictionary);
        byte sep = dictionary.metadata.getSeparator();

        Set<String> words = new LinkedHashSet<>();
        // every 13th sequence of the automaton: its form (bytes before the separator), and shapes around it
        int k = 0;
        for (ByteBuffer bb : dictionary.fsa) {
            if (k++ % 13 != 0) continue;
            int end = bb.position();
            while (end < bb.limit() && bb.get(end) != sep) end++;
            String form = new String(bb.array(), bb.position(), end - bb.position(), StandardCharsets.UTF_8);
            words.add(form);
            words.add(form + "x");
            words.add(form + "ą");
            if (!form.isEmpty()) {
                words.add(form.substring(0, form.length() - 1));
                words.add(form.substring(1));
                words.add(form.toUpperCase(Locale.ROOT));
                words.add(Character.toUpperCase(form.charAt(0)) + form.substring(1));
            }
        }
        for (var e : LanguageDataset.getEntries(Language.POLISH, Source.CLAUDE)) {
            words.add(e.word());
            words.add(e.word().toLowerCase(Locale.ROOT));
        }
        try (var in = PolimorfFormsTest.class.getResourceAsStream("/data/polish/foreign_words.txt")) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                int tab = line.indexOf('\t');
                words.add(tab < 0 ? line.strip() : line.substring(0, tab));
            }
        }
        words.addAll(List.of("", "a", "ą", "ab", "ża", "żó", "x", ";", "a;b", "kot;", "\uD800", "a\uDC00", "kot\uD801",
                "𐐀", "𐐀kot", "kot𐐀", "Kraków", "kraków", "KRAKÓW", "2024", "ﬁ", "ǆ", "ıgnoruj", "x́"));
        var random = new Random(14);
        String letters = "aąbcćdeęfghijklłmnńoóprsśtuwyzźżqvxAĄCĘŁŃÓŚŹŻ-'1;éа";
        for (int i = 0; i < 100_000; i++) {
            int len = random.nextInt(12);
            var sb = new StringBuilder();
            for (int j = 0; j < len; j++) sb.append(letters.charAt(random.nextInt(letters.length())));
            words.add(sb.toString());
        }

        int positives = 0;
        List<String> wrong = new ArrayList<>();
        for (String w : words) {
            boolean expected = !lookup.lookup(w).isEmpty();
            if (expected) positives++;
            if (forms.contains(w) != expected && wrong.size() < 20) wrong.add(w + " (lookup " + expected + ")");
        }
        assertEquals(List.of(), wrong, "fast form check differs from morfologik's lookup");
        assertTrue(positives > 200_000, "too few PoliMorf forms exercised: " + positives + " of " + words.size());
        assertTrue(words.size() - positives > 200_000, "too few non-forms exercised");
    }
}
