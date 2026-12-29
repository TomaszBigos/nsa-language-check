package org.madatalk.language;

import org.madatalk.language.model.Verdict;
import org.madatalk.language.model.Via;
import org.madatalk.language.model.WordResult;
import org.madatalk.nsa.pipeline.MatcherKind;

import java.util.List;

/**
 * One step of the word pipeline: it decides the word or passes it on (returns null). The steps run in the order of
 * the {@code stages} key; NSA (the detectors) always closes the chain. The built-in steps are listed in
 * {@link LanguageClassifier}; a language adds its own through a {@link WordStageProvider}.
 */
@FunctionalInterface
public interface WordStage {

    /** The answer for {@code word}, or null when this step has nothing to say about it. */
    WordResult decide(Word word);

    /**
     * A word on its way through the steps.
     *
     * @param text               lowercase ({@code Locale.ROOT}), invisible characters removed, trimmed
     * @param matcher            the matcher the caller asked for
     * @param shortWord          at most {@code router.short-max-len} characters
     * @param homoglyphCandidate it mixes Latin with look-alike letters of another script
     */
    record Word(String text, MatcherKind matcher, boolean shortWord, boolean homoglyphCandidate) {

        /** An answer for this word. */
        public WordResult answer(Verdict verdict, Via via, String related) {
            return new WordResult(text, verdict, via, 0, List.of(), related, matcher);
        }

        /** A step of a {@link WordStageProvider}: {@code via} = PLUGIN, {@code related} = "stage:detail". */
        public WordResult plugin(Verdict verdict, String stage, String detail) {
            return answer(verdict, Via.PLUGIN, detail == null ? stage : stage + ":" + detail);
        }

        public boolean hasDigit() {
            return text.chars().anyMatch(Character::isDigit);
        }
    }
}
