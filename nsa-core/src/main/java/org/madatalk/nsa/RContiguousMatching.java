package org.madatalk.nsa;

/**
 * R-contiguous substring matching: two strings match if they share
 * a common substring of length r (adapted from the classic binary NSA).
 */
public class RContiguousMatching implements MatchingStrategy {

    private final int r;

    public RContiguousMatching(int r) {
        if (r < 1) throw new IllegalArgumentException("r must be >= 1");
        this.r = r;
    }

    public int r() { return r; }

    @Override
    public boolean matches(String a, String b) {
        if (a.length() < r || b.length() < r) return false;
        for (int i = 0; i <= a.length() - r; i++) {
            if (b.contains(a.substring(i, i + r))) return true;
        }
        return false;
    }

    @Override
    public String name() {
        return "r-contiguous (r=" + r + ")";
    }
}