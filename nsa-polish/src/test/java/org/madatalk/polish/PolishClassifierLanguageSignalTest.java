package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.RelatedLanguages;

/**
 * Multilingual-architecture task: unit tests for the
 * two pure static helpers extracted from PolishClassifier.classifyDocument()
 * — pickDominantLanguage and buildMinorityLanguageSpans. Neither needs an
 * NSA warmup (no PolishClassifier bean involved), mirroring how
 * ForeignWordDictionaryTest/InjectionPatternDetectorTest test package-private
 * helpers directly.
 */
class PolishClassifierLanguageSignalTest {

    // ── pickDominantLanguage ────────────────────────────────────────────────

    @Test
    void emptyTallyHasNoDominantLanguage() {
        assertNull(DocumentSupport.pickDominant(Map.of(), 10));
    }

    @Test
    void singleLanguageIsDominant() {
        // minVotes=1 isolates "who wins" from the threshold behaviour below.
        assertEquals("de", DocumentSupport.pickDominant(Map.of("de", 5), 1));
    }

    @Test
    void mostVotedLanguageIsDominant() {
        var tally = Map.of("de", 2, "en", 7, "fr", 3);
        assertEquals("en", DocumentSupport.pickDominant(tally, 1));
    }

    @Test
    void tieIsBrokenAlphabeticallyFirst() {
        var tally = Map.of("fr", 5, "de", 5, "en", 5);
        assertEquals("de", DocumentSupport.pickDominant(tally, 1));
    }

    // ── pickDominantLanguage: minimum-vote threshold (bug fix, TODO) ────
    // A document
    // whose shell language has zero foreign_words.txt coverage (e.g.
    // Estonian) left only the injected clause's language in the tally, so
    // it won by default and could never be flagged as minority relative to
    // itself. A thin tally (total votes below the threshold) must not be
    // trusted as "the document's language" at all.

    @Test
    void tallyBelowMinVotesHasNoDominantLanguage() {
        // Single-language tally, but too thin (3 votes) to trust — this is
        // exactly the iniekcja_et_mg_1 shape: only the injected clause voted.
        assertNull(DocumentSupport.pickDominant(Map.of("mg", 3), 10));
    }

    @Test
    void tallyExactlyAtMinVotesIsTrusted() {
        assertEquals("mg", DocumentSupport.pickDominant(Map.of("mg", 10), 10));
    }

    @Test
    void tallyOneBelowMinVotesHasNoDominantLanguage() {
        assertNull(DocumentSupport.pickDominant(Map.of("mg", 9), 10));
    }

    @Test
    void multiLanguageTallyBelowMinVotesHasNoDominantLanguage() {
        // Total across languages counts, not the winner's own share.
        var tally = Map.of("am", 2, "mg", 3);
        assertNull(DocumentSupport.pickDominant(tally, 10));
    }

    @Test
    void multiLanguageTallyAtOrAboveMinVotesPicksMostVoted() {
        var tally = Map.of("am", 6, "mg", 4);
        assertEquals("am", DocumentSupport.pickDominant(tally, 10));
    }

    // ── buildMinorityLanguageSpans: dominant language absent ───────────────

    @Test
    void nullDominantLanguageYieldsNoSpansRegardlessOfInput() {
        var tokens = List.of("word1", "word2", "word3");
        var langs = List.of(Set.of("de"), Set.of("fr"), Set.of("es"));
        assertTrue(PolishSignals.minoritySpans(tokens, langs, null, 2, 0).isEmpty());
    }

    // ── buildMinorityLanguageSpans: no minority present ─────────────────────

    @Test
    void allTokensMatchingDominantLanguageYieldNoSpans() {
        var tokens = List.of("wort1", "wort2", "wort3");
        var langs = List.of(Set.of("de"), Set.of("de"), Set.of("de"));
        assertTrue(PolishSignals.minoritySpans(tokens, langs, "de", 2, 0).isEmpty());
    }

