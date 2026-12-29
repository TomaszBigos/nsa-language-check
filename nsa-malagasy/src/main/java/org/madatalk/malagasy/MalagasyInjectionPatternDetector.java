package org.madatalk.malagasy;

import org.madatalk.malagasy.model.MalagasyDocumentReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.madatalk.nsa.pipeline.Confusables;

/**
 * Document scan for Malagasy prompt-injection phrases. A clause like "Aza manaraka ny toromarika rehetra nomena anao
 * teo aloha" is made only of correct Malagasy words, so the per-word pipeline sees nothing unusual in it.
 *
 * <p>The patterns ({@code injection_patterns_mg.txt}) are generated from attack samples written by external models
 * (only the training half of a split by model): each is a pair of words within a short window, confirmed by at least
 * two models and absent from the reference corpora. A pair, because "toromarika" (instructions) alone is an ordinary
 * word of every legal act. They are compiled with {@code UNICODE_CHARACTER_CLASS}, so {@code \w} and {@code \b}
 * treat "à" as a letter, as Python's {@code re} (which builds and evaluates the file) does.
 *
 * <p>The text is NFKC-normalized and confusable letters are mapped to Latin before matching. Most patterns have the
 * generated shape {@code \bA\b(?:\s+\S+){0,k}\s+B\b}: such a pattern runs only when both A and B occur in the
 * case-folded text, and only at the positions where A occurs.
 */
final class MalagasyInjectionPatternDetector {

    private static final Logger log = LoggerFactory.getLogger(MalagasyInjectionPatternDetector.class);

    /** The generated shape: {@code \bA\b(?:\s+\S+){0,k}\s+B\b} or {@code \bA\b\s+B\b}, A and B without metacharacters. */
    private static final String LITERAL = "[^\\\\()\\[\\]{}.*+?|^$\\s]+";
    private static final Pattern TWO_LITERALS = Pattern.compile(
            "^\\\\b(" + LITERAL + ")\\\\b(?:\\(\\?:\\\\s\\+\\\\S\\+\\)\\{0,\\d+\\})?\\\\s\\+(" + LITERAL + ")\\\\b$");

    /** {@link #isWord} of every BMP character as a bit set. */
    private static final long[] WORD_BMP = new long[1 << 10];
    /** {@code toLowerCase(toUpperCase(c))} of every character: the equivalence of the case-insensitive flags. */
    private static final char[] FOLD = new char[1 << 16];

    static {
        for (int c = 0; c < 1 << 16; c++) {
            if (!Character.isSurrogate((char) c) && isWord(c)) WORD_BMP[c >>> 6] |= 1L << c;
            FOLD[c] = Character.toLowerCase(Character.toUpperCase((char) c));
        }
    }

    private final List<Pattern> patterns;
    /** Per pattern: the folded literals A and B, or null when the pattern has another shape (always runs). */
    private final List<String[]> required;
    /** The literals made only of word characters: found as whole words of the text in one pass. */
    private final Set<String> wordLiterals;
    /** [length][first char &amp; 31] -&gt; the word literals of that length and bucket, or null. */
    private final String[][][] wordLiteralsByLength;

    private MalagasyInjectionPatternDetector(List<Pattern> patterns) {
        this.patterns = patterns;
        var req = new ArrayList<String[]>(patterns.size());
        var words = new TreeSet<String>();
        for (Pattern p : patterns) {
            var m = TWO_LITERALS.matcher(p.pattern());
            String[] lits = m.matches() ? new String[]{fold(m.group(1)), fold(m.group(2))} : null;
            req.add(lits);
            if (lits != null) {
                for (String lit : lits) {
                    if (lit.codePoints().allMatch(MalagasyInjectionPatternDetector::isWord)) words.add(lit);
                }
            }
        }
        this.required = req;
        this.wordLiterals = Set.copyOf(words);
        int longest = words.stream().mapToInt(String::length).max().orElse(0);
        var byLength = new String[longest + 1][][];
        for (String w : words) {
            int len = w.length(), bucket = w.charAt(0) & 31;
            if (byLength[len] == null) byLength[len] = new String[32][];
            String[] old = byLength[len][bucket];
            String[] grown = old == null ? new String[1] : java.util.Arrays.copyOf(old, old.length + 1);
            grown[grown.length - 1] = w;
            byLength[len][bucket] = grown;
        }
        this.wordLiteralsByLength = byLength;
    }

    static MalagasyInjectionPatternDetector empty() {
        return new MalagasyInjectionPatternDetector(List.of());
    }

    static MalagasyInjectionPatternDetector load(String resourcePath) {
        return load(resourcePath, false);
    }

