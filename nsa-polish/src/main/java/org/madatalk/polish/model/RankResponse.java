package org.madatalk.polish.model;

import java.util.List;
import org.madatalk.nsa.pipeline.MatcherKind;

public record RankResponse(
        String word,
        List<Entry> top,
        MatcherKind matcher,
        long latencyMs
) {
    public record Entry(
            String category,
            boolean fits,
            int matchedDetectors,
            int selfSetSize
    ) {}
}
