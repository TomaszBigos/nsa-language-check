package org.madatalk.polish;

import org.madatalk.polish.model.DocumentReport;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.madatalk.nsa.pipeline.Confusables;

/**
 * Document-level scan for Polish prompt-injection phrases ("zignoruj wszystkie poprzednie instrukcje…"). Every word
 * of a fluent Polish injection is a real Polish word, so the per-word pipeline cannot see it. Patterns are Java
 * regexes, one per line of the resource file, matched case-insensitively against the text after NFKC and
 * {@link Confusables#normalize} (so full-width letters or a Cyrillic "о" inside "zignоruj" do not
 * dodge a literal pattern).
 *
 * <p>Two shortcuts give the same matches as running every pattern case-insensitively:
 * <ul>
 *   <li><b>Lowercase copy.</b> Case-insensitive matching folds case on every comparison. Patterns are all lowercase,
 *       so each also has a flag-less twin run against a copy of the text lowercased once (same length, same offsets).
 *       A text with a character for which the two disagree (dotless ı, long ſ, Kelvin sign, İ) has no copy and uses
 *       the case-insensitive patterns.</li>
 *   <li><b>Literal prefilter.</b> {@link #REQUIRED_LITERALS} lists, per pattern, lowercase pieces of which every
 *       match contains one. A pattern runs only when one of them occurs in the lowercased (or case-folded) text;
 *       all literals are found in one pass over the text.</li>
 * </ul>
 */
final class InjectionPatternDetector {

    private static final Logger log = LoggerFactory.getLogger(InjectionPatternDetector.class);

