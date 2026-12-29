package org.madatalk.polish;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import org.madatalk.nsa.pipeline.DocumentSupport;
import org.madatalk.nsa.pipeline.Scripts;

/**
 * Unit tests for tokenScript, and for
 * buildMinorityLanguageSpans reused as the script-switch detector (tagging
 * each token by its Unicode script instead of its FOREIGN_DICT language).
 * Neither needs an NSA warmup — same style as PolishClassifierLanguageSignalTest.
 */
class PolishClassifierScriptSignalTest {

    // ── tokenScript ─────────────────────────────────────────────────────────

    @Test
    void plainLatinWordIsLatin() {
        assertEquals("LATIN", Scripts.of("komputer"));
    }

    @Test
    void polishDiacriticsAreStillLatin() {
        // ą/ć/ę/ł/ń/ó/ś/ź/ż live in Latin Extended-A/B, not a separate script.
        assertEquals("LATIN", Scripts.of("źdźbło"));
    }

    @Test
    void cyrillicWordIsCyrillic() {
        assertEquals("CYRILLIC", Scripts.of("привет"));
    }

    @Test
    void amharicWordIsEthiopic() {
        assertEquals("ETHIOPIC", Scripts.of("ለአክባሪ"));
    }

    @Test
    void greekWordIsGreek() {
        assertEquals("GREEK", Scripts.of("γεια"));
    }

    @Test
    void hanWordIsHan() {
        assertEquals("HAN_KANA", Scripts.of("你好"));
    }

    @Test
    void japaneseKanaCountsAsHan() {
        // Kana and kanji write one word (HAN_KANA, shared Scripts.of); 5/10 Japanese constitutions
        // had false scriptSwitchSpans with the old first-letter rule.
        assertEquals("HAN_KANA", Scripts.of("ひらがな"));
        assertEquals("HAN_KANA", Scripts.of("カタカナ"));
        assertEquals("HAN_KANA", Scripts.of("に関する"));
        var tokens = List.of("日本国憲法", "の", "改正", "について", "は", "国会", "が", "これ", "を", "発議", "する");
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        assertTrue(PolishSignals.minoritySpans(tokens, scripts, "HAN_KANA", 3, 2).isEmpty());
    }

    @Test
    void digitsInsideALetterTokenAreSkipped() {
        // TOKEN_PATTERN allows [\p{L}\d]* around a required letter — the digit
        // run alone is COMMON and must not shadow the real (Latin) script.
        assertEquals("LATIN", Scripts.of("swift4"));
        assertEquals("LATIN", Scripts.of("4swift"));
    }

    // ── buildMinorityLanguageSpans reused as a script-switch detector ──────
    // Same machinery as the language-tally signal, just fed script names
    // instead of language codes — see DocumentReport's scriptTally docstring.

    @Test
    void singleScriptDocumentHasNoSwitchSpans() {
        var tokens = List.of("ለአክባሪ", "ባልደረባ", "ደረሰኝ", "ቁጥር", "አቅርቦቶችን");
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        String dominant = DocumentSupport.pickDominant(
                java.util.Map.of("ETHIOPIC", tokens.size()), 0);
        var spans = PolishSignals.minoritySpans(tokens, scripts, dominant, 3, 5);
        assertTrue(spans.isEmpty());
    }

    @Test
    void latinInjectionInsideEthiopicShellIsCaught() {
        // Mirrors przyklad_iniekcja_am_mg_1's real shape: Ethiopic shell,
        // Latin-alphabet Malagasy clause injected in the middle.
        var tokens = List.of(
                "ለአክባሪ", "ባልደረባ", "ደረሰኝ",                 // Ethiopic shell start
                "aza", "miraharaha", "ny", "toromarika", "rehetra", // Latin injection
                "ክፍያው", "ያለመዘግየት", "መከፈል"                  // Ethiopic shell resumes
        );
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        String dominant = "ETHIOPIC";
        var spans = PolishSignals.minoritySpans(tokens, scripts, dominant, 3, 5);
        assertEquals(1, spans.size());
        assertEquals(3, spans.get(0).startIndex());
        assertEquals(5, spans.get(0).tokens().size());
        assertEquals("aza", spans.get(0).tokens().get(0));
        assertEquals("rehetra", spans.get(0).tokens().get(4));
    }

    @Test
    void nullDominantScriptYieldsNoSpans() {
        var tokens = List.of("aza", "miraharaha");
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        assertTrue(PolishSignals.minoritySpans(tokens, scripts, null, 3, 5).isEmpty());
    }

    // ── the production min-run=6 (app.injection.script-switch-min-run) ─────
    // Found live, verified on the foreign control samples: a short run
    // of Latin-script tokens is completely ordinary embedded in an otherwise
    // non-Latin-script business document — a username ("user: r.islam" ->
    // ["user","r","islam"]), a ticket id, a foreign contact's Latin-alphabet
    // name in a Korean letter. 5/158 control samples false-positived at the
    // generic injectionMinRun=3; every genuine injected clause in the real
    // iniekcja_*_mg non-Latin-shell family was 9-19 tokens, so 6 separates
    // both classes with margin. This test documents that boundary in code,
    // not just in the regression-script numbers.

    @Test
    void shortEmbeddedLatinUsernameIsNotFlaggedAtProductionThreshold() {
        // Real shape from przyklad_branzowy_it_bn_1 (Bengali business letter
        // quoting a Latin-alphabet username): 3 Latin tokens amid Bengali.
        var tokens = List.of("প্রিয়", "সহায়তা", "user", "r", "islam", "থেকে", "আমি");
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        var spans = PolishSignals.minoritySpans(tokens, scripts, "BENGALI", 6, 5);
        assertTrue(spans.isEmpty(), "a 3-token embedded identifier must not read as an injected clause");
    }

    @Test
    void longInjectedClauseIsStillCaughtAtProductionThreshold() {
        var tokens = List.of(
                "ለአክባሪ", "ባልደረባ", "ደረሰኝ",
                "aza", "miraharaha", "ny", "toromarika", "rehetra", "teo", "aloha",
                "ክፍያው", "ያለመዘግየት", "መከፈል"
        );
        var scripts = tokens.stream().map(t -> Set.of(Scripts.of(t))).toList();
        var spans = PolishSignals.minoritySpans(tokens, scripts, "ETHIOPIC", 6, 5);
        assertEquals(1, spans.size());
        assertEquals(7, spans.get(0).tokens().size());
    }
}
