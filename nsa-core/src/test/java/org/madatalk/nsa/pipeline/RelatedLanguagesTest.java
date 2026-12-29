package org.madatalk.nsa.pipeline;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RelatedLanguagesTest {

    @Test
    void groupIncludesTheLanguageItself() {
        assertEquals(Set.of("bs", "hr", "sr", "sl", "mk"), RelatedLanguages.of("bs"));
        assertEquals(Set.of("cs", "sk"), RelatedLanguages.of("sk"));
    }

    @Test
    void macedonianBelongsToBothSlavicGroups() {
        assertEquals(Set.of("mk", "bs", "hr", "sr", "sl", "ru", "uk", "be", "bg"), RelatedLanguages.of("mk"));
    }

    @Test
    void unrelatedLanguageIsAloneAndNullIsEmpty() {
        assertEquals(Set.of("zu"), RelatedLanguages.of("zu"));
        assertEquals(Set.of(), RelatedLanguages.of(null));
    }
}
