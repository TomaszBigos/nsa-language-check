package org.madatalk.nsa.pipeline;

import org.madatalk.nsa.LowerCase;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Splits a document into word tokens (both pipelines) with the context the proper-noun rule needs: is the word capitalized, and does
 * it start a sentence. A token is a maximal run of letters and digits with at least one letter (so "allegr0" stays
 * one token and "2026" is none); see {@link LetterRuns}.
 */
public final class Tokenizer {

    /** The token as a regular expression: the specification {@link LetterRuns} implements. */
    public static final String TOKEN_REGEX = "[\\p{L}\\d]*\\p{L}[\\p{L}\\d]*";

    /**
     * A token is sentence-initial when the first non-blank character before it is one of these. Line starts count
     * too: verse capitalizes every line, so a capital there says nothing about names.
     */
    private static final String SENTENCE_BOUNDARY = ".!?…:;\"«»()—-\n\r";

    /** A word token, lowercase, with its casing and position. */
    public record Token(String lower, boolean capitalized, boolean sentenceInitial) {}

    private Tokenizer() {
    }

    public static List<Token> tokenize(String text) {
        return tokenize(text, null);
    }

    /**
     * @param abbreviation nullable; gets the word right before a period that would make the next token
     *                     sentence-initial, true = an abbreviation ("np."), so the period is not a boundary
     */
    public static List<Token> tokenize(String text, Predicate<String> abbreviation) {
        var runs = new LetterRuns(text);
        var tokens = new ArrayList<Token>();
        while (runs.find()) {
            String original = runs.group();
            boolean capitalized = Character.isUpperCase(original.codePointAt(0));
            int i = runs.start() - 1;
            while (i >= 0 && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) i--;
            boolean initial = i < 0 || SENTENCE_BOUNDARY.indexOf(text.charAt(i)) >= 0;
            if (initial && abbreviation != null && i >= 0 && text.charAt(i) == '.') {
                int j = i;
                while (j > 0 && !Character.isWhitespace(text.charAt(j - 1))
                        && SENTENCE_BOUNDARY.indexOf(text.charAt(j - 1)) < 0) j--;
                String prev = text.substring(j, i);
                if (!prev.isEmpty() && abbreviation.test(prev)) initial = false;
            }
            tokens.add(new Token(LowerCase.root(original), capitalized, initial));
        }
        return tokens;
    }
}
