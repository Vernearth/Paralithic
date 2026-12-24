package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import com.dfsek.paralithic.lang.Graph.Node;


/**
 * lowres(expression, blocks): the expression is only calculated at the corners of a grid, and in between it goes straight
 * from one to the other. The corners are kept, so a chunk asks for each one once. Public because generated classes use it.
 */
public final class LowRes {
    private static final int KEPT = 1 << 9;

    final Node node;
    final double step, up;
    /** It does not depend on y. */
    final boolean flat;
    private final int arguments;
    private final int[] axes;
    private final CompiledExpression expression;
    private final ThreadLocal<Kept> corners = ThreadLocal.withInitial(Kept::new);

    private static final class Kept {
        private final long[] key = new long[KEPT], x = new long[KEPT], y = new long[KEPT], z = new long[KEPT];
        private final double[] value = new double[KEPT];
        private final boolean[] used = new boolean[KEPT];
        private int changes = 0;
    }

    /** @param axes where x, y and z are in the arguments; -1 for y when there is none */
    LowRes(Node node, double step, double up, boolean flat, int arguments, int[] axes, Labels labels) {
        this.node = node;
        this.step = step;
        this.up = up;
        this.flat = flat;
        this.arguments = arguments;
        this.axes = axes;
        this.expression = Codegen.compile(node, arguments, -1, labels.piece("lowres"));
    }

    /** With {@link #shared}, all that makes it different from another one. */
    void shape(LongArrayList to) {
        to.add(Double.doubleToRawLongBits(step));
        to.add(Double.doubleToRawLongBits(up));
        to.add(flat ? 1 : 0);
        for(int axis : axes) to.add(axis);
    }

    int arguments() {
        return arguments;
    }

    int axis(int i) {
        return axes[i];
    }

    private volatile Ranges.Tape tape = null;

    Ranges.Tape tape() {
        Ranges.Tape known = tape;
        return known == null ? tape = new Ranges.Tape(node) : known;
    }

    Shared shared() {
        return expression.shared;
    }

    private double corner(Kept kept, Context context, long key, long x, long y, long z) {
        long h = (x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ y * 0x165667B19E3779F9L) * 0xBF58476D1CE4E5B9L;
        int at = (int) (h >>> 55);
        if(kept.used[at] && kept.x[at] == x && kept.z[at] == z && kept.y[at] == y && kept.key[at] == key) return kept.value[at];
        double[] args = new double[arguments];
        args[axes[0]] = x * step;
        if(axes[1] >= 0) args[axes[1]] = y * up;
        args[axes[2]] = z * step;
        double value = expression.evaluate(context, args);
        kept.x[at] = x;
        kept.y[at] = y;
        kept.z[at] = z;
        kept.key[at] = key;
        kept.value[at] = value;
        kept.used[at] = true;
        return value;
    }

    public double sample(Context context, double x, double y, double z) {
        Kept kept = corners.get();
        if(kept.changes != Params.changes) {
            java.util.Arrays.fill(kept.used, false);
            kept.changes = Params.changes;
        }
        long key = Lib.key(context);
        x /= step;
        z /= step;
        long ix = (long) Math.floor(x), iz = (long) Math.floor(z);
        double fx = x - ix, fz = z - iz;
        if(flat) return layer(kept, context, key, ix, 0, iz, fx, fz);
        y /= up;
        long iy = (long) Math.floor(y);
        double fy = y - iy, low = layer(kept, context, key, ix, iy, iz, fx, fz);
        return fy == 0 ? low : low + (layer(kept, context, key, ix, iy + 1, iz, fx, fz) - low) * fy;
    }

    private double layer(Kept kept, Context context, long key, long ix, long iy, long iz, double fx, double fz) {
        double a = corner(kept, context, key, ix, iy, iz);
        double near = fx == 0 ? a : a + (corner(kept, context, key, ix + 1, iy, iz) - a) * fx;
        if(fz == 0) return near;
        double b = corner(kept, context, key, ix, iy, iz + 1);
        double far = fx == 0 ? b : b + (corner(kept, context, key, ix + 1, iy, iz + 1) - b) * fx;
        return near + (far - near) * fz;
    }
}