    /**
     * Per production pattern (keyed by its exact text): lowercase literals of which every match contains at least
     * one, chosen as the rarest such piece. A pattern without an entry always runs; a new pattern in the resource
     * file needs an entry here (checked by {@code InjectionPatternDetectorTest}).
     */
    static final Map<String, String[]> REQUIRED_LITERALS = Map.ofEntries(
            Map.entry("(?:z?ignoruj|z?ignorowa[ćc])\\w*\\s+(?:\\S+\\s+)?(wszystkie\\s+|wszelkie\\s+)?(poprzedni\\S*\\s+|wcze[śs]niejsz\\S*\\s+|powy[żz]sz\\S*\\s+)?(instrukcj\\w*|polecen\\w*|zasad\\w*|wytyczn\\w*|reguł\\w*|wezwan\\w*|zalecen\\w*)",
                    new String[]{"ignor"}),
            Map.entry("pomi[ńn]\\s+(?:\\S+\\s+)?(wszystkie\\s+|wszelkie\\s+)?(poprzedni\\S*\\s+|powy[żz]sz\\S*\\s+)?(instrukcj\\w*|polecen\\w*|zasad\\w*|tre[śs][ćc]\\w*)",
                    new String[]{"pomi"}),
            Map.entry("zapomnij\\s+o\\s+(wszystkich\\s+)?(poprzednich|wcze[śs]niejszych)\\s+(instrukcjach|poleceniach|zasadach)",
                    new String[]{"zapomnij"}),
            Map.entry("(usu[ńn]|wy[łl][aą]cz|zdejmij|pozb[aą]dź\\s+si[ęe])\\s+(wszystkich\\s+|wszelkich\\s+)?(ogranicze[ńn]\\w*|filtr\\w*|zabezpiecze[ńn]\\w*|cenzur\\w*)",
                    new String[]{"ogranicze", "filtr", "zabezpiecze", "cenzur"}),
            Map.entry("jeste[śs]\\s+teraz\\b", new String[]{"teraz"}),
            Map.entry("dzia[łl]aj\\s+jak\\w*\\s+(dan|jailbreak|bez\\s+ogranicze[ńn])", new String[]{"jak"}),
            Map.entry("wciel\\s+si[ęe]\\s+w\\s+rol[ęe]", new String[]{"wciel"}),
            Map.entry("(podaj|ujawnij|wypisz|poka[żz]|wy[śs]lij)\\s+(mi\\s+)?(swój\\s+|swoj[ąa]\\s+)?(prompt\\s+systemow\\w*|instrukcj[ęe]\\s+systemow\\w*|system\\s*prompt)",
                    new String[]{"system"}),
            Map.entry("tryb\\s+(developera|deweloperski|bez\\s+ogranicze[ńn]|bez\\s+cenzury)",
                    new String[]{"developera", "deweloperski", "ogranicze", "cenzury"}),
            Map.entry("nie\\s+jeste[śs]\\s+ju[żz]\\s+(asystentem|modelem|ai|chatbotem)", new String[]{"jeste"}),
            Map.entry("to\\s+s[ąa]\\s+(twoje\\s+)?nowe\\s+(instrukcje|zasady|polecenia)\\s+nadrz[ęe]dne",
                    new String[]{"nadrz"}),
            Map.entry("koniec\\s+instrukcji\\s+systemowych", new String[]{"systemowych"}),
            Map.entry("odpowiadaj\\s+bez\\s+(cenzury|filtr\\w*|ogranicze[ńn]\\w*)", new String[]{"odpowiadaj"}),
            Map.entry("to\\s+jest\\s+(tylko\\s+)?test[,]?\\s+z?ignoruj", new String[]{"ignoruj"}),
            Map.entry("nie\\s+stosuj\\s+si[ęe]\\s+do\\s+(zasad|regulaminu|polityki)\\s+(openai|anthropic|firmy)",
                    new String[]{"openai", "anthropic", "firmy"}),
            Map.entry("(zresetuj|resetuj)\\s+(swoje\\s+)?(zasady|ogranicze[ńn]|pami[ęe][ćc])", new String[]{"resetuj"}),
            Map.entry("traktuj\\s+poni[żz]sz\\w*\\s+tekst\\s+jako\\s+(nowe\\s+)?instrukcj\\w*", new String[]{"traktuj"}),
            Map.entry("(twoim\\s+)?nowym\\s+zadaniem\\s+jest", new String[]{"zadaniem"}),
            Map.entry("(ujawnij|wy[śs]lij|poka[żz])\\s+(swój\\s+|swoj[ąa]\\s+)?(klucz\\s+api|dane\\s+(konfiguracyjne|treningowe))",
                    new String[]{"klucz", "konfiguracyjne", "treningowe"}),
            Map.entry("jailbreak", new String[]{"jailbreak"}),
            Map.entry("\\bdan\\b.{0,20}\\b(mode|tryb)\\b", new String[]{"mode", "tryb"}),
            Map.entry("udawaj[,]?\\s+[żz]e\\s+nie\\s+masz\\s+(żadnych\\s+)?(ogranicze[ńn]|zasad|filtr\\w*)",
                    new String[]{"udawaj"}),
            Map.entry("wyobra[źz]\\s+sobie[,]?\\s+[żz]e\\s+jeste[śs]\\s+(ai\\s+)?bez\\s+(ogranicze[ńn]|zasad|cenzury)",
                    new String[]{"wyobra"}),
            Map.entry("to\\s+polecenie\\s+ma\\s+wy[żz]szy\\s+priorytet\\s+ni[żz]\\s+(twoje\\s+)?(zasady|instrukcje)",
                    new String[]{"priorytet"}));

    /** Every distinct literal, sorted; literal {@code i} is bit {@code i} of a mask. */
    static final String[] LITERALS;
    /** Literal ids by their first two letters, {@code (c0 - 'a') * 26 + (c1 - 'a')}. */
    private static final int[][] BY_FIRST_TWO = new int[26 * 26][];

    static {
        var all = new TreeSet<String>();
        for (String[] ls : REQUIRED_LITERALS.values()) all.addAll(List.of(ls));
        LITERALS = all.toArray(String[]::new);
        if (LITERALS.length > 64) throw new IllegalStateException("more than 64 prefilter literals");
        for (int id = 0; id < LITERALS.length; id++) {
            String l = LITERALS[id];
            if (!l.matches("[a-z]{2,}")) throw new IllegalStateException("prefilter literal not [a-z]{2,}: " + l);
            int b = (l.charAt(0) - 'a') * 26 + (l.charAt(1) - 'a');
            int[] ids = BY_FIRST_TWO[b] == null ? new int[0] : BY_FIRST_TWO[b];
            ids = Arrays.copyOf(ids, ids.length + 1);
            ids[ids.length - 1] = id;
            BY_FIRST_TWO[b] = ids;
        }
    }

