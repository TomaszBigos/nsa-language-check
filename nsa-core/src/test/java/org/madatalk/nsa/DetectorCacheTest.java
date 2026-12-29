package org.madatalk.nsa;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DetectorCacheTest {

    @Test
    void missOnEmptyDir(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var key = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                3000, 42L, "uniform", "abc123");
        assertTrue(cache.load(key).isEmpty());
    }

    @Test
    void saveThenLoadRoundTrips(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var key = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                3, 42L, "uniform", "abc123");
        var detectors = List.of("xkqz", "wrqp", "mnbv");

        cache.save(key, detectors);
        var loaded = cache.load(key);

        assertTrue(loaded.isPresent());
        assertEquals(detectors, loaded.get());
    }

    @Test
    void differentSelfSetHashIsDifferentEntry(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var keyA = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 42L, "uniform", "hashA");
        var keyB = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 42L, "uniform", "hashB");

        cache.save(keyA, List.of("aaa"));

        assertTrue(cache.load(keyA).isPresent());
        assertTrue(cache.load(keyB).isEmpty(),
                "a different self-set hash must never hit the other entry's cache file");
    }

    @Test
    void differentSeedIsDifferentEntry(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var key42 = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 42L, "uniform", "hash");
        var key43 = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 43L, "uniform", "hash");

        cache.save(key42, List.of("aaa"));

        assertTrue(cache.load(key43).isEmpty());
    }

    @Test
    void differentGeneratorSignatureIsDifferentEntry(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var keyUniform = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 42L, "uniform", "hash");
        var keyMarkov = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                1, 42L, "markov-o2-deadbeef", "hash");

        cache.save(keyUniform, List.of("aaa"));

        assertTrue(cache.load(keyMarkov).isEmpty());
    }

    @Test
    void categoryNameWithSpecialCharsIsSanitizedIntoAValidFileName(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var key = new DetectorCache.Key("malagasy", "claude", "greetings+astronomy",
                "r-contiguous (r=3)", 1, 42L, "uniform", "hash");

        // Must not throw (illegal filename characters like '(' ')' ' ' '+' are sanitized).
        cache.save(key, List.of("aaa"));
        assertTrue(cache.load(key).isPresent());
    }

    @Test
    void hashIsOrderIndependent() {
        var h1 = DetectorCache.hash(List.of("zebu", "akoho", "vorona"));
        var h2 = DetectorCache.hash(List.of("vorona", "zebu", "akoho"));
        assertEquals(h1, h2);
    }

    @Test
    void hashDiffersOnDifferentContent() {
        var h1 = DetectorCache.hash(List.of("zebu", "akoho"));
        var h2 = DetectorCache.hash(List.of("zebu", "akoho", "vorona"));
        assertNotEquals(h1, h2);
    }

    @Test
    void saveOverwritesExistingEntry(@TempDir Path dir) {
        var cache = new DetectorCache(dir);
        var key = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                3, 42L, "uniform", "hash");

        cache.save(key, List.of("old1", "old2"));
        cache.save(key, List.of("new1", "new2", "new3"));

        assertEquals(List.of("new1", "new2", "new3"), cache.load(key).orElseThrow());
    }

    @Test
    void writeFailureDoesNotThrow_dirIsAFile(@TempDir Path dir) throws Exception {
        // Point the cache at a path where a plain FILE already occupies the
        // "directory" slot — createDirectories() must fail, and save() must
        // swallow that (best-effort optimization, never a correctness dependency).
        Path blocker = dir.resolve("not-a-dir");
        java.nio.file.Files.writeString(blocker, "occupied");
        var cache = new DetectorCache(blocker.resolve("nested"));
        var key = new DetectorCache.Key("polish", "claude", "animals", "hamming(4,6)",
                3000, 42L, "uniform", "hash");

        assertDoesNotThrow(() -> cache.save(key, List.of("aaa")));
    }

    // only a COMPLETE set is a hit — an empty or cut file used to load as it was,
    // and with 0 detectors every word fits every category.

    private static DetectorCache.Key keyFor(int detectorCount) {
        return new DetectorCache.Key("malagasy", "merged", "animals", "hamming(4,6)",
                detectorCount, 42L, "uniform", "hash");
    }

    @Test
    void emptyFileIsAMiss(@TempDir Path dir) throws Exception {
        var key = keyFor(3);
        java.nio.file.Files.writeString(dir.resolve(key.fileName()), "");
        assertTrue(new DetectorCache(dir).load(key).isEmpty());
    }

    @Test
    void fewerLinesThanTheKeyCountIsAMiss(@TempDir Path dir) throws Exception {
        var cache = new DetectorCache(dir);
        var key = keyFor(3);
        cache.save(key, List.of("xkqz", "wrqp", "mnbv"));
        var file = dir.resolve(key.fileName());
        java.nio.file.Files.writeString(file, "xkqz\nwrqp\n");                 // cut at a line boundary
        assertTrue(cache.load(key).isEmpty());
        java.nio.file.Files.writeString(file, "xkqz\nwrqp\nmnbv\nextra\n");    // more than the key says
        assertTrue(cache.load(key).isEmpty());
    }

    @Test
    void unterminatedLastLineIsAMiss(@TempDir Path dir) throws Exception {
        var key = keyFor(3);
        java.nio.file.Files.writeString(dir.resolve(key.fileName()), "xkqz\nwrqp\nmn");   // cut inside a line
        assertTrue(new DetectorCache(dir).load(key).isEmpty());
    }

    @Test
    void emptyLineIsAMiss(@TempDir Path dir) throws Exception {
        var key = keyFor(3);
        java.nio.file.Files.writeString(dir.resolve(key.fileName()), "xkqz\n\nmnbv\n");
        assertTrue(new DetectorCache(dir).load(key).isEmpty());
    }

    @Test
    void crlfEntryIsAHit(@TempDir Path dir) throws Exception {
        // Files.write ends lines with the platform separator — entries written on Windows are CRLF.
        var key = keyFor(3);
        java.nio.file.Files.writeString(dir.resolve(key.fileName()), "xkqz\r\nwrqp\r\nmnbv\r\n");
        assertEquals(List.of("xkqz", "wrqp", "mnbv"), new DetectorCache(dir).load(key).orElseThrow());
    }
}
