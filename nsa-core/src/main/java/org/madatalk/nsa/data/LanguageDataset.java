package org.madatalk.nsa.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class LanguageDataset {

    /**
     * A language of the datasets: its key (the data lives under {@code /data/<key>/} on the classpath, and the key is
     * part of every detector-cache entry) and, for a language added by its user, the directory that holds its files
     * instead of the classpath. Instances are interned, one per (key, directory), so they compare by identity.
     */
    public static final class Language {
        /** Most distinct languages one process can hold (each has slots in per-language indexes). */
        public static final int MAX = 64;
        private static final List<Language> ALL = new ArrayList<>();

        public static final Language MALAGASY = intern("malagasy", null);
        public static final Language POLISH = intern("polish", null);

        private final String key;
        private final Path dataDir;
        private final int id;

        private Language(String key, Path dataDir, int id) {
            this.key = key;
            this.dataDir = dataDir;
            this.id = id;
        }

        /** The language whose files are on the classpath under {@code /data/<key>/}. */
        public static Language of(String key) {
            return intern(key, null);
        }

        /** The language whose files are in {@code dataDir} ({@code categories.txt}, {@code <source>/*.csv}, ...). */
        public static Language of(String key, Path dataDir) {
            return intern(key, dataDir.toAbsolutePath().normalize());
        }

        private static synchronized Language intern(String key, Path dataDir) {
            if (key == null || !key.matches("[a-z0-9][a-z0-9_-]*")) {
                throw new IllegalArgumentException("language key must be lowercase letters, digits, '-' or '_': " + key);
            }
            for (Language l : ALL) {
                if (l.key.equals(key) && Objects.equals(l.dataDir, dataDir)) return l;
            }
            if (ALL.size() == MAX) throw new IllegalStateException("more than " + MAX + " languages in one process");
            var language = new Language(key, dataDir, ALL.size());
            ALL.add(language);
            return language;
        }

        public String key() {
            return key;
        }

        /** The directory of a language added with {@link #of(String, Path)}; null for one on the classpath. */
        public Path dataDir() {
            return dataDir;
        }

        /** Dense index in this process: 0 = Malagasy, 1 = Polish, then in the order languages were added. */
        public int id() {
            return id;
        }

        /** A data file of this language ({@code name} relative to its data root), or null when there is none. */
        public InputStream open(String name) throws IOException {
            if (dataDir == null) return LanguageDataset.class.getResourceAsStream("/data/" + key + "/" + name);
            Path p = dataDir.resolve(name);
            return Files.isRegularFile(p) ? Files.newInputStream(p) : null;
        }

        /** Where {@link #open} looks for {@code name}, for messages. */
        public String describe(String name) {
            return dataDir == null ? "/data/" + key + "/" + name + " (classpath)" : dataDir.resolve(name).toString();
        }

        /** A built-in language by name or code: malagasy | mg | polish | pl. */
        public static Language parse(String s) {
            if (s == null) {
                throw new IllegalArgumentException("--language is required (malagasy | polish)");
            }
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "malagasy", "mg" -> MALAGASY;
                case "polish",  "pl" -> POLISH;
                default -> throw new IllegalArgumentException(
                        "Unknown language: " + s + " (expected: malagasy | polish)");
            };
        }

        @Override
        public String toString() {
            return dataDir == null ? key.toUpperCase(Locale.ROOT) : key + " (" + dataDir + ")";
        }
    }

    public enum Source {
        CLAUDE("claude"),
        DEEPSEEK("deepseek"),
        BOTH("both"),
        MERGED("merged"),
        /** CLAUDE plus one PoliMorf-derived inflected form per word (data/polish/inflected/) — self-set expansion experiment. */
        CLAUDE_INFLECTED("claude-inflected"),
        /** A language added by its user: {@code categories.txt} and {@code words/<category>.csv}. */
        WORDS("words");

        private final String key;
        Source(String key) { this.key = key; }
        public String key() { return key; }

        public static Source parse(String s) {
            if (s == null) return CLAUDE;
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "claude"   -> CLAUDE;
                case "deepseek" -> DEEPSEEK;
                case "both", "all", "claude+deepseek" -> BOTH;
                case "merged"   -> MERGED;
                case "claude-inflected", "inflected", "64k" -> CLAUDE_INFLECTED;
                case "words"    -> WORDS;
                default -> throw new IllegalArgumentException(
                        "Unknown source: " + s + " (expected: claude | deepseek | both | merged | claude-inflected | words)");
            };
        }
    }

    public record Entry(String word, String english, String category) {}

    private static final Map<Language, EnumMap<Source, List<Entry>>>  CACHE            = new HashMap<>();
    private static final Map<Language, EnumMap<Source, List<String>>> CATEGORIES_CACHE = new HashMap<>();

    private LanguageDataset() {}

    // ── Public API — Language is always required ────────────────────────────────

    public static synchronized List<Entry> getEntries(Language language, Source source) {
        return CACHE
                .computeIfAbsent(language, l -> new EnumMap<>(Source.class))
                .computeIfAbsent(source, s -> loadFor(language, s));
    }

    public static List<String> getWords(Language language, Source source) {
        return getEntries(language, source).stream().map(Entry::word).toList();
    }

    public static Entry findEntry(Language language, Source source, String word) {
        return getEntries(language, source).stream()
                .filter(e -> e.word().equalsIgnoreCase(word))
                .findFirst()
                .orElse(null);
    }

    public static int size(Language language, Source source) {
        return getEntries(language, source).size();
    }

    // ── Category API ─────────────────────────────────────────────────────────────

    public static synchronized List<String> getCategories(Language language, Source source) {
        return CATEGORIES_CACHE
                .computeIfAbsent(language, l -> new EnumMap<>(Source.class))
                .computeIfAbsent(source, s -> loadCategoriesFor(language, s));
    }

    /**
     * Entries and words per category, grouped once per loaded dataset; the returned lists are the same instances on
     * every call (callers may memoize on them).
     */
    private record ByCategory(Map<String, List<Entry>> entries, Map<String, List<String>> words) {}

    private static final Map<List<Entry>, ByCategory> BY_CATEGORY =
            Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    private static ByCategory byCategory(List<Entry> all) {
        return BY_CATEGORY.computeIfAbsent(all, list -> {
            var grouped = new LinkedHashMap<String, List<Entry>>();
            for (Entry e : list) {
                grouped.computeIfAbsent(e.category().toLowerCase(java.util.Locale.ROOT), k -> new ArrayList<>()).add(e);
            }
            var entries = new HashMap<String, List<Entry>>();
            var words = new HashMap<String, List<String>>();
            grouped.forEach((k, v) -> {
                entries.put(k, List.copyOf(v));
                words.put(k, v.stream().map(Entry::word).toList());
            });
            return new ByCategory(entries, words);
        });
    }

    public static List<Entry> getEntriesByCategory(Language language, Source source, String category) {
        var all = getEntries(language, source);
        var hit = byCategory(all).entries().get(category.toLowerCase(java.util.Locale.ROOT));
        if (hit != null) return hit;
        // Not a grouped key: keep the historical equalsIgnoreCase semantics exactly.
        return all.stream().filter(e -> e.category().equalsIgnoreCase(category)).toList();
    }

    public static List<String> getWordsByCategory(Language language, Source source, String category) {
        var all = getEntries(language, source);
        var hit = byCategory(all).words().get(category.toLowerCase(java.util.Locale.ROOT));
        if (hit != null) return hit;
        return getEntriesByCategory(language, source, category).stream().map(Entry::word).toList();
    }

    // ── Loading ─────────────────────────────────────────────────────────────────

    private static List<Entry> loadFor(Language language, Source source) {
        var entries = new ArrayList<Entry>();
        var categories = loadCategoriesFor(language, source);
        if (source == Source.BOTH) {
            var seen = new LinkedHashMap<String, Entry>();
            for (String category : categories) {
                loadCategoryFile(language, Source.CLAUDE.key(),   category, entries, true);
                loadCategoryFile(language, Source.DEEPSEEK.key(), category, entries, true);
            }
            for (Entry e : entries) {
                String key = e.word().toLowerCase(Locale.ROOT) + "|" + e.category();
                seen.putIfAbsent(key, e);
            }
            return Collections.unmodifiableList(new ArrayList<>(seen.values()));
        }
        if (source == Source.CLAUDE_INFLECTED) {
            var seen = new LinkedHashMap<String, Entry>();
            for (String category : categories) {
                loadCategoryFile(language, Source.CLAUDE.key(), category, entries, true);
                loadCategoryFile(language, "inflected",         category, entries, true);
            }
            for (Entry e : entries) {
                String key = e.word().toLowerCase(Locale.ROOT) + "|" + e.category();
                seen.putIfAbsent(key, e);
            }
            return Collections.unmodifiableList(new ArrayList<>(seen.values()));
        }
        for (String category : categories) {
            loadCategoryFile(language, source.key(), category, entries, source == Source.MERGED);
        }
        return Collections.unmodifiableList(entries);
    }

    private static List<String> loadCategoriesFor(Language language, Source source) {
        String indexFile = language.describe(source == Source.MERGED ? "merged_categories.txt" : "categories.txt");
        var cats = new ArrayList<String>();
        try (InputStream is = language.open(source == Source.MERGED ? "merged_categories.txt" : "categories.txt")) {
            if (is == null) throw new IllegalStateException(indexFile + " not found");
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty()) cats.add(line);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to load category index " + indexFile + ": " + e.getMessage(), e);
        }
        if (cats.isEmpty()) throw new IllegalStateException(indexFile + " is empty");
        return Collections.unmodifiableList(cats);
    }

    private static void loadCategoryFile(Language language, String subfolder, String category,
                                         List<Entry> entries, boolean missingOk) {
        var name = subfolder + "/" + category + ".csv";
        var path = language.describe(name);
        try (InputStream is = language.open(name)) {
            if (is == null) {
                if (missingOk) return;
                throw new IllegalStateException(path + " not found");
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                int lineNumber = 0;
                while ((line = reader.readLine()) != null) {
                    lineNumber++;
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    var parts = line.split(",", 2);
                    if (parts.length != 2 || parts[0].isBlank()) {
                        throw new IllegalStateException("line " + lineNumber + " is not word,gloss: " + line);
                    }
                    entries.add(new Entry(parts[0].trim(), parts[1].trim(), category));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to load category file " + path + ": " + e.getMessage(), e);
        }
    }
}