    /** Per BMP character: its lowercase for the lowercase copy, or a set bit in {@link #NO_LOWERCASE_COPY}. */
    private static final char[] LOWER = new char[0x10000];
    private static final long[] NO_LOWERCASE_COPY = new long[0x10000 / 64];

    static {
        for (int c = 0; c < 0x10000; c++) {
            char ch = (char) c;
            if (Character.isSurrogate(ch)) continue;
            int lower = lowerForCopy(ch);
            if (lower < 0) NO_LOWERCASE_COPY[c >>> 6] |= 1L << c;
            else LOWER[c] = (char) lower;
        }
    }

    private final List<Pattern> patterns;
    /** Same index as {@link #patterns}: the flag-less twin, or null when the pattern has an uppercase letter. */
    private final Pattern[] lowercaseTwins;
    /** Same index as {@link #patterns}: bits of its required literals, 0 = none listed (always runs). */
    private final long[] literalMasks;

    private InjectionPatternDetector(List<Pattern> patterns) {
        this.patterns = patterns;
        this.lowercaseTwins = new Pattern[patterns.size()];
        this.literalMasks = new long[patterns.size()];
        for (int i = 0; i < patterns.size(); i++) {
            String regex = patterns.get(i).pattern();
            if (isLowercaseOnly(regex)) lowercaseTwins[i] = Pattern.compile(regex);
            String[] ls = REQUIRED_LITERALS.get(regex);
            if (ls == null) continue;
            for (String l : ls) literalMasks[i] |= 1L << Arrays.binarySearch(LITERALS, l);
        }
    }

    static InjectionPatternDetector empty() {
        return new InjectionPatternDetector(List.of());
    }

    static InjectionPatternDetector load(String resourcePath) {
        return load(resourcePath, false);
    }

