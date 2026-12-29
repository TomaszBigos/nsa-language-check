package org.madatalk.nsa;

import java.util.Random;

/**
 * Source of detector candidates during training: {@link UniformRandomCandidateGenerator} (classic random strings) or
 * {@link MarkovCandidateGenerator} (word-like strings, which land near the foreign words NSA must reject). All
 * randomness must come from the caller's {@link Random}, so a seeded training is deterministic and one generator can
 * serve concurrent trainings.
 */
public interface DetectorCandidateGenerator {

    /** Returns a lowercase candidate string of exactly {@code length} characters. */
    String next(int length, Random random);

    String name();
}
