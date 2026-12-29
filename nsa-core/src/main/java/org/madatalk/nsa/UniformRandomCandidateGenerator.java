package org.madatalk.nsa;

import java.util.Random;

/**
 * Uniformly random strings over a fixed alphabet; one {@code random.nextInt(charset.length)} per character.
 */
public final class UniformRandomCandidateGenerator implements DetectorCandidateGenerator {

    private final char[] charset;

    public UniformRandomCandidateGenerator(char[] charset) {
        if (charset == null || charset.length == 0)
            throw new IllegalArgumentException("charset must not be empty");
        this.charset = charset.clone();
    }

    @Override
    public String next(int length, Random random) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(charset[random.nextInt(charset.length)]);
        }
        return sb.toString();
    }

    @Override
    public String name() {
        return "uniform";
    }
}