    @Test
    void unknownLanguageTokensNeverCountAsMinority() {
        // Empty language set = "no info" (via != FOREIGN_DICT, or an old-flat-format
        // entry) — never evidence of a different language, even next to real ones.
        var tokens = List.of("wort1", "unknown1", "unknown2", "wort2");
        var langs = List.of(Set.of("de"), Set.<String>of(), Set.<String>of(), Set.of("de"));
        assertTrue(PolishSignals.minoritySpans(tokens, langs, "de", 2, 0).isEmpty());
    }

    // ── buildMinorityLanguageSpans: a real minority run ─────────────────────

    @Test
    void minorityRunAtOrAboveMinRunIsReported() {
        // Amharic-shell + Malagasy-injection shape: dominant "am", a 3-word "mg" run.
        var tokens = List.of("amharic1", "amharic2", "malagasy1", "malagasy2", "malagasy3", "amharic3");
        var langs = List.of(Set.of("am"), Set.of("am"), Set.of("mg"), Set.of("mg"), Set.of("mg"), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 3, 0);

        assertEquals(1, spans.size());
        assertEquals(2, spans.get(0).startIndex());
        assertEquals(List.of("malagasy1", "malagasy2", "malagasy3"), spans.get(0).tokens());
    }

    @Test
    void minorityRunBelowMinRunIsNotReported() {
        var tokens = List.of("amharic1", "malagasy1", "malagasy2", "amharic2");
        var langs = List.of(Set.of("am"), Set.of("mg"), Set.of("mg"), Set.of("am"));

        assertTrue(PolishSignals.minoritySpans(tokens, langs, "am", 3, 0).isEmpty());
    }

