package org.madatalk.nsa.pipeline;

/** The matching rule of the category detectors. */
public enum MatcherKind {
    /** r-contiguous (r = 3): fast, looser; the default. */
    RCONTIGUOUS,
    /** Hamming on length-normalized words (4 of 6): stricter, more precise. */
    HAMMING;

    public static MatcherKind orDefault(MatcherKind kind) {
        return kind == null ? RCONTIGUOUS : kind;
    }
}
