package org.madatalk.language;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.madatalk.language.model.Verdict;
import org.madatalk.language.model.Via;
import org.madatalk.nsa.pipeline.MatcherKind;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The configurable word steps: order, the affix step, steps of a language's own code. */
class StagesTest {

    @TempDir
    static Path root;
    static Path dir;

    @BeforeAll
    static void language() throws Exception {
        dir = root.resolve("stagetest");
        Files.createDirectories(dir.resolve("words"));
        Files.writeString(dir.resolve("categories.txt"), "home\n");
        Files.writeString(dir.resolve("words").resolve("home.csv"),
                "ház,house\nasztal,table\nszék,chair\nablak,window\najtó,door\nszoba,room\nkonyha,kitchen\nfal,wall\n");
        Files.writeString(dir.resolve("function_words.txt"), "a\naz\nés\nhogy\n");
        Files.writeString(dir.resolve("suffixes.txt"), "-ak\n-ban\n-ben\n-ok\n-on\n");
        Files.writeString(dir.resolve("foreign_words.txt"), "house\ten\nhausen\tde\n");
    }

    static LanguageConfig cfg() {
        return LanguageConfig.defaults().set("language", "stagetest").set("data-dir", dir.toString())
                .set("nsa.cache", "false").set("detectors", "200");
    }

    @Test
    void theDefaultOrderIsTheBuiltInOne() {
        var c = LanguageClassifier.create(cfg());
        assertEquals(List.of(LanguageWordClassifier.DEFAULT_STAGES.split(",")), c.stages());
        assertEquals(Via.NSA, c.classify("házakban", MatcherKind.HAMMING).via());   // no affix step by default
    }

    @Test
    void theAffixStepStripsStackedEndings() {
        var c = LanguageClassifier.create(cfg().set("stages", "whitelist,category-dataset,affix,foreign-dict,router,typo"));
        var r = c.classify("házakban", MatcherKind.HAMMING);                         // ház + ak + ban
        assertEquals(Via.AFFIX, r.via());
        assertEquals("ház", r.related());
        assertEquals(Via.AFFIX, c.classify("asztalon", MatcherKind.HAMMING).via());
        var one = LanguageClassifier.create(cfg().set("stages", "category-dataset,affix").set("affix.max-strips", "1"));
        assertTrue(one.classify("házakban", MatcherKind.HAMMING).via() != Via.AFFIX, "two endings need two strips");
        var longStem = LanguageClassifier.create(cfg().set("stages", "category-dataset,affix").set("affix.min-stem", "4"));
        assertTrue(longStem.classify("házak", MatcherKind.HAMMING).via() != Via.AFFIX, "ház is shorter than 4");
    }

    @Test
    void theAffixStepNeedsItsFile(@TempDir Path other) throws Exception {
        Files.createDirectories(other.resolve("words"));
        Files.writeString(other.resolve("categories.txt"), "home\n");
        Files.writeString(other.resolve("words").resolve("home.csv"), "ház,house\nszoba,room\n");
        var c = LanguageConfig.defaults().set("language", "nosuffixes").set("data-dir", other.toString())
                .set("nsa.cache", "false").set("whitelist", "false").set("foreign-dict", "false")
                .set("nsa.markov", "false").set("stages", "category-dataset,affix");
        var e = assertThrows(IllegalStateException.class, () -> LanguageClassifier.create(c));
        assertTrue(e.getMessage().contains("suffixes.txt"), e.getMessage());
    }

    @Test
    void aStepOfTheLanguagesOwnCode() {
        WordStageProvider tripled = new WordStageProvider() {
            public String name() {
                return "tripled-letters";
            }

            public WordStage create(LanguageData data) {
                assertTrue(data.isListed("ház"));
                return w -> w.text().matches(".*(.)\\1\\1.*") ? w.plugin(Verdict.FOREIGN, name(), null) : null;
            }
        };
        var c = LanguageClassifier.create(cfg().set("stages", "whitelist,category-dataset,tripled-letters,typo"),
                List.of(tripled));
        var r = c.classify("szooobaxx", MatcherKind.HAMMING);
        assertEquals(Via.PLUGIN, r.via());
        assertEquals(Verdict.FOREIGN, r.verdict());
        assertEquals("tripled-letters", r.related());
        assertEquals(Via.CATEGORY_DATASET, c.classify("szoba", MatcherKind.HAMMING).via());
    }

    @Test
    void theOrderDecides() {
        // "house" is foreign; with foreign-dict before the dataset it would hide a word the language also has
        var native_ = LanguageClassifier.create(cfg());
        assertEquals(Via.FOREIGN_DICT, native_.classify("house", MatcherKind.HAMMING).via());
        var noForeign = LanguageClassifier.create(cfg().set("stages", "whitelist,category-dataset,router,typo"));
        assertTrue(noForeign.classify("house", MatcherKind.HAMMING).via() != Via.FOREIGN_DICT);
    }

    @Test
    void wrongStagesAreConfigurationErrors() {
        assertThrows(IllegalArgumentException.class, () -> LanguageClassifier.create(cfg().set("stages", "whitelist,nope")));
        assertThrows(IllegalArgumentException.class, () -> LanguageClassifier.create(cfg().set("stages", "typo,typo")));
        assertThrows(IllegalArgumentException.class, () -> cfg().set("affix.min-stem", "0"));
        WordStageProvider bad = new WordStageProvider() {
            public String name() {
                return "Bad Name";
            }

            public WordStage create(LanguageData data) {
                return w -> null;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> LanguageClassifier.create(cfg(), List.of(bad)));
    }
}
