package org.madatalk.nsa;

import java.util.Random;
import java.util.function.Supplier;

/**
 * A {@link DetectorCandidateGenerator} built on first use. With a warm detector cache nothing is trained and the
 * Markov model (a second or more to build from the foreign-word list) is never needed. Building is deterministic, so
 * a lazy generator produces exactly the candidates an eager one would.
 */
public final class LazyCandidateGenerator implements DetectorCandidateGenerator {

    private final Supplier<? extends DetectorCandidateGenerator> factory;
    private final String name;
    private volatile DetectorCandidateGenerator delegate;

    public LazyCandidateGenerator(String name, Supplier<? extends DetectorCandidateGenerator> factory) {
        this.name = name;
        this.factory = factory;
    }

    /** The real generator, built on the first call (thread-safe: categories train in parallel). */
    public DetectorCandidateGenerator get() {
        var d = delegate;
        if (d == null) {
            synchronized (this) {
                d = delegate;
                if (d == null) delegate = d = factory.get();
            }
        }
        return d;
    }

    /** True once a cache miss has forced the build — for logging/tests. */
    public boolean isBuilt() {
        return delegate != null;
    }

    @Override
    public String next(int length, Random random) {
        return get().next(length, random);
    }

    @Override
    public String name() {
        return name;
    }
}
