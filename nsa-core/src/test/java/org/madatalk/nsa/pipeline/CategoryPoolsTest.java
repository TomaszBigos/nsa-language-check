package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;
import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;
import org.madatalk.nsa.Charsets;
import org.madatalk.nsa.HammingMatching;
import org.madatalk.nsa.MatchingStrategy;
import org.madatalk.nsa.RContiguousMatching;
import org.madatalk.nsa.UniformRandomCandidateGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** {@code fitsFirst} jumping between candidate categories == testing every category in turn. */
class CategoryPoolsTest {

    @Test
    void skippingFitsFirstEqualsTheCategoryLoop() {
        var categories = LanguageDataset.getCategories(Language.MALAGASY, Source.MERGED).stream().limit(70).toList();
        var words = words(categories);
        int fits = 0, asked = 0;
        for (int seeds : new int[]{1, 2}) {
            for (MatcherKind kind : MatcherKind.values()) {
                MatchingStrategy strategy = kind == MatcherKind.HAMMING ? new HammingMatching(4, 6) : new RContiguousMatching(3);
                var pools = new CategoryPools();
                pools.warmup(kind, strategy, categories, new CategoryPools.Training(Language.MALAGASY, Source.MERGED,
                        3000, 42, seeds, new UniformRandomCandidateGenerator(Charsets.LATIN_LOWER), "uniform", null));
                for (String w : words) {
                    var all = pools.fitsAll(w, kind);   // every fitting category, in category order
                    for (int minFits = 1; minFits <= 3; minFits++) {
                        var expected = all.subList(0, Math.min(minFits, all.size()));
                        assertEquals(expected, pools.fitsFirst(w, kind, minFits),
                                "word=" + w + " kind=" + kind + " seeds=" + seeds + " minFits=" + minFits);
                        asked++;
                        if (!expected.isEmpty()) fits++;
                    }
                }
            }
        }
        assertTrue(fits > asked / 10 && fits < asked - asked / 10, "fits " + fits + " of " + asked);
    }

    /** Words of the categories (self), the same with an edit or two, foreign words, odd characters. */
    private static List<String> words(List<String> categories) {
        var rnd = new Random(13102026L);
        var out = new ArrayList<>(List.of("", "a", "zzzzzz", "computer", "москва", "ab#cd", "tanàna", "Fanjakana"));
        for (String c : categories) {
            var entries = LanguageDataset.getWordsByCategory(Language.MALAGASY, Source.MERGED, c);
            for (int i = 0; i < 6 && i < entries.size(); i++) {
                String w = entries.get(rnd.nextInt(entries.size())).toLowerCase(java.util.Locale.ROOT);
                out.add(w);
                var sb = new StringBuilder(w);
                for (int e = 1 + rnd.nextInt(2); e > 0 && sb.length() > 1; e--) {
                    sb.setCharAt(rnd.nextInt(sb.length()), (char) ('a' + rnd.nextInt(26)));
                }
                out.add(sb.toString());
            }
        }
        return out;
    }
}
