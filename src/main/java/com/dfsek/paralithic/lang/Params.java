package com.dfsek.paralithic.lang;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import java.util.List;
import java.util.Map;


/**
 * The values of {@code param height = 40 in 0..100;}, to change them without compiling again. An expression that is compiled without this has
 * them as constants, which costs nothing. Safe from any thread; what other threads calculate meanwhile can have the old value.
 */
public final class Params {
    /** One of the values. Public because generated classes use it. */
    public static final class Param {
        public final String name;
        public final double initial, low, high;
        public double value;

        private Param(String name, double initial, double low, double high, double value) {
            this.name = name;
            this.initial = initial;
            this.value = value;
            this.low = low;
            this.high = high;
        }
    }

    /** Goes up when any of them changes: what was kept from before is not used again. Not volatile, since it is read for every block. */
    static int changes = 0;

    private final Map<String, Param> all = new Object2ObjectLinkedOpenHashMap<>();
    /** What the text does not decide, or null when they can change after it is compiled. */
    private final Map<String, Double> fixed;

    /** Values that can change at any time. */
    public Params() {
        this(null);
    }

    private Params(Map<String, Double> fixed) {
        this.fixed = fixed;
    }

    /**
     * Values that are constants of what is compiled, so they cost nothing, but have to be known before. For who compiles again to change one.
     *
     * @param values the ones that are not what the text says
     */
    public static Params fixed(Map<String, Double> values) {
        return new Params(Map.copyOf(values));
    }

    boolean fixed() {
        return fixed != null;
    }

    synchronized Param declare(String name, double initial, double low, double high) {
        Param known = all.get(name);
        if(known == null) all.put(name, known = new Param(name, initial, low, high, fixed == null ? initial : Math.max(low, Math.min(high, fixed.getOrDefault(name, initial)))));
        else if(known.initial != initial || known.low != low || known.high != high) {
            throw new IllegalArgumentException("'" + name + "' is a param somewhere else with another value or range. Give it another name, or the same ones");
        }
        return known;
    }

    /** Every param of what was compiled with this. */
    public synchronized List<Param> all() {
        return List.copyOf(all.values());
    }

    /**
     * @return the value it has now, which stays in its range
     *
     * @throws IllegalArgumentException if there is none with this name, or it is not a number
     */
    public synchronized double set(String name, double value) {
        if(fixed != null) throw new IllegalArgumentException("These params were decided before compiling");
        Param param = all.get(name);
        if(param == null) throw new IllegalArgumentException(Lowering.unknown("param", name, all.keySet()));
        if(!Double.isFinite(value)) throw new IllegalArgumentException(name + " has to be a number, and not " + value);
        param.value = Math.max(param.low, Math.min(param.high, value));
        synchronized(Params.class) {
            changes++;
        }
        return param.value;
    }

    /** Back to what the text says. */
    public synchronized void reset() {
        if(fixed != null) throw new IllegalArgumentException("These params were decided before compiling");
        for(Param param : all.values()) param.value = param.initial;
        synchronized(Params.class) {
            changes++;
        }
    }
}
