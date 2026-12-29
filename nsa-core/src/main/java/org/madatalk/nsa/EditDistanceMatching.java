package org.madatalk.nsa;

/**
 * Levenshtein edit-distance matching.
 * Two strings match if their edit distance {@code <=} maxDistance.
 */
public class EditDistanceMatching implements MatchingStrategy {

    private final int maxDistance;

    public EditDistanceMatching(int maxDistance) {
        this.maxDistance = maxDistance;
    }

    @Override
    public boolean matches(String a, String b) {
        return levenshtein(a, b) <= maxDistance;
    }

    private int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                curr[j] = a.charAt(i - 1) == b.charAt(j - 1)
                    ? prev[j - 1]
                    : 1 + Math.min(prev[j - 1], Math.min(prev[j], curr[j - 1]));
            }
            int[] tmp = prev; prev = curr; curr = tmp;
        }
        return prev[b.length()];
    }

    @Override
    public String name() {
        return "edit-distance (max=" + maxDistance + ")";
    }
}