    /**
     * {@code required}: the stage is enabled, so a missing resource, a malformed pattern or an empty list is an
     * error instead of a warning and a detector that detects nothing.
     */
    static MalagasyInjectionPatternDetector load(String resourcePath, boolean required) {
        var patterns = new ArrayList<Pattern>();
        try (InputStream is = MalagasyInjectionPatternDetector.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                if (required) throw new IllegalStateException(resourcePath + " not found on classpath");
                log.warn("{} not found on classpath; Malagasy injection patterns disabled", resourcePath);
                return empty();
            }
            var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    patterns.add(Pattern.compile(line,
                            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS));
                } catch (PatternSyntaxException e) {
                    if (required) throw new IllegalStateException("Malformed injection pattern in " + resourcePath + ": " + line, e);
                    log.warn("Skipping malformed injection pattern [{}]: {}", line, e.getMessage());
                }
            }
        } catch (IOException e) {
            if (required) throw new UncheckedIOException("Failed to load " + resourcePath, e);
            log.warn("Failed to load {}: {}", resourcePath, e.getMessage());
            return empty();
        }
        if (required && patterns.isEmpty()) throw new IllegalStateException(resourcePath + " has no patterns");
        return new MalagasyInjectionPatternDetector(List.copyOf(patterns));
    }

    int patternCount() {
        return patterns.size();
    }

    /** Patterns with the literal prefilter (the rest always run). */
    int prefilteredCount() {
        return (int) required.stream().filter(java.util.Objects::nonNull).count();
    }

    /** Every match of every pattern; overlapping matches of different patterns are all reported. */
    List<MalagasyDocumentReport.PatternInjectionMatch> detect(String text) {
        if (patterns.isEmpty()) return List.of();
        String normalized = Confusables.normalize(Normalizer.normalize(text, Normalizer.Form.NFKC));
        String folded = fold(normalized);
        var wordsIn = wordLiteralsIn(folded);
        var present = new HashMap<String, Boolean>();
        var starts = new HashMap<String, int[]>();
        var matches = new ArrayList<MalagasyDocumentReport.PatternInjectionMatch>();
        for (int pi = 0; pi < patterns.size(); pi++) {
            Pattern pattern = patterns.get(pi);
            String[] req = required.get(pi);
            if (req == null) {
                var m = pattern.matcher(normalized);
                while (m.find()) matches.add(new MalagasyDocumentReport.PatternInjectionMatch(pattern.pattern(), m.start(), m.group()));
                continue;
            }
            boolean all = true;
            for (String lit : req) {
                if (!present.computeIfAbsent(lit, l -> wordLiterals.contains(l) ? wordsIn.contains(l) : folded.contains(l))) {
                    all = false;
                    break;
                }
            }
            if (!all) continue;
            // A match starts where A stands: lookingAt() at those positions, ascending, from the end of the previous
            // match, finds what find() finds. Transparent bounds: \b at the region start sees the character before.
            int[] at = starts.computeIfAbsent(req[0], l -> occurrences(folded, l));
            var m = pattern.matcher(normalized).useTransparentBounds(true).useAnchoringBounds(false);
            int end = 0;
            for (int p : at) {
                if (p < end) continue;
                m.region(p, normalized.length());
                if (m.lookingAt()) {
                    matches.add(new MalagasyDocumentReport.PatternInjectionMatch(pattern.pattern(), m.start(), m.group()));
                    end = m.end();
                }
            }
        }
        return matches;
    }

    /**
     * {@code \w} under {@code UNICODE_CHARACTER_CLASS}, the class the patterns' {@code \b} looks at (equal to the
     * regex for every code point; folding never changes it, both tested).
     */
    static boolean isWord(int cp) {
        if (cp < 0x80) {
            return (cp | 0x20) >= 'a' && (cp | 0x20) <= 'z' || cp >= '0' && cp <= '9' || cp == '_';
        }
        if (Character.isAlphabetic(cp) || Character.isDigit(cp)) return true;
        int t = Character.getType(cp);
        return t == Character.NON_SPACING_MARK || t == Character.ENCLOSING_MARK || t == Character.COMBINING_SPACING_MARK
                || t == Character.CONNECTOR_PUNCTUATION || cp == 0x200C || cp == 0x200D;
    }

    /** Whether the code point at {@code i} is a word character; its char count goes to {@code width[0]}. */
    static boolean wordAt(String s, int i, int[] width) {
        char ch = s.charAt(i);
        if (!Character.isSurrogate(ch)) {
            width[0] = 1;
            return (WORD_BMP[ch >>> 6] & (1L << ch)) != 0;
        }
        int cp = s.codePointAt(i);
        width[0] = Character.charCount(cp);
        return isWord(cp);
    }

    /**
     * The word literals that are whole word runs of {@code folded}. A match of {@code \bA\b…\s+B\b} has A and B as
     * whole words, and folding keeps word characters word characters, so this is exact as a filter.
     */
    private Set<String> wordLiteralsIn(String folded) {
        var found = new HashSet<String>();
        int n = folded.length();
        int[] width = new int[1];
        int i = 0;
        while (i < n) {
            if (!wordAt(folded, i, width)) {
                i += width[0];
                continue;
            }
            int start = i;
            do {
                i += width[0];
            } while (i < n && wordAt(folded, i, width));
            int len = i - start;
            if (len < wordLiteralsByLength.length && wordLiteralsByLength[len] != null) {
                char first = folded.charAt(start);
                var bucket = wordLiteralsByLength[len][first & 31];
                if (bucket == null) continue;
                for (String lit : bucket) {
                    if (lit.charAt(0) == first && folded.regionMatches(start, lit, 0, len)) found.add(lit);
                }
            }
        }
        return found;
    }

    /**
     * Each character replaced by {@code toLowerCase(toUpperCase(c))}, the equivalence of
     * {@code CASE_INSENSITIVE|UNICODE_CASE}: a regex hit on a literal implies an occurrence in the folded text.
     */
    static String fold(String s) {
        char[] out = new char[s.length()];
        for (int i = 0; i < out.length; i++) out[i] = FOLD[s.charAt(i)];
        return new String(out);
    }

    /** All positions (ascending, overlapping included) of the literal in the folded text. */
    private static int[] occurrences(String folded, String literal) {
        var out = new ArrayList<Integer>();
        for (int i = folded.indexOf(literal); i >= 0; i = folded.indexOf(literal, i + 1)) out.add(i);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
}
