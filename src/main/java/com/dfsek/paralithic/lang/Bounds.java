package com.dfsek.paralithic.lang;


/**
 * Between what an expression stays in a box of places. It is never outside of it, but it may not get to the ends.
 *
 * @param nan whether it can also be no number at all, as 0 / 0
 */
public record Bounds(double low, double high, boolean nan) {
    /** Nothing is known. */
    public static final Bounds ANY = new Bounds(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, true);

    /** Above 0 everywhere: in a terrain, all of it is ground. */
    public boolean above() {
        return low > 0 && !nan;
    }

    /** Not above 0 anywhere: in a terrain, all of it is air. */
    public boolean below() {
        return high <= 0 && !nan;
    }
}