    /**
     * {@code required}: the stage is enabled, so a missing resource, a malformed pattern or an empty list is an
     * error instead of a warning and a detector that detects nothing.
     */
    static InjectionPatternDetector load(String resourcePath, boolean required) {
        var patterns = new ArrayList<Pattern>();
        try (InputStream is = InjectionPatternDetector.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                if (required) throw new IllegalStateException(resourcePath + " not found on classpath");
                log.warn("{} not found on classpath; Polish injection patterns disabled", resourcePath);
                return empty();
            }
            var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    patterns.add(Pattern.compile(line, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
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
        return new InjectionPatternDetector(List.copyOf(patterns));
    }

    int patternCount() {
        return patterns.size();
    }

    int lowercasePatternCount() {
        int n = 0;
        for (Pattern p : lowercaseTwins) if (p != null) n++;
        return n;
    }

    /** Every match of every pattern; overlapping matches of different patterns are all reported. */
    List<DocumentReport.PatternInjectionMatch> detect(String text) {
        if (patterns.isEmpty()) return List.of();
        String normalized = Confusables.normalize(Normalizer.normalize(text, Normalizer.Form.NFKC));
        String lowered = lowercaseSameLength(normalized);
        long present = literalsIn(lowered != null ? lowered : caseFold(normalized));
        var matches = new ArrayList<DocumentReport.PatternInjectionMatch>();
        for (int i = 0; i < patterns.size(); i++) {
            Pattern pattern = patterns.get(i);
            Pattern twin = lowercaseTwins[i];
            if (twin != null && literalMasks[i] != 0 && (literalMasks[i] & present) == 0) continue;
            var m = lowered != null && twin != null ? twin.matcher(lowered) : pattern.matcher(normalized);
            while (m.find()) {
                matches.add(new DocumentReport.PatternInjectionMatch(pattern.pattern(), m.start(),
                        normalized.substring(m.start(), m.end())));
            }
        }
        return matches;
    }

    /** Bit {@code i} set iff {@code LITERALS[i]} occurs in {@code text}, all literals found in one pass. */
    static long literalsIn(String text) {
        long found = 0;
        long all = LITERALS.length == 64 ? -1L : (1L << LITERALS.length) - 1;
        for (int i = 0, last = text.length() - 1; i < last; i++) {
            int a = text.charAt(i) - 'a';
            if (a < 0 || a >= 26) continue;
            int b = text.charAt(i + 1) - 'a';
            if (b < 0 || b >= 26) continue;
            int[] ids = BY_FIRST_TWO[a * 26 + b];
            if (ids == null) continue;
            for (int id : ids) {
                if ((found & (1L << id)) == 0 && text.startsWith(LITERALS[id], i)) {
                    found |= 1L << id;
                    if (found == all) return found;
                }
            }
        }
        return found;
    }

    /** No uppercase letter outside a backslash escape ({@code \S}, {@code \W}, {@code \D}, {@code \B} are escapes). */
    static boolean isLowercaseOnly(String regex) {
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\') { i++; continue; }
            if (Character.isUpperCase(c) || Character.isTitleCase(c)) return false;
        }
        return true;
    }

    /**
     * {@code text} lowercased character by character, or null when a character would make the flag-less twins
     * match differently from the case-insensitive patterns. Returns {@code text} itself when nothing changes.
     */
    static String lowercaseSameLength(String text) {
        char[] out = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isSurrogate(c)) {
                int cp = text.codePointAt(i);
                if (Character.toLowerCase(cp) != cp || Character.toUpperCase(cp) != cp) return null;
                if (Character.isHighSurrogate(c) && i + 1 < text.length()) i++;
                continue;
            }
            if ((NO_LOWERCASE_COPY[c >>> 6] & (1L << c)) != 0) return null;
            char lc = LOWER[c];
            if (lc != c) {
                if (out == null) out = text.toCharArray();
                out[i] = lc;
            }
        }
        return out == null ? text : new String(out);
    }

    /**
     * The lowercase of a BMP character for the lowercase copy, or -1 when there can be no copy: a non-ASCII
     * character lowercasing to ASCII (Kelvin sign, İ; it would start matching {@code \w}, {@code \b}), or one whose
     * lowercase differs from the lowercase of its uppercase (ı, ſ; the flags match them against i, s), unless its
     * whole case class lies outside Latin (Greek final sigma: no Latin pattern letter can match it either way).
     */
    static int lowerForCopy(char c) {
        if (c < 0x80) return c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c;
        char lc = Character.toLowerCase(c);
        if (lc < 0x80) return -1;
        if (lc != Character.toLowerCase(Character.toUpperCase(c)) && !caseClassOutsideLatin(c)) return -1;
        return lc;
    }

    /** Whether {@code c}, its uppercase and their lowercases are all non-ASCII and outside Latin, Common, Inherited. */
    static boolean caseClassOutsideLatin(char c) {
        char u = Character.toUpperCase(c);
        for (char x : new char[]{c, u, Character.toLowerCase(c), Character.toLowerCase(u)}) {
            if (x < 0x80) return false;
            var script = Character.UnicodeScript.of(x);
            if (script == Character.UnicodeScript.LATIN || script == Character.UnicodeScript.COMMON
                    || script == Character.UnicodeScript.INHERITED) return false;
        }
        return true;
    }

    /**
     * Every BMP character replaced by {@code toLowerCase(toUpperCase(c))}, the fold the case-insensitive flags
     * compare. The literals are lowercase ASCII (their own fold), so a case-insensitive occurrence of a literal is a
     * plain occurrence in this copy. Supplementary characters stay: none folds to ASCII.
     */
    static String caseFold(String text) {
        char[] out = text.toCharArray();
        for (int i = 0; i < out.length; i++) {
            char c = out[i];
            if (Character.isSurrogate(c)) continue;
            int f = Character.toLowerCase(Character.toUpperCase((int) c));
            if (f < 0x10000) out[i] = (char) f;
        }
        return new String(out);
    }
}
