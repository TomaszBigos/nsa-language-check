package org.madatalk.nsa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * On-disk cache of trained detector sets: training dominates the start-up time, a cache hit skips it.
 * <p>Every input that can change a trained set is part of the file name (language, source, category, matcher and its
 * parameters, detector count, seed, candidate-generator signature, a hash of the category's words), so a changed
 * input is a different file, never a stale hit. A write failure (read-only file system, full disk) only means "train,
 * don't cache".
 */
public final class DetectorCache {

    private static final Logger log = LoggerFactory.getLogger(DetectorCache.class);

    private final Path dir;

    public DetectorCache(Path dir) {
        this.dir = dir;
    }

    /** The directory of a configured {@code nsa.cache-dir}: empty = {@code <java.io.tmpdir>/nsa}. */
    public static Path directory(String configured) {
        return configured == null || configured.isBlank()
                ? Path.of(System.getProperty("java.io.tmpdir"), "nsa") : Path.of(configured);
    }

    /** 64-bit hex prefix of SHA-256 over the sorted, newline-joined word list — enough to key a cache filename. */
    public static String hash(Collection<String> words) {
        var sorted = new ArrayList<>(words);
        Collections.sort(sorted);
        return sha256(String.join("\n", sorted));
    }

    private static String sha256(String s) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            var digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
            var sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public record Key(String language, String source, String category, String matcherName,
                       int detectorCount, long seed, String generatorSignature, String selfSetHash) {

        private static String safe(String s) {
            return s.replaceAll("[^a-zA-Z0-9._+-]", "_");
        }

        String fileName() {
            return safe(language) + "_" + safe(source) + "_" + safe(category) + "_" + safe(matcherName)
                    + "_det" + detectorCount + "_seed" + seed + "_" + safe(generatorSignature)
                    + "_" + selfSetHash + ".cache";
        }
    }

    /**
     * The detectors stored under {@code key}, or empty (= train) when there is no entry or it is not a complete set:
     * exactly {@code key.detectorCount()} non-empty lines, the last one terminated (an empty or truncated file would
     * make every word fit every category). Writes go through a temporary file and a move, so only damage from outside
     * leaves a partial entry.
     */
    public Optional<List<String>> load(Key key) {
        Path path = dir.resolve(key.fileName());
        if (!Files.isRegularFile(path)) return Optional.empty();
        String text;
        try {
            text = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Detector cache entry {} unreadable ({}) — retraining", path.getFileName(), e.toString());
            return Optional.empty();
        }
        var lines = text.lines().toList();
        if (lines.size() != key.detectorCount() || !text.endsWith("\n") || lines.contains("")) {
            log.warn("Detector cache entry {} incomplete ({} lines, expected {}) — retraining",
                    path.getFileName(), lines.size(), key.detectorCount());
            return Optional.empty();
        }
        return Optional.of(lines);
    }

    /** Best-effort: swallows write failures, cache is an optimization not a dependency. */
    public void save(Key key, List<String> detectors) {
        try {
            Files.createDirectories(dir);
            Path path = dir.resolve(key.fileName());
            Path tmp = dir.resolve(key.fileName() + ".tmp-" + Thread.currentThread().threadId());
            Files.write(tmp, detectors, StandardCharsets.UTF_8);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // read-only FS / disk full — just means the next warmup retrains too.
        }
    }
}