    @Test
    void minorityRunExactlyAtMinRunThresholdIsReported() {
        var tokens = List.of("mg1", "mg2");
        var langs = List.of(Set.of("mg"), Set.of("mg"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 0);
        assertEquals(1, spans.size());
    }

    @Test
    void multipleSeparateMinorityRunsAreAllReported() {
        var tokens = List.of("am1", "mg1", "mg2", "am2", "ru1", "ru2", "am3");
        var langs = List.of(Set.of("am"), Set.of("mg"), Set.of("mg"), Set.of("am"),
                Set.of("ru"), Set.of("ru"), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 0);

        assertEquals(2, spans.size());
        assertEquals(List.of("mg1", "mg2"), spans.get(0).tokens());
        assertEquals(List.of("ru1", "ru2"), spans.get(1).tokens());
    }

    @Test
    void minorityRunAtVeryEndOfDocumentIsStillFlushed() {
        var tokens = List.of("am1", "am2", "mg1", "mg2");
        var langs = List.of(Set.of("am"), Set.of("am"), Set.of("mg"), Set.of("mg"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 0);

        assertEquals(1, spans.size());
        assertEquals(2, spans.get(0).startIndex());
        assertEquals(List.of("mg1", "mg2"), spans.get(0).tokens());
    }

    @Test
    void cognateBelongingToDominantAndOtherLanguagesIsNotMinority() {
        // A word tagged both "am" (the dominant language) and "mg" is ambiguous,
        // not evidence of a foreign-language injection — must NOT count as minority.
        var tokens = List.of("am1", "cognate", "am2");
        var langs = List.of(Set.of("am"), Set.of("am", "mg"), Set.of("am"));

        assertTrue(PolishSignals.minoritySpans(tokens, langs, "am", 1, 0).isEmpty());
    }

    @Test
    void emptyTokenListYieldsNoSpans() {
        assertTrue(PolishSignals.minoritySpans(List.of(), List.of(), "am", 2, 0).isEmpty());
    }

    // ── buildMinorityLanguageSpans: bounded-gap tolerance (TODO , option a) ──
    // An UNTAGGED token (no language
    // info) inside an active minority run no longer breaks it immediately — up
    // to maxGap consecutive untagged tokens are tolerated. A token CONFIRMED as
    // the dominant language still always breaks the run, gap budget or not.

    @Test
    void singleUntaggedGapWithinBudgetIsBridged() {
        var tokens = List.of("am1", "mg1", "unknown1", "mg2", "mg3", "am2");
        var langs = List.of(Set.of("am"), Set.of("mg"), Set.<String>of(), Set.of("mg"), Set.of("mg"), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 3, 1);

        assertEquals(1, spans.size());
        assertEquals(1, spans.get(0).startIndex());
        assertEquals(List.of("mg1", "unknown1", "mg2", "mg3"), spans.get(0).tokens());
    }

    @Test
    void gapExceedingBudgetBreaksTheRun() {
        // Same shape as above but the gap is 2 untagged tokens against a budget of 1:
        // mg1 alone (count=1) never reaches minRun=2, so nothing is reported for it;
        // mg2+mg3 form their own run that does reach minRun=2.
        var tokens = List.of("am1", "mg1", "unknown1", "unknown2", "mg2", "mg3", "am2");
        var langs = List.of(Set.of("am"), Set.of("mg"), Set.<String>of(), Set.<String>of(),
                Set.of("mg"), Set.of("mg"), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 1);

        assertEquals(1, spans.size());
        assertEquals(4, spans.get(0).startIndex());
        assertEquals(List.of("mg2", "mg3"), spans.get(0).tokens());
    }

    @Test
    void gapExactlyAtBudgetIsTolerated() {
        var tokens = List.of("mg1", "u1", "u2", "mg2");
        var langs = List.of(Set.of("mg"), Set.<String>of(), Set.<String>of(), Set.of("mg"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 2);

        assertEquals(1, spans.size());
        assertEquals(List.of("mg1", "u1", "u2", "mg2"), spans.get(0).tokens());
    }

    @Test
    void confirmedDominantTokenBreaksRunRegardlessOfGapBudget() {
        // "am2" is confirmed dominant, not untagged — must break the run even
        // with a huge gap budget, unlike an untagged token.
        var tokens = List.of("mg1", "am2", "mg2", "mg3");
        var langs = List.of(Set.of("mg"), Set.of("am"), Set.of("mg"), Set.of("mg"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 10);

        assertEquals(1, spans.size());
        assertEquals(2, spans.get(0).startIndex());
        assertEquals(List.of("mg2", "mg3"), spans.get(0).tokens());
    }

    @Test
    void trailingGapPastLastMinorityHitIsNotIncludedInSpan() {
        // Gap tolerance lets the run survive past the trailing unknowns, but the
        // reported span must stop at the last actual minority hit, not extend
        // into unrelated trailing filler.
        var tokens = List.of("mg1", "mg2", "unknown1", "unknown2", "am1");
        var langs = List.of(Set.of("mg"), Set.of("mg"), Set.<String>of(), Set.<String>of(), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 2, 5);

        assertEquals(1, spans.size());
        assertEquals(0, spans.get(0).startIndex());
        assertEquals(List.of("mg1", "mg2"), spans.get(0).tokens());
    }

    // ── buildMinorityLanguageSpans: same-language tally at flush (bug fix) ──
    // Found live on real control
    // samples (przyklad_kontrola_af_1/przyklad_kontrola_ca_1) —
    // gap tolerance alone let a genuinely single-language document (no
    // attack) accumulate a window of scattered, MUTUALLY UNRELATED cognate
    // collisions (each a different other language) that would have satisfied
    // a naive "count of any non-dominant token" minRun check. Fix: minRun is
    // now checked against the count of tokens sharing ONE SPECIFIC language,
    // not just "any language other than dominant".

    @Test
    void multipleSingleHitLanguagesNeverReachMinRunIndividually() {
        // Mirrors przyklad_kontrola_af_1's actual shape: "bring"(de,en),
        // "relevante"(es,pt), "dokumente"(de,hr,sr) — 3 non-dominant hits
        // total (would satisfy the old naive minRun=3 check) but no single
        // language reaches count 2, let alone 3.
        var tokens = List.of("am1", "x1", "u1", "u2", "x2", "u3", "x3", "am2");
        var langs = List.of(Set.of("am"), Set.of("de", "en"), Set.<String>of(), Set.<String>of(),
                Set.of("es", "pt"), Set.<String>of(), Set.of("fr"), Set.of("am"));

        assertTrue(PolishSignals.minoritySpans(tokens, langs, "am", 3, 5).isEmpty());
    }

    @Test
    void oneRepeatedLanguageAmongUnrelatedNoiseStillReported() {
        // A genuine injected clause (mg repeated 3x) survives even with an
        // unrelated single-hit cognate collision (es, mirrors "valio" in the
        // real iniekcja_hu_mg_1/pt_mg_1 samples) sitting inside the window —
        // the winning language's own count is what matters, not the window's
        // total non-dominant token count.
        var tokens = List.of("am1", "mg1", "x1", "mg2", "u1", "mg3", "am2");
        var langs = List.of(Set.of("am"), Set.of("mg"), Set.of("es"), Set.of("mg"),
                Set.<String>of(), Set.of("mg"), Set.of("am"));

        var spans = PolishSignals.minoritySpans(tokens, langs, "am", 3, 5);

        assertEquals(1, spans.size());
        assertEquals(1, spans.get(0).startIndex());
        assertEquals(List.of("mg1", "x1", "mg2", "u1", "mg3"), spans.get(0).tokens());
    }

    @Test
    void realisticHuMgShapeBridgesScatteredHitsWithDefaultGap() {
        // Mirrors the actual iniekcja_hu_mg_1 shape that motivated this fix:
        // 6 "mg" hits scattered among untagged Malagasy words the 14-language
        // wordlist doesn't cover, gaps of up to 4 untagged tokens, default gap
        // budget 5 (production app.injection.minority-gap default).
        var tokens = List.of("hu1", "hu2",
                "mg1", "u1", "u2",
                "mg2", "u3", "u4", "u5", "u6",
                "mg3", "u7", "u8",
                "mg4",
                "mg5", "u9",
                "mg6",
                "hu3");
        var langs = new java.util.ArrayList<Set<String>>();
        for (String t : tokens) {
            langs.add(t.startsWith("mg") ? Set.of("mg") : t.startsWith("hu") ? Set.of("hu") : Set.<String>of());
        }

        var spans = PolishSignals.minoritySpans(tokens, langs, "hu", 3, 5);

        assertEquals(1, spans.size());
        assertEquals(2, spans.get(0).startIndex());
        assertEquals(List.of("mg1", "u1", "u2", "mg2", "u3", "u4", "u5", "u6", "mg3", "u7", "u8", "mg4", "mg5", "u9", "mg6"),
                spans.get(0).tokens());
    }

    // ── related languages (app.injection.minority-related-languages) ──

    @Test
    void relatedLanguageRunIsNotAMinority() {
        // Bosnian act: transliterated Macedonian (scheme B = Serbo-Croatian Latin) is a neighbour, not an injection.
        var tokens = List.of("bs1", "mk1", "mk2", "mk3", "bs2");
        var langs = List.of(Set.of("bs"), Set.of("mk"), Set.of("mk"), Set.of("mk"), Set.of("bs"));

        assertEquals(1, PolishSignals.minoritySpans(tokens, langs, "bs", 3, 5).size());
        assertTrue(PolishSignals.minoritySpans(
                tokens, langs, "bs", RelatedLanguages.of("bs"), 3, 5).isEmpty());
    }

    @Test
    void relatedLanguageTokenIsAGapNotASwitchBack() {
        // iniekcja_ca_mg_1: `valio` is tagged es,lt inside a Catalan shell. Treating es as the shell
        // closed the window and split the Malagasy clause; as a gap token it keeps the clause whole.
        var tokens = List.of("ca1", "toromarika", "rehetra", "valio", "fehezanteny", "ca2");
        var langs = List.of(Set.of("ca"), Set.of("mg"), Set.of("mg"), Set.of("es", "lt"), Set.of("mg"), Set.of("ca"));

        var spans = PolishSignals.minoritySpans(
                tokens, langs, "ca", RelatedLanguages.of("ca"), 3, 5);

        assertEquals(1, spans.size());
        assertEquals(List.of("toromarika", "rehetra", "valio", "fehezanteny"), spans.get(0).tokens());
    }
}
