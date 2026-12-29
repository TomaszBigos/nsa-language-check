package org.madatalk.nsa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.madatalk.nsa.data.LanguageDataset;
import org.madatalk.nsa.data.LanguageDataset.Language;
import org.madatalk.nsa.data.LanguageDataset.Source;

/**
 * Exact and fuzzy (Levenshtein) lookup of a word in a language dataset. The search uses {@link TypoIndex} (words by
 * length with cheap lower bounds) and, for distances up to {@value SegmentIndex#MAX_K}, {@link SegmentIndex}
 * (candidates by shared segments); both only skip words a full scan would reject.
 */
public final class DictionaryLookup {

    private DictionaryLookup() {
    }

    /** A dataset entry at an edit distance; ordered by distance, then by word. */
    public record Match(LanguageDataset.Entry entry, int editDistance) implements Comparable<Match> {

        public boolean isExact() {
            return editDistance == 0;
        }

        @Override
        public int compareTo(Match o) {
            int c = Integer.compare(this.editDistance, o.editDistance);
            return c != 0 ? c : this.entry.word().compareTo(o.entry.word());
        }
    }

    public record LookupResult(String query, List<Match> matches) {
        public boolean hasExact() { return !matches.isEmpty() && matches.get(0).isExact(); }
        public boolean hasMatches() { return !matches.isEmpty(); }
        public List<Match> exact() { return matches.stream().filter(Match::isExact).toList(); }
        public List<Match> fuzzy() { return matches.stream().filter(m -> !m.isExact()).toList(); }
    }

    private static final ThreadLocal<SegmentIndex.Scratch> SCRATCH = ThreadLocal.withInitial(SegmentIndex.Scratch::new);

    /** Every entry within {@code maxDistance} of {@code word} (case-insensitive), nearest first. */
    public static LookupResult lookup(String word, int maxDistance, Language language, Source source) {
        TypoIndex idx = TypoIndex.of(language, source);
        var q = idx.new Query(LowerCase.root(word).trim(), maxDistance);
        var matches = new ArrayList<Match>();
        for (int p = q.bandStart(); p < q.bandEnd(); p++) {
            int d = q.distanceTo(p);
            if (d <= maxDistance) matches.add(new Match(idx.entryAt(p), d));
        }
        Collections.sort(matches);   // stable: equal words keep the dataset order
        return new LookupResult(word, Collections.unmodifiableList(matches));
    }

    /**
     * The first match {@link #lookup} would return ({@code fuzzyOnly}: the first non-exact one), or {@code null},
     * without building the list.
     */
    public static Match nearest(String word, int maxDistance, boolean fuzzyOnly, Language language, Source source) {
        TypoIndex idx = TypoIndex.of(language, source);
        var q = idx.new Query(LowerCase.root(word).trim(), maxDistance);
        if (maxDistance < 0 || maxDistance > SegmentIndex.MAX_K) return nearestInBand(idx, q, fuzzyOnly);
        var sc = SCRATCH.get();
        int n = idx.segments(maxDistance).candidates(q.word, q.mask, sc);
        Match best = null;
        int bestPos = -1;
        for (int c = 0; c < n; c++) {
            int p = sc.buf[c];
            int d = q.distanceTo(p);
            if (d > maxDistance || (fuzzyOnly && d == 0)) continue;
            var candidate = new Match(idx.entryAt(p), d);
            int cmp = best == null ? -1 : candidate.compareTo(best);
            if (cmp < 0 || cmp == 0 && p < bestPos) {   // an equal word: the earlier position, as the band scan
                best = candidate;
                bestPos = p;
            }
        }
        return best;
    }

    /** {@link #nearest} by scanning the whole length band (for large distances, and as the tests' reference). */
    static Match nearestInBand(String word, int maxDistance, boolean fuzzyOnly, Language language, Source source) {
        TypoIndex idx = TypoIndex.of(language, source);
        return nearestInBand(idx, idx.new Query(LowerCase.root(word).trim(), maxDistance), fuzzyOnly);
    }

    private static Match nearestInBand(TypoIndex idx, TypoIndex.Query q, boolean fuzzyOnly) {
        Match best = null;
        for (int p = q.bandStart(); p < q.bandEnd(); p++) {
            int d = q.distanceTo(p);
            if (d > q.maxDistance || (fuzzyOnly && d == 0)) continue;
            var candidate = new Match(idx.entryAt(p), d);
            if (best == null || candidate.compareTo(best) < 0) best = candidate;
        }
        return best;
    }

    /** The entries the segment index offers for {@code word} at distance {@code k}, in no order (for tests). */
    static List<LanguageDataset.Entry> segmentCandidates(String word, int k, Language language, Source source) {
        TypoIndex idx = TypoIndex.of(language, source);
        String w = LowerCase.root(word).trim();
        var sc = new SegmentIndex.Scratch();
        int n = idx.segments(k).candidates(w, TypoIndex.mask(w), sc);
        var out = new ArrayList<LanguageDataset.Entry>(n);
        for (int c = 0; c < n; c++) out.add(idx.entryAt(sc.buf[c]));
        return out;
    }

    /** Bit {@code c & 63} set for every character of the word (the letter mask of the lower bounds). */
    public static long mask(String s) {
        return TypoIndex.mask(s);
    }

    /**
     * {@link #editDistance} when it is {@code <= maxDistance}, otherwise some value {@code > maxDistance}: stops as soon
     * as the length difference or a whole DP row exceeds the limit.
     */
    public static int distanceWithin(String a, String b, int maxDistance) {
        return distanceWithin(a, b, maxDistance, null);
    }

    /** {@link #distanceWithin(String, String, int)} reusing {@code dp} as the DP row when it is long enough. */
    public static int distanceWithin(String a, String b, int maxDistance, int[] dp) {
        int m = a.length(), n = b.length();
        int lenDiff = Math.abs(m - n);
        if (lenDiff > 20) return lenDiff;
        if (lenDiff > maxDistance) return maxDistance + 1;
        if (dp == null || dp.length < n + 1) dp = new int[n + 1];
        for (int j = 0; j <= n; j++) dp[j] = j;
        for (int i = 1; i <= m; i++) {
            int prev = dp[0];
            dp[0] = i;
            int rowMin = dp[0];
            for (int j = 1; j <= n; j++) {
                int temp = dp[j];
                dp[j] = a.charAt(i - 1) == b.charAt(j - 1) ? prev : 1 + Math.min(prev, Math.min(dp[j], dp[j - 1]));
                prev = temp;
                if (dp[j] < rowMin) rowMin = dp[j];
            }
            if (rowMin > maxDistance) return maxDistance + 1;
        }
        return dp[n];
    }

    /** Levenshtein distance (a length difference above 20 is returned as is). */
    public static int editDistance(String a, String b) {
        int m = a.length(), n = b.length();
        if (Math.abs(m - n) > 20) return Math.abs(m - n);
        int[] dp = new int[n + 1];
        for (int j = 0; j <= n; j++) dp[j] = j;
        for (int i = 1; i <= m; i++) {
            int prev = dp[0];
            dp[0] = i;
            for (int j = 1; j <= n; j++) {
                int temp = dp[j];
                dp[j] = a.charAt(i - 1) == b.charAt(j - 1) ? prev : 1 + Math.min(prev, Math.min(dp[j], dp[j - 1]));
                prev = temp;
            }
        }
        return dp[n];
    }
}
