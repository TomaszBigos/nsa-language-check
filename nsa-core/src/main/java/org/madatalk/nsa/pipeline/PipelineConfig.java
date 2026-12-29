package org.madatalk.nsa.pipeline;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Framework-free configuration of a classification pipeline: a fixed table of
 * keys with their production defaults, overridable one key at a time.
 *
 * <p>Keys are the ones documented for the services' {@code application.yml} without the
 * prefix ({@code foreign-dict.malagasy}, {@code nsa.seeds}, …), so a Spring, Camel, Kafka or
 * plain-Java host passes the same names it would put in a properties file. An unknown key or
 * a value of the wrong type fails immediately — a typo must not silently fall back to a
 * default. (The {@code @Value} defaults this replaced differed from production in three keys:
 * pl {@code nsa.markov}, mg {@code nsa.seeds} and {@code source}.)
 *
 * <p>The type of each key is the type of its default: {@link Boolean}, {@link Integer},
 * {@link Long}, {@link Double} or {@link String}.
 *
 * <p>Values are range-checked (review , item 7a): an {@link Integer} or {@link Double} key must
 * lie in its declared {@link Range}, or be non-negative when it has none (every numeric key of both
 * pipelines is a count, length, distance or ratio), and a {@link Double} must be finite —
 * {@code Double.parseDouble} accepts {@code "NaN"}, and NaN as a ratio threshold makes every
 * comparison false, so the gate it guards went silently inactive. {@link Long} keys (the seed) are free.
 */
public abstract class PipelineConfig<C extends PipelineConfig<C>> {

    /** Closed interval a numeric key must lie in. */
    public record Range(double min, double max) {
        /** A share of the document: {@code [0, 1]}. */
        public static final Range RATIO = new Range(0, 1);
        static final Range NON_NEGATIVE = atLeast(0);

        public static Range atLeast(double min) {
            return new Range(min, Double.POSITIVE_INFINITY);
        }

        boolean contains(double v) {
            return v >= min && v <= max;
        }

        @Override
        public String toString() {
            return max == Double.POSITIVE_INFINITY ? ">= " + format(min) : "[" + format(min) + ", " + format(max) + "]";
        }

        private static String format(double v) {
            return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
        }
    }

    private final Map<String, Object> values;
    private final Map<String, Range> ranges;

    protected PipelineConfig(Map<String, Object> defaults) {
        this(defaults, Map.of());
    }

    /** @param ranges tighter bounds for some numeric keys; every other one only has to be non-negative */
    protected PipelineConfig(Map<String, Object> defaults, Map<String, Range> ranges) {
        this.values = new LinkedHashMap<>(defaults);
        this.ranges = Map.copyOf(ranges);
        for (var key : ranges.keySet()) {
            Object d = defaults.get(key);
            if (!(d instanceof Integer || d instanceof Double)) {
                throw new IllegalArgumentException("Range for '" + key + "', which is not an Integer or Double key");
            }
        }
        defaults.forEach(this::check);
    }

    private void check(String key, Object value) {
        double v;
        if (value instanceof Integer i) {
            v = i;
        } else if (value instanceof Double d) {
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException(getClass().getSimpleName() + " key '" + key + "': " + d
                        + " is not a finite number");
            }
            v = d;
        } else {
            return;
        }
        Range range = ranges.getOrDefault(key, Range.NON_NEGATIVE);
        if (!range.contains(v)) {
            throw new IllegalArgumentException(getClass().getSimpleName() + " key '" + key + "': " + value
                    + " is outside " + range);
        }
    }

    @SuppressWarnings("unchecked")
    private C self() {
        return (C) this;
    }

    /** Overrides one key; the value is parsed to the type of the key's default. */
    public C set(String key, String value) {
        Object current = values.get(key);
        if (current == null) {
            throw new IllegalArgumentException("Unknown " + getClass().getSimpleName() + " key '" + key
                    + "'; known keys: " + values.keySet());
        }
        String v = value == null ? "" : value.trim();
        Object parsed;
        try {
            parsed = switch (current) {
                case Boolean b -> parseBoolean(v);
                case Integer i -> Integer.parseInt(v);
                case Long l -> Long.parseLong(v);
                case Double d -> Double.parseDouble(v);
                default -> v;
            };
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(getClass().getSimpleName() + " key '" + key + "': '" + value
                    + "' is not a " + current.getClass().getSimpleName(), e);
        }
        check(key, parsed);
        values.put(key, parsed);
        return self();
    }

    /** Overrides every key of the map ({@link #set(String, String)} per entry). */
    public C setAll(Map<String, String> properties) {
        properties.forEach(this::set);
        return self();
    }

    private static boolean parseBoolean(String v) {
        if (v.equalsIgnoreCase("true")) return true;
        if (v.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("not a boolean: " + v);
    }

    public boolean bool(String key) {
        return (Boolean) get(key);
    }

    public int integer(String key) {
        return (Integer) get(key);
    }

    public long longValue(String key) {
        return (Long) get(key);
    }

    public double decimal(String key) {
        return (Double) get(key);
    }

    public String string(String key) {
        return (String) get(key);
    }

    private Object get(String key) {
        Object v = values.get(key);
        if (v == null) {
            throw new IllegalArgumentException("Unknown " + getClass().getSimpleName() + " key '" + key + "'");
        }
        return v;
    }

    /** Every key with its effective value, in declaration order (for logging and tests). */
    public Map<String, Object> asMap() {
        return Collections.unmodifiableMap(values);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + values;
    }
}
