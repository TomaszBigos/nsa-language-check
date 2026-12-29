package org.madatalk.nsa.pipeline;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A dictionary of foreign words with their languages, read from {@code foreign_words.txt}: one word per line,
 * {@code word<TAB>lang1,lang2,...} (a word can belong to several languages, e.g. a cognate; a line without a tab is a
 * word with no languages). {@link #words()} also feeds the Markov corpus of the detector training.
 *
 * <p>Memory layout, because the Polish list has ~470 000 words: the UTF-8 bytes of all words back to back in one
 * array, sorted in {@code String.compareTo} order (so {@link #words()} iterates in the order the detector-cache keys
 * expect), the language sets shared by index, and an open-addressing hash table of word indexes whose slots also
 * carry extra hash bits, so a lookup usually compares one stored word.
 */
public final class ForeignWordDictionary {

    private static final Logger log = LoggerFactory.getLogger(ForeignWordDictionary.class);

    private final byte[] blob;
    private final int[] offsets;            // word i = blob[offsets[i], offsets[i + 1])
    private final short[] langIndex;        // word i -> langSets[langIndex[i]]
    private final List<Set<String>> langSets;
    /** Slots: 0 = empty, else (hash fingerprint << idxBits) | (word index + 1); load factor <= 0.5. */
    private final int[] table;
    private final int tableShift;
    private final int idxBits;
    private final int idxMask;

    private ForeignWordDictionary(byte[] blob, int[] offsets, short[] langIndex, List<Set<String>> langSets,
                                  int[] hashes) {
        this.blob = blob;
        this.offsets = offsets;
        this.langIndex = langIndex;
        this.langSets = langSets;
        int bits = Math.max(1, 33 - Integer.numberOfLeadingZeros(Math.max(1, hashes.length)));   // >= 2n slots
        this.table = new int[1 << bits];
        this.tableShift = 32 - bits;
        this.idxBits = Math.max(1, 32 - Integer.numberOfLeadingZeros(hashes.length));
        this.idxMask = idxBits == 32 ? -1 : (1 << idxBits) - 1;
        for (int i = 0; i < hashes.length; i++) {
            int s = slot(hashes[i]);
            while (table[s] != 0) s = (s + 1) & (table.length - 1);
            table[s] = (fingerprint(hashes[i]) << idxBits) | (i + 1);
        }
    }

    private int slot(int hash) {
        return (hash * 0x9E3779B9) >>> tableShift;
    }

    /** The top {@code 32 - idxBits} bits of a second multiplicative hash (0 when the index takes all 32 bits). */
    private int fingerprint(int hash) {
        return idxBits >= 32 ? 0 : (hash * 0x85EBCA6B) >>> idxBits;
    }

    public static ForeignWordDictionary empty() {
        return of(Map.of());
    }

    /** Freezes a word -> languages map into the compact layout. Language sets equal by value share one index. */
    private static ForeignWordDictionary of(Map<String, Set<String>> entries) {
        var words = new java.util.ArrayList<>(entries.keySet());
        java.util.Collections.sort(words);
        var sets = new java.util.ArrayList<Set<String>>();
        var setIndex = new HashMap<Set<String>, Integer>();
        sets.add(Set.of());
        setIndex.put(Set.of(), 0);
        var encoded = new byte[words.size()][];
        int[] hashes = new int[words.size()];
        int total = 0;
        for (int i = 0; i < encoded.length; i++) {
            encoded[i] = words.get(i).getBytes(StandardCharsets.UTF_8);
            hashes[i] = words.get(i).hashCode();
            total += encoded[i].length;
        }
        byte[] blob = new byte[total];
        int[] offsets = new int[words.size() + 1];
        short[] langIndex = new short[words.size()];
        int pos = 0;
        for (int i = 0; i < encoded.length; i++) {
            offsets[i] = pos;
            System.arraycopy(encoded[i], 0, blob, pos, encoded[i].length);
            pos += encoded[i].length;
            Set<String> langs = entries.get(words.get(i));
            int idx = setIndex.computeIfAbsent(langs, s -> {
                sets.add(s);
                return sets.size() - 1;
            });
            if (idx > Short.MAX_VALUE) {
                throw new IllegalStateException("more than " + Short.MAX_VALUE + " distinct language lists");
            }
            langIndex[i] = (short) idx;
        }
        offsets[words.size()] = pos;
        return new ForeignWordDictionary(blob, offsets, langIndex, List.copyOf(sets), hashes);
    }

    /** Index of {@code word} (already lower-cased), or -1. */
    private int indexOf(String word) {
        int mask = table.length - 1, h = word.hashCode(), fp = fingerprint(h);
        for (int s = slot(h); ; s = (s + 1) & mask) {
            int v = table[s];
            if (v == 0) return -1;
            if (v >>> idxBits != fp) continue;
            int i = (v & idxMask) - 1;
            if (compareStored(i, word) == 0) return i;
        }
    }

    /**
     * Stored word {@code i} vs {@code s} in String.compareTo order: the UTF-8 bytes are decoded on
     * the fly into UTF-16 code units (a 4-byte sequence into its surrogate pair — the Polish list has
     * one supplementary letter) and compared unit by unit. The stored bytes are always valid UTF-8,
     * written by {@link #of}.
     */
    private int compareStored(int i, String s) {
        int p = offsets[i], end = offsets[i + 1], j = 0, n = s.length();
        char pendingLow = 0;
        while (true) {
            char c;
            if (pendingLow != 0) {
                c = pendingLow;
                pendingLow = 0;
            } else if (p < end) {
                int b = blob[p] & 0xFF;
                if (b < 0x80) {
                    c = (char) b;
                    p += 1;
                } else if (b < 0xE0) {
                    c = (char) (((b & 0x1F) << 6) | (blob[p + 1] & 0x3F));
                    p += 2;
                } else if (b < 0xF0) {
                    c = (char) (((b & 0x0F) << 12) | ((blob[p + 1] & 0x3F) << 6) | (blob[p + 2] & 0x3F));
                    p += 3;
                } else {
                    int cp = ((b & 0x07) << 18) | ((blob[p + 1] & 0x3F) << 12)
                            | ((blob[p + 2] & 0x3F) << 6) | (blob[p + 3] & 0x3F);
                    p += 4;
                    c = Character.highSurrogate(cp);
                    pendingLow = Character.lowSurrogate(cp);
                }
            } else {
                return j < n ? -1 : 0;
            }
            if (j >= n) return 1;
            char q = s.charAt(j++);
            if (c != q) return c - q;
        }
    }

    private String wordAt(int i) {
        return new String(blob, offsets[i], offsets[i + 1] - offsets[i], StandardCharsets.UTF_8);
    }

    /**
     * {@code required} = the stage that reads it is ENABLED, so a missing or
     * unreadable resource or an empty list is a startup error instead of a WARN line and
     * a detector that silently detects nothing (e.g. a consumer without the data jar on its classpath).
     * {@link #load} stays lenient: a missing file legitimately means "empty" in tests that load the OTHER
     * pipeline's list on purpose (ForeignWordDictionaryProductionFileTest).
     */
    public static ForeignWordDictionary loadRequired(String resourcePath) {
        try (InputStream is = ForeignWordDictionary.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException(resourcePath + " not found on classpath (required by an enabled stage)");
            }
            var lines = new java.util.ArrayList<String>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) lines.add(line);
            }
            var dict = parse(lines);
            if (dict.size() == 0) throw new IllegalStateException(resourcePath + " is empty");
            return dict;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("Failed to load " + resourcePath, e);
        }
    }

    public static ForeignWordDictionary load(String resourcePath) {
        try (InputStream is = ForeignWordDictionary.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                log.warn("{} not found on classpath — foreign-dictionary list disabled", resourcePath);
                return empty();
            }
            var lines = new java.util.ArrayList<String>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    lines.add(line);
                }
            }
            return parse(lines);
        } catch (Exception e) {
            log.warn("Failed to load {}: {}", resourcePath, e.getMessage());
            return empty();
        }
    }

    /** Package-visible for unit testing without a classpath resource. */
    public static ForeignWordDictionary parse(List<String> lines) {
        var map = new HashMap<String, Set<String>>();
        // One Set instance per distinct language list, codes shared too:
        // the ~330k lines carry only a few thousand distinct lists, and a fresh Set plus
        // fresh "en"/"de" Strings per line were ~0.35M live Sets on the heap after startup.
        var canonical = new HashMap<String, Set<String>>();
        for (String rawLine : lines) {
            // the tab is looked for in the raw line: trim() would strip it, and "\tde" (no word) would read as "de"
            if (rawLine.isBlank()) continue;

            int tab = rawLine.indexOf('\t');
            if (tab < 0) {
                // Old flat format (or a line with no language info): the whole
                // line is the word, no languages — containsKey() is unaffected.
                map.put(rawLine.trim().toLowerCase(Locale.ROOT), Set.of());
                continue;
            }

            String word = rawLine.substring(0, tab).trim().toLowerCase(Locale.ROOT);
            if (word.isEmpty()) continue;
            String langsPart = rawLine.substring(tab + 1).trim();
            Set<String> langs = langsPart.isEmpty()
                    ? Set.of()
                    : canonical.computeIfAbsent(langsPart, k -> java.util.Arrays.stream(k.split(","))
                            .map(s -> s.trim().intern())
                            .filter(s -> !s.isEmpty())
                            .collect(Collectors.toUnmodifiableSet()));
            map.put(word, langs);
        }
        return of(map);
    }

    /**
     * Union of two dictionaries; a word in both gets both language sets. For a lookup-only extension (the Polish
     * pipeline adds {@code foreign_words_mg.txt}); the caller keeps the original instance for anything that must not
     * see the extra words, e.g. the Markov corpus.
     */
    public static ForeignWordDictionary union(ForeignWordDictionary a, ForeignWordDictionary b) {
        if (b.size() == 0) return a;
        if (a.size() == 0) return b;
        var map = a.toMap();
        b.toMap().forEach((word, langs) -> map.merge(word, langs, (x, y) -> {
            var both = new java.util.HashSet<String>(x);
            both.addAll(y);
            return Set.copyOf(both);
        }));
        return of(map);
    }

    private Map<String, Set<String>> toMap() {
        var map = new HashMap<String, Set<String>>(size() * 2);
        for (int i = 0; i < size(); i++) {
            map.put(wordAt(i), langSets.get(langIndex[i]));
        }
        return map;
    }

    public boolean containsKey(String word) {
        return indexOf(org.madatalk.nsa.LowerCase.root(word)) >= 0;
    }

    /** Empty when the word isn't in the dictionary, or was loaded from a language-less (old-format) line. */
    public Set<String> languagesOf(String word) {
        int i = indexOf(org.madatalk.nsa.LowerCase.root(word));
        return i < 0 ? Set.of() : langSets.get(langIndex[i]);
    }

    /**
     * Every known word, sorted (String.compareTo) — the Markov candidate-generator corpus and its
     * cache-key hash. A view: each element is decoded on access, nothing is kept.
     */
    public List<String> words() {
        return new java.util.AbstractList<>() {
            @Override
            public String get(int i) {
                java.util.Objects.checkIndex(i, size());
                return wordAt(i);
            }

            @Override
            public int size() {
                return langIndex.length;
            }
        };
    }

    public int size() {
        return langIndex.length;
    }

    /** Distinct language codes across all entries — startup-summary diagnostics. */
    public Set<String> languages() {
        return langSets.stream()
                .flatMap(Set::stream)
                .collect(Collectors.toUnmodifiableSet());
    }
}
