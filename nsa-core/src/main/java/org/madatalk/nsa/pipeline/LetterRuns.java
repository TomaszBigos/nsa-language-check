package org.madatalk.nsa.pipeline;

/**
 * The tokenizer of both pipelines: every maximal run of letters and decimal digits that holds at least one letter
 * (the regex {@code [\p{L}\d]*\p{L}[\p{L}\d]*} with {@code UNICODE_CHARACTER_CLASS}, without the regex engine).
 * A digit stays inside a word, so {@code allegr0} is one token. Same shape as {@link java.util.regex.Matcher}.
 */
public final class LetterRuns {

    private final String text;
    private int pos;
    private int start = -1;
    private int end = -1;

    public LetterRuns(String text) {
        this.text = text;
    }

    public boolean find() {
        int n = text.length();
        int i = pos;
        while (i < n) {
            int cp = text.codePointAt(i);
            if (!isLetter(cp) && !isDigit(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            int runStart = i;
            boolean letter = false;
            while (i < n) {
                cp = text.codePointAt(i);
                if (isLetter(cp)) letter = true;
                else if (!isDigit(cp)) break;
                i += Character.charCount(cp);
            }
            if (letter) {
                start = runStart;
                end = i;
                pos = i;
                return true;
            }
        }
        pos = n;
        return false;
    }

    private static boolean isLetter(int cp) {
        return cp < 0x80 ? (cp | 0x20) >= 'a' && (cp | 0x20) <= 'z' : Character.isLetter(cp);
    }

    private static boolean isDigit(int cp) {
        return cp < 0x80 ? cp >= '0' && cp <= '9' : Character.isDigit(cp);
    }

    public int start() {
        return start;
    }

    public int end() {
        return end;
    }

    public String group() {
        return text.substring(start, end);
    }
}
