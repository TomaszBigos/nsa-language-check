package org.madatalk.nsa.pipeline;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Word verdicts remembered across documents: {@code classify()} is a pure function of (word, matcher, per-occurrence
 * flags), and in a stream of documents most distinct words have occurred before.
 * <p>Bounded by two generations instead of a true LRU: lookups read {@code current}, then {@code previous} (a hit
 * there is promoted); when {@code current} reaches half the capacity it becomes {@code previous}. So at most {@code
 * capacity} entries are held, recent ones survive a rotation, and no lookup takes a lock; a rotation racing a put can
 * at worst lose that entry. Capacity {@code <= 0} disables it.
 */
public final class VerdictCache<K, V> {

    private final int generation;
    private volatile ConcurrentHashMap<K, V> current;
    private volatile ConcurrentHashMap<K, V> previous;

    public VerdictCache(int capacity) {
        this.generation = Math.max(0, capacity / 2);
        this.current = new ConcurrentHashMap<>();
        this.previous = new ConcurrentHashMap<>();
    }

    public boolean enabled() {
        return generation > 0;
    }

    public V get(K key) {
        if (generation == 0) return null;
        V v = current.get(key);
        if (v != null) return v;
        v = pinned.get(key);
        if (v != null) return v;
        v = previous.get(key);
        if (v != null) put(key, v);
        return v;
    }

    /**
     * An entry that never rotates out (the start-up warm list, bounded by the list itself).
     */
    public void putPinned(K key, V value) {
        if (generation == 0) return;
        pinned.put(key, value);
    }

    public int pinnedSize() {
        return pinned.size();
    }

    private final ConcurrentHashMap<K, V> pinned = new ConcurrentHashMap<>();

    public void put(K key, V value) {
        if (generation == 0) return;
        var cur = current;
        cur.put(key, value);
        if (cur.size() >= generation) rotate(cur);
    }

    private synchronized void rotate(ConcurrentHashMap<K, V> full) {
        if (current != full) return;          // another thread already rotated
        previous = full;
        current = new ConcurrentHashMap<>();
    }

    /** Rotating entries held right now (both generations, not {@link #putPinned}; approximate under concurrent writes). */
    public int size() {
        return current.size() + previous.size();
    }
}
