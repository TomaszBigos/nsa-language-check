package org.madatalk.nsa.pipeline;

import java.util.Arrays;

import org.madatalk.nsa.DictionaryLookup;

/**
 * The brand names a typosquat check compares a word with: sorted (ties go to the alphabetically first brand),
 * indexed by length, each with its letter mask. A scan only runs the edit-distance computation for brands whose
 * length and letters can be within the distance: one edit changes the set of letters by at most two bits, so a brand
 * whose mask differs from the word's in more than {@code 2 * maxDistance} bits is farther than {@code maxDistance}.
 */
public final class BrandTokens {

    private final String[] tokens;
    private final long[] masks;
    /** Token indexes ordered by (length, index); {@code lengthStart[L]} = the first position with a length >= L. */
    private final int[] byLength;
    private final int[] lengthStart;

    private BrandTokens(String[] tokens) {
        this.tokens = tokens;
        this.masks = new long[tokens.length];
        for (int i = 0; i < tokens.length; i++) masks[i] = DictionaryLookup.mask(tokens[i]);
        int maxLen = 0;
        for (String t : tokens) maxLen = Math.max(maxLen, t.length());
        this.lengthStart = new int[maxLen + 2];
        for (String t : tokens) lengthStart[t.length() + 1]++;
        for (int l = 1; l < lengthStart.length; l++) lengthStart[l] += lengthStart[l - 1];
        int[] fill = Arrays.copyOf(lengthStart, lengthStart.length);
        this.byLength = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) byLength[fill[tokens[i].length()]++] = i;
    }

    /** The distinct tokens of {@code tokens}, sorted. */
    public static BrandTokens of(Iterable<String> tokens) {
        var all = new java.util.TreeSet<String>();
        for (String t : tokens) all.add(t);
        return new BrandTokens(all.toArray(String[]::new));
    }

    public static BrandTokens empty() {
        return new BrandTokens(new String[0]);
    }

    /**
     * Positions {@code nearStart..nearEnd} (in {@link #byLength} order) hold exactly the tokens whose length is within
     * {@code maxDistance} of {@code length}; tokens of other lengths cannot be within the distance.
     */
    public int nearStart(int length, int maxDistance) {
        return lengthStart[clampLength(length - maxDistance)];
    }

    /** End (exclusive) of {@link #nearStart}'s range. */
    public int nearEnd(int length, int maxDistance) {
        return lengthStart[clampLength((long) length + maxDistance + 1)];
    }

    /** The token index at {@code position} of the (length, index) order. */
    public int byLength(int position) {
        return byLength[position];
    }

    private int clampLength(long length) {
        return (int) Math.max(0, Math.min(length, lengthStart.length - 1));
    }

    public int size() {
        return tokens.length;
    }

    public boolean isEmpty() {
        return tokens.length == 0;
    }

    /** Token {@code i} in ascending order. */
    public String get(int i) {
        return tokens[i];
    }

    public boolean contains(String s) {
        return Arrays.binarySearch(tokens, s) >= 0;
    }

    /** The letter mask of a word, to pass to {@link #mayBeWithin}. */
    public static long mask(String word) {
        return DictionaryLookup.mask(word);
    }

    /**
     * Whether brand {@code i} can be within {@code maxDistance} of a word with letter mask {@code wordMask}. Above a
     * distance of 20 always true (the edit-distance routine reports a length difference there, not a distance).
     */
    public boolean mayBeWithin(int i, long wordMask, int maxDistance) {
        return maxDistance > 20 || Long.bitCount(wordMask ^ masks[i]) <= 2 * maxDistance;
    }

    public java.util.List<String> asList() {
        return java.util.List.of(tokens);
    }
}
