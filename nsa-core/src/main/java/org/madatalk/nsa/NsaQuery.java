package org.madatalk.nsa;


/**
 * One word asked of many detector sets: lowercased and checked for script once, its code buffer reused for every set,
 * and the index scratch carried along. Not thread-safe: one query per word per thread.
 */
public final class NsaQuery {

    final String word;           // lowercased
    final boolean nonLatin;
    final boolean tableChars;    // No pad '#', every char below PackedDetectors.TABLE_SIZE
    final int[] codes;           // word in the current set's code space, re-filled per set
    DetectorIndex.Scratch scratch;

    private NsaQuery(String word, boolean nonLatin) {
        this.word = word;
        this.nonLatin = nonLatin;
        this.codes = new int[word.length()];
        boolean t = true;
        for (int k = 0; k < word.length() && t; k++) {
            char c = word.charAt(k);
            t = c < PackedDetectors.TABLE_SIZE && c != HammingMatching.PAD;
        }
        this.tableChars = t;
    }

    public static NsaQuery of(String input) {
        String word = LowerCase.root(input);
        return new NsaQuery(word, NegativeSelectionAlgorithm.hasNonLatinScript(word));
    }

    /**
     * The calling thread's index scratch, looked up once per query.
     */
    DetectorIndex.Scratch scratch() {
        if (scratch == null) scratch = DetectorIndex.threadScratch();
        return scratch;
    }
}
