package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.KeyedContext;


/**
 * What compiled expressions call: noises, random numbers, cells and tables. Public because generated classes use it. The
 * methods with a seed give the same for the same seed and place, on any computer.
 */
public final class Lib {
    static final int TABLE_LOOKUP = 0, TABLE_CURVE = 1, TABLE_SPLINE = 2, TABLE_STEPS = 3, TABLE_BAKED = 4;
    /** Added to one of the others: how steep it is there. */
    static final int TABLE_SLOPE = 10;

    private Lib() {
    }

    /** The seed of the world, or 0 where there is none. */
    public static long key(Context context) {
        return context instanceof KeyedContext keyed ? keyed.key() : 0;
    }

    // ------------------------------------------------------------------ random numbers

    private static long mix(long h) {
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static long hash(long seed, long x, long y, long z) {
        return mix(mix(mix(seed + 0x9E3779B97F4A7C15L * x) + 0xC2B2AE3D27D4EB4FL * y) + 0x165667B19E3779F9L * z);
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    private static long bits(double v) {
        long whole = (long) v;
        // Whole numbers, which most places are, without the cost of the bits of a double.
        return whole == v ? whole : Double.doubleToRawLongBits(v);
    }

    /** From 0 to 1, always the same for the same number. */
    public static double hash(double a) {
        return unit(hash(0, bits(a), 0, 0));
    }

    public static double hash(double a, double b) {
        return unit(hash(0, bits(a), bits(b), 0));
    }

    public static double hash(double a, double b, double c) {
        return unit(hash(0, bits(a), bits(b), bits(c)));
    }

    public static double random(long seed, double a) {
        return unit(hash(seed, bits(a), 0, 1));
    }

    public static double random(long seed, double a, double b) {
        return unit(hash(seed, bits(a), bits(b), 2));
    }

    public static double random(long seed, double a, double b, double c) {
        return unit(hash(seed + 3, bits(a), bits(b), bits(c)));
    }

    // ------------------------------------------------------------------ gradient noise

    private static long floor(double v) {
        long i = (long) v;
        return v < i ? i - 1 : i;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    /** Sixteen directions around the circle, all of the same length. */
    private static final double[] GRADIENT_X = new double[16], GRADIENT_Z = new double[16];

    static {
        for(int i = 0; i < 16; i++) {
            GRADIENT_X[i] = StrictMath.cos((i + 0.5) * Math.PI / 8);
            GRADIENT_Z[i] = StrictMath.sin((i + 0.5) * Math.PI / 8);
        }
    }

    private static int corner(long seed, long x, long z) {
        long h = (seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL) * 0xBF58476D1CE4E5B9L;
        return (int) ((h ^ h >>> 32) * 0x94D049BB133111EBL >>> 60);
    }

    private static double gradient(long seed, long ix, long iz, double fx, double fz) {
        int g = corner(seed, ix, iz);
        return GRADIENT_X[g] * fx + GRADIENT_Z[g] * fz;
    }

    /** Smooth noise from about -1 to 1, with bumps about 1 wide. */
    public static double noise(long seed, double x, double z) {
        long ix = floor(x), iz = floor(z);
        double fx = x - ix, fz = z - iz, u = fade(fx), v = fade(fz);
        double a = gradient(seed, ix, iz, fx, fz), b = gradient(seed, ix + 1, iz, fx - 1, fz);
        double c = gradient(seed, ix, iz + 1, fx, fz - 1), d = gradient(seed, ix + 1, iz + 1, fx - 1, fz - 1);
        double near = a + (b - a) * u, far = c + (d - c) * u;
        return (near + (far - near) * v) * 1.4142135623730951;
    }

    private static double gradient(long seed, long ix, long iy, long iz, double x, double y, double z) {
        long h = (seed ^ ix * 0x9E3779B97F4A7C15L ^ iy * 0x165667B19E3779F9L ^ iz * 0xC2B2AE3D27D4EB4FL) * 0xBF58476D1CE4E5B9L;
        int g = (int) ((h ^ h >>> 32) * 0x94D049BB133111EBL >>> 60);
        double u = g < 8 ? x : y, v = g < 4 ? y : g == 12 || g == 14 ? x : z;
        return ((g & 1) == 0 ? u : -u) + ((g & 2) == 0 ? v : -v);
    }

    public static double noise(long seed, double x, double y, double z) {
        long ix = floor(x), iy = floor(y), iz = floor(z);
        double fx = x - ix, fy = y - iy, fz = z - iz, u = fade(fx), v = fade(fy), w = fade(fz);
        double a = gradient(seed, ix, iy, iz, fx, fy, fz), b = gradient(seed, ix + 1, iy, iz, fx - 1, fy, fz);
        double c = gradient(seed, ix, iy + 1, iz, fx, fy - 1, fz), d = gradient(seed, ix + 1, iy + 1, iz, fx - 1, fy - 1, fz);
        double e = gradient(seed, ix, iy, iz + 1, fx, fy, fz - 1), f = gradient(seed, ix + 1, iy, iz + 1, fx - 1, fy, fz - 1);
        double g = gradient(seed, ix, iy + 1, iz + 1, fx, fy - 1, fz - 1), h = gradient(seed, ix + 1, iy + 1, iz + 1, fx - 1, fy - 1, fz - 1);
        double low = a + (b - a) * u, high = c + (d - c) * u, low2 = e + (f - e) * u, high2 = g + (h - g) * u;
        double front = low + (high - low) * v, back = low2 + (high2 - low2) * v;
        return front + (back - front) * w;
    }

    private static final int MOST_OCTAVES = 16;

    static int octaves(double v) {
        return (int) Math.max(1, Math.min(MOST_OCTAVES, v));
    }

    /** Noise on noise, each twice as small and half as strong; from about -1 to 1. */
    public static double fbm(long seed, double x, double z, double octaves) {
        double sum = 0, strength = 1, total = 0;
        for(int i = 0, n = octaves(octaves); i < n; i++) {
            sum += noise(seed + i * 7919L, x, z) * strength;
            total += strength;
            strength *= 0.5;
            x = x * 2 + 17.3;
            z = z * 2 - 9.1;
        }
        return sum / total;
    }

    public static double fbm(long seed, double x, double y, double z, double octaves) {
        double sum = 0, strength = 1, total = 0;
        for(int i = 0, n = octaves(octaves); i < n; i++) {
            sum += noise(seed + i * 7919L, x, y, z) * strength;
            total += strength;
            strength *= 0.5;
            x = x * 2 + 17.3;
            y = y * 2 + 4.7;
            z = z * 2 - 9.1;
        }
        return sum / total;
    }

    /** Sharp crests with smooth valleys, from 0 to 1: each octave is stronger on the crests of the one before. */
    public static double ridged(long seed, double x, double z, double octaves) {
        double sum = 0, strength = 1, total = 0, before = 1;
        for(int i = 0, n = octaves(octaves); i < n; i++) {
            double v = 1 - Math.abs(noise(seed + i * 7919L, x, z));
            v *= v;
            sum += v * strength * before;
            total += strength;
            before = v;
            strength *= 0.5;
            x = x * 2 + 17.3;
            z = z * 2 - 9.1;
        }
        return sum / total;
    }

    /** Round hills that meet in creases, from 0 to 1. */
    public static double billow(long seed, double x, double z, double octaves) {
        double sum = 0, strength = 1, total = 0;
        for(int i = 0, n = octaves(octaves); i < n; i++) {
            sum += Math.abs(noise(seed + i * 7919L, x, z)) * strength;
            total += strength;
            strength *= 0.5;
            x = x * 2 + 17.3;
            z = z * 2 - 9.1;
        }
        return sum / total;
    }

    /**
     * Gullies that run down a slope, about -1 to 1: add it to a height, more where it is steep. (gx, gz) is the slope of
     * that height. After the erosion noise of Clay John and Felix Westin: a real erosion needs the whole map, this one is a
     * formula.
     */
    public static double erosion(long seed, double x, double z, double gx, double gz, double octaves) {
        double sum = 0, strength = 0.5, total = 0;
        // Along the height, not down it: the stripes go across this direction.
        double dx = gz, dz = -gx, hx = 0, hz = 0;
        for(int i = 0, n = octaves(octaves); i < n; i++) {
            double px = x, pz = z, ox = dx + hz, oz = dz - hx;
            long ix = floor(px), iz = floor(pz);
            double fx = px - ix, fz = pz - iz, value = 0, sx = 0, sz = 0, weight = 0;
            for(int cx = -1; cx <= 2; cx++) for(int cz = -1; cz <= 2; cz++) {
                long h = hash(seed + i, ix - cx, iz - cz, 5);
                double rx = fx + cx - unit(h) * 0.5, rz = fz + cz - unit(mix(h)) * 0.5;
                double w = Math.exp(-(rx * rx + rz * rz) * 2);
                double phase = (rx * ox + rz * oz) * 2 * Math.PI;
                double sin = -Math.sin(phase);
                value += Math.cos(phase) * w;
                sx += sin * (rx + ox) * w;
                sz += sin * (rz + oz) * w;
                weight += w;
            }
            value /= weight;
            sum += value * strength;
            total += strength;
            hx += sx / weight * strength;
            hz += sz / weight * strength;
            strength *= 0.5;
            x *= 2;
            z *= 2;
        }
        return sum / total;
    }

    // ------------------------------------------------------------------ slopes of the noises

    /** Each side of a slope is asked for by itself, one after the other at the same place: this has the last ones of each thread. */
    private static final class Slopes {
        private static final int KEPT = 32;
        private final int[] kind = new int[KEPT];
        private final long[] seed = new long[KEPT];
        private final double[] x = new double[KEPT], y = new double[KEPT], z = new double[KEPT], dx = new double[KEPT], dy = new double[KEPT], dz = new double[KEPT];
        /** What a noise just found: its value and its slopes. */
        private double value, toX, toY, toZ;
    }

    private static final ThreadLocal<Slopes> SLOPES = ThreadLocal.withInitial(Slopes::new);
    private static final int NOISE = 1, FBM = 2, RIDGED = 3, BILLOW = 4;

    private static double steepness(double t) {
        double back = t - 1;
        return 30 * t * t * back * back;
    }

    private static void slope(Slopes out, long seed, double x, double z) {
        long ix = floor(x), iz = floor(z);
        double fx = x - ix, fz = z - iz, u = fade(fx), v = fade(fz), du = steepness(fx), dv = steepness(fz);
        int ga = corner(seed, ix, iz), gb = corner(seed, ix + 1, iz), gc = corner(seed, ix, iz + 1), gd = corner(seed, ix + 1, iz + 1);
        double a = GRADIENT_X[ga] * fx + GRADIENT_Z[ga] * fz, b = GRADIENT_X[gb] * (fx - 1) + GRADIENT_Z[gb] * fz;
        double c = GRADIENT_X[gc] * fx + GRADIENT_Z[gc] * (fz - 1), d = GRADIENT_X[gd] * (fx - 1) + GRADIENT_Z[gd] * (fz - 1);
        double near = a + (b - a) * u, far = c + (d - c) * u;
        double nearX = GRADIENT_X[ga] + (GRADIENT_X[gb] - GRADIENT_X[ga]) * u + (b - a) * du, farX = GRADIENT_X[gc] + (GRADIENT_X[gd] - GRADIENT_X[gc]) * u + (d - c) * du;
        double nearZ = GRADIENT_Z[ga] + (GRADIENT_Z[gb] - GRADIENT_Z[ga]) * u, farZ = GRADIENT_Z[gc] + (GRADIENT_Z[gd] - GRADIENT_Z[gc]) * u;
        out.value = (near + (far - near) * v) * 1.4142135623730951;
        out.toX = (nearX + (farX - nearX) * v) * 1.4142135623730951;
        out.toZ = (nearZ + (farZ - nearZ) * v + (far - near) * dv) * 1.4142135623730951;
    }

    private static void slope(Slopes out, long seed, double x, double y, double z) {
        long ix = floor(x), iy = floor(y), iz = floor(z);
        double fx = x - ix, fy = y - iy, fz = z - iz, u = fade(fx), v = fade(fy), w = fade(fz), du = steepness(fx), dv = steepness(fy), dw = steepness(fz);
        double value = 0, toX = 0, toY = 0, toZ = 0;
        for(int i = 0; i < 8; i++) {
            int cx = i & 1, cy = i >> 1 & 1, cz = i >> 2;
            long h = (seed ^ (ix + cx) * 0x9E3779B97F4A7C15L ^ (iy + cy) * 0x165667B19E3779F9L ^ (iz + cz) * 0xC2B2AE3D27D4EB4FL) * 0xBF58476D1CE4E5B9L;
            int g = (int) ((h ^ h >>> 32) * 0x94D049BB133111EBL >>> 60);
            double one = (g & 1) == 0 ? 1 : -1, two = (g & 2) == 0 ? 1 : -1, gx = 0, gy = 0, gz = 0;
            if(g < 8) gx += one;
            else gy += one;
            if(g < 4) gy += two;
            else if(g == 12 || g == 14) gx += two;
            else gz += two;
            double at = gx * (fx - cx) + gy * (fy - cy) + gz * (fz - cz);
            double wx = cx == 0 ? 1 - u : u, wy = cy == 0 ? 1 - v : v, wz = cz == 0 ? 1 - w : w;
            value += wx * wy * wz * at;
            toX += wy * wz * (wx * gx + (cx == 0 ? -du : du) * at);
            toY += wx * wz * (wy * gy + (cy == 0 ? -dv : dv) * at);
            toZ += wx * wy * (wz * gz + (cz == 0 ? -dw : dw) * at);
        }
        out.value = value;
        out.toX = toX;
        out.toY = toY;
        out.toZ = toZ;
    }

    private static double slope(int axis, int kind, boolean flat, long seed, double x, double y, double z, double octaves) {
        Slopes slopes = SLOPES.get();
        int n = kind == NOISE ? 1 : octaves(octaves), id = (kind * 2 + (flat ? 1 : 0)) * 32 + n;
        long h = (Double.doubleToRawLongBits(x) * 31 + Double.doubleToRawLongBits(z)) * 31 + Double.doubleToRawLongBits(y) + seed * 7 + id;
        int at = (int) (h * 0x9E3779B97F4A7C15L >>> 59);
        if(slopes.kind[at] != id || slopes.seed[at] != seed || slopes.x[at] != x || slopes.y[at] != y || slopes.z[at] != z) {
            double toX = 0, toY = 0, toZ = 0, strength = 1, total = 0, size = 1, px = x, py = y, pz = z, before = 1, bx = 0, by = 0, bz = 0;
            for(int i = 0; i < n; i++) {
                if(flat) slope(slopes, seed + i * 7919L, px, pz);
                else slope(slopes, seed + i * 7919L, px, py, pz);
                double sx = slopes.toX * size, sy = flat ? 0 : slopes.toY * size, sz = slopes.toZ * size;
                if(kind == BILLOW) {
                    double sign = slopes.value < 0 ? -1 : 1;
                    sx *= sign;
                    sz *= sign;
                } else if(kind == RIDGED) {
                    // The square of 1 - |n|, times the one of the octave before.
                    double v = 1 - Math.abs(slopes.value), sign = (slopes.value < 0 ? 2 : -2) * v, own = v * v, ownX = sx * sign, ownZ = sz * sign;
                    sx = ownX * before + own * bx;
                    sz = ownZ * before + own * bz;
                    before = own;
                    bx = ownX;
                    bz = ownZ;
                }
                toX += sx * strength;
                toY += sy * strength;
                toZ += sz * strength;
                total += strength;
                strength *= 0.5;
                size *= 2;
                px = px * 2 + 17.3;
                py = py * 2 + 4.7;
                pz = pz * 2 - 9.1;
            }
            slopes.kind[at] = id;
            slopes.seed[at] = seed;
            slopes.x[at] = x;
            slopes.y[at] = y;
            slopes.z[at] = z;
            slopes.dx[at] = toX / total;
            slopes.dy[at] = toY / total;
            slopes.dz[at] = toZ / total;
        }
        return axis == X ? slopes.dx[at] : axis == Z ? slopes.dz[at] : slopes.dy[at];
    }

    public static double noiseX(long seed, double x, double z) {
        long ix = floor(x), iz = floor(z);
        double fx = x - ix, fz = z - iz, u = fade(fx), v = fade(fz), du = steepness(fx);
        int a = corner(seed, ix, iz), b = corner(seed, ix + 1, iz), c = corner(seed, ix, iz + 1), d = corner(seed, ix + 1, iz + 1);
        double near = GRADIENT_X[a] + (GRADIENT_X[b] - GRADIENT_X[a]) * u + (GRADIENT_X[b] * (fx - 1) + GRADIENT_Z[b] * fz - GRADIENT_X[a] * fx - GRADIENT_Z[a] * fz) * du;
        double far = GRADIENT_X[c] + (GRADIENT_X[d] - GRADIENT_X[c]) * u + (GRADIENT_X[d] * (fx - 1) + GRADIENT_Z[d] * (fz - 1) - GRADIENT_X[c] * fx - GRADIENT_Z[c] * (fz - 1)) * du;
        return (near + (far - near) * v) * 1.4142135623730951;
    }

    public static double noiseZ(long seed, double x, double z) {
        long ix = floor(x), iz = floor(z);
        double fx = x - ix, fz = z - iz, u = fade(fx), v = fade(fz), dv = steepness(fz);
        int a = corner(seed, ix, iz), b = corner(seed, ix + 1, iz), c = corner(seed, ix, iz + 1), d = corner(seed, ix + 1, iz + 1);
        double left = GRADIENT_Z[a] + (GRADIENT_Z[c] - GRADIENT_Z[a]) * v + (GRADIENT_X[c] * fx + GRADIENT_Z[c] * (fz - 1) - GRADIENT_X[a] * fx - GRADIENT_Z[a] * fz) * dv;
        double right = GRADIENT_Z[b] + (GRADIENT_Z[d] - GRADIENT_Z[b]) * v + (GRADIENT_X[d] * (fx - 1) + GRADIENT_Z[d] * (fz - 1) - GRADIENT_X[b] * (fx - 1) - GRADIENT_Z[b] * fz) * dv;
        return (left + (right - left) * u) * 1.4142135623730951;
    }

    public static double noiseX(long seed, double x, double y, double z) {
        return slope(X, NOISE, false, seed, x, y, z, 1);
    }

    public static double noiseY(long seed, double x, double y, double z) {
        return slope(2, NOISE, false, seed, x, y, z, 1);
    }

    public static double noiseZ(long seed, double x, double y, double z) {
        return slope(Z, NOISE, false, seed, x, y, z, 1);
    }

    public static double fbmX(long seed, double x, double z, double octaves) {
        return slope(X, FBM, true, seed, x, 0, z, octaves);
    }

    public static double fbmZ(long seed, double x, double z, double octaves) {
        return slope(Z, FBM, true, seed, x, 0, z, octaves);
    }

    public static double fbmX(long seed, double x, double y, double z, double octaves) {
        return slope(X, FBM, false, seed, x, y, z, octaves);
    }

    public static double fbmY(long seed, double x, double y, double z, double octaves) {
        return slope(2, FBM, false, seed, x, y, z, octaves);
    }

    public static double fbmZ(long seed, double x, double y, double z, double octaves) {
        return slope(Z, FBM, false, seed, x, y, z, octaves);
    }

    public static double ridgedX(long seed, double x, double z, double octaves) {
        return slope(X, RIDGED, true, seed, x, 0, z, octaves);
    }

    public static double ridgedZ(long seed, double x, double z, double octaves) {
        return slope(Z, RIDGED, true, seed, x, 0, z, octaves);
    }

    public static double billowX(long seed, double x, double z, double octaves) {
        return slope(X, BILLOW, true, seed, x, 0, z, octaves);
    }

    public static double billowZ(long seed, double x, double z, double octaves) {
        return slope(Z, BILLOW, true, seed, x, 0, z, octaves);
    }

    // ------------------------------------------------------------------ cells

    /** The last search of each thread: the distance, the edge and the number of a cell are asked for at the same place. */
    private static final ThreadLocal<Cells> CELL = ThreadLocal.withInitial(Cells::new);

    /** Cells are mostly much wider than a block: the points around them are drawn once, and not for each place inside of them. */
    private static final class Cells {
        private static final int BITS = 8;
        private final double[] last = new double[9];
        private final Around[] around = new Around[1 << BITS];
        private final Borders[] borders = new Borders[1 << BITS];

        private Cells() {
            last[X] = Double.NaN;
        }

        private static int place(long seed, long x, long z) {
            return (int) ((seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL) * 0xBF58476D1CE4E5B9L >>> 64 - BITS);
        }

        private Around around(long seed, long ix, long iz, double jitter) {
            int at = place(seed, ix, iz);
            Around known = around[at];
            if(known != null && known.ix == ix && known.iz == iz && known.seed == seed && known.jitter == jitter) return known;
            return around[at] = new Around(seed, ix, iz, jitter);
        }

        private Borders borders(long seed, double px, double pz, double jitter) {
            int at = place(seed, floor(px), floor(pz));
            Borders known = borders[at];
            if(known != null && known.px == px && known.pz == pz && known.seed == seed && known.jitter == jitter) return known;
            return borders[at] = new Borders(seed, px, pz, jitter);
        }
    }

    /** The points of a square and of the 8 next to it. */
    private static final class Around {
        private final long seed, ix, iz;
        private final double jitter;
        private final long[] number = new long[9];
        private final double[] x = new double[9], z = new double[9];

        private Around(long seed, long ix, long iz, double jitter) {
            this.seed = seed;
            this.ix = ix;
            this.iz = iz;
            this.jitter = jitter;
            int i = 0;
            for(long cx = ix - 1; cx <= ix + 1; cx++) for(long cz = iz - 1; cz <= iz + 1; cz++, i++) {
                long h = number[i] = hash(seed, cx, cz, 11);
                x[i] = cx + 0.5 + (unit(h) - 0.5) * jitter;
                z[i] = cz + 0.5 + (unit(mix(h)) - 0.5) * jitter;
            }
        }
    }

    /** The lines between a point and those around it. */
    private static final class Borders {
        private final long seed;
        private final double px, pz, jitter;
        private final double[] middleX = new double[24], middleZ = new double[24], toX = new double[24], toZ = new double[24], length = new double[24];
        private int count;

        private Borders(long seed, double px, double pz, double jitter) {
            this.seed = seed;
            this.px = px;
            this.pz = pz;
            this.jitter = jitter;
            long ix = floor(px), iz = floor(pz);
            for(long cx = ix - 2; cx <= ix + 2; cx++) for(long cz = iz - 2; cz <= iz + 2; cz++) {
                if(cx == ix && cz == iz) continue;
                long h = hash(seed, cx, cz, 11);
                double qx = cx + 0.5 + (unit(h) - 0.5) * jitter, qz = cz + 0.5 + (unit(mix(h)) - 0.5) * jitter;
                double nx = qx - px, nz = qz - pz, far = Math.sqrt(nx * nx + nz * nz);
                if(far < 1e-9) continue;
                middleX[count] = (px + qx) / 2;
                middleZ[count] = (pz + qz) / 2;
                toX[count] = nx;
                toZ[count] = nz;
                length[count++] = far;
            }
        }
    }

    private static final int X = 0, Z = 1, SEED = 2, JITTER = 3, FIRST = 4, SECOND = 5, POINT_X = 6, POINT_Z = 7, VALUE = 8;

    private static double[] cell(long seed, double x, double z, double jitter) {
        return cell(CELL.get(), seed, x, z, jitter);
    }

    private static double[] cell(Cells cells, long seed, double x, double z, double jitter) {
        double[] c = cells.last;
        double s = Double.longBitsToDouble(seed);
        if(c[X] == x && c[Z] == z && Double.doubleToRawLongBits(c[SEED]) == Double.doubleToRawLongBits(s) && c[JITTER] == jitter) return c;
        Around around = cells.around(seed, floor(x), floor(z), jitter);
        long best = 0;
        double first = Double.MAX_VALUE, second = Double.MAX_VALUE, bx = 0, bz = 0;
        for(int i = 0; i < 9; i++) {
            double px = around.x[i], pz = around.z[i];
            double d = (px - x) * (px - x) + (pz - z) * (pz - z);
            if(d < first) {
                second = first;
                first = d;
                bx = px;
                bz = pz;
                best = around.number[i];
            } else if(d < second) second = d;
        }
        c[X] = x;
        c[Z] = z;
        c[SEED] = s;
        c[JITTER] = jitter;
        c[FIRST] = Math.sqrt(first);
        c[SECOND] = Math.sqrt(second);
        c[POINT_X] = bx;
        c[POINT_Z] = bz;
        c[VALUE] = unit(mix(best + 1));
        return c;
    }

    /** Distance to the closest point; there is one in each square of 1, jitter 0 is a grid and 1 anywhere in the square. */
    public static double cellDistance(long seed, double x, double z, double jitter) {
        return cell(seed, x, z, jitter)[FIRST];
    }

    public static double cellSecond(long seed, double x, double z, double jitter) {
        return cell(seed, x, z, jitter)[SECOND];
    }

    /** A number from 0 to 1 for each cell. */
    public static double cellValue(long seed, double x, double z, double jitter) {
        return cell(seed, x, z, jitter)[VALUE];
    }

    public static double cellX(long seed, double x, double z, double jitter) {
        return cell(seed, x, z, jitter)[POINT_X];
    }

    public static double cellZ(long seed, double x, double z, double jitter) {
        return cell(seed, x, z, jitter)[POINT_Z];
    }

    /** The distance to the border with the next cell, which is as wide everywhere. */
    public static double cellEdge(long seed, double x, double z, double jitter) {
        Cells cells = CELL.get();
        double[] c = cell(cells, seed, x, z, jitter);
        Borders lines = cells.borders(seed, c[POINT_X], c[POINT_Z], jitter);
        double edge = Double.MAX_VALUE;
        for(int i = 0; i < lines.count; i++) {
            edge = Math.min(edge, ((lines.middleX[i] - x) * lines.toX[i] + (lines.middleZ[i] - z) * lines.toZ[i]) / lines.length[i]);
        }
        return edge;
    }

    /** Distance to the closest of the points in cubes of 1. */
    public static double cellDistance3(long seed, double x, double y, double z, double jitter) {
        long ix = floor(x), iy = floor(y), iz = floor(z);
        double first = Double.MAX_VALUE;
        for(long cx = ix - 1; cx <= ix + 1; cx++) for(long cy = iy - 1; cy <= iy + 1; cy++) for(long cz = iz - 1; cz <= iz + 1; cz++) {
            long h = hash(seed + cy * 31, cx, cy, cz), h2 = mix(h);
            double px = cx + 0.5 + (unit(h) - 0.5) * jitter - x, py = cy + 0.5 + (unit(h2) - 0.5) * jitter - y, pz = cz + 0.5 + (unit(mix(h2)) - 0.5) * jitter - z;
            first = Math.min(first, px * px + py * py + pz * pz);
        }
        return Math.sqrt(first);
    }

    // ------------------------------------------------------------------ tables

    /** Points of a curve, ready to read: how many, the places, the values, and the slopes for a spline. */
    static double[] curve(double[] at, double[] values, boolean smooth) {
        int n = at.length;
        double[] out = new double[1 + n * 3];
        out[0] = n;
        System.arraycopy(at, 0, out, 1, n);
        System.arraycopy(values, 0, out, 1 + n, n);
        if(smooth && n > 1) {
            // Fritsch-Carlson: it goes through every point and never above or below its neighbours in between.
            double[] secant = new double[n - 1], slope = new double[n];
            for(int i = 0; i < n - 1; i++) secant[i] = (values[i + 1] - values[i]) / (at[i + 1] - at[i]);
            slope[0] = secant[0];
            slope[n - 1] = secant[n - 2];
            for(int i = 1; i < n - 1; i++) slope[i] = secant[i - 1] * secant[i] <= 0 ? 0 : (secant[i - 1] + secant[i]) / 2;
            for(int i = 0; i < n - 1; i++) {
                if(secant[i] == 0) {
                    slope[i] = slope[i + 1] = 0;
                    continue;
                }
                double a = slope[i] / secant[i], b = slope[i + 1] / secant[i], sum = a * a + b * b;
                if(sum > 9) {
                    double t = 3 / Math.sqrt(sum);
                    slope[i] = t * a * secant[i];
                    slope[i + 1] = t * b * secant[i];
                }
            }
            System.arraycopy(slope, 0, out, 1 + n * 2, n);
        }
        return out;
    }

    /** Where the values of a table start in it. */
    static int tableValues(int mode, double[] table) {
        return mode == TABLE_LOOKUP ? 0 : mode == TABLE_BAKED ? 2 : 1 + (int) table[0];
    }

    static int tableSize(int mode, double[] table) {
        return mode == TABLE_LOOKUP ? table.length : mode == TABLE_BAKED ? table.length - 2 : (int) table[0];
    }

    /** Where in the table each of its values is. */
    static double tablePlace(int mode, double[] table, int index) {
        return mode == TABLE_LOOKUP ? index : mode == TABLE_BAKED ? table[0] + (table[1] - table[0]) * index / (table.length - 3) : table[1 + index];
    }

    /** The table of the slopes: the same one, with the least and the most they can be at the end. */
    static double[] slope(int mode, double[] table) {
        double most = 0;
        int from = tableValues(mode, table);
        for(int i = 1; i < tableSize(mode, table); i++) {
            double steep = Math.abs((table[from + i] - table[from + i - 1]) / (tablePlace(mode, table, i) - tablePlace(mode, table, i - 1)));
            if(mode == TABLE_SPLINE) steep = steep * 1.5 + Math.abs(table[1 + (int) table[0] * 2 + i]) + Math.abs(table[(int) table[0] * 2 + i]);
            most = Math.max(most, steep);
        }
        double[] out = java.util.Arrays.copyOf(table, table.length + 2);
        out[table.length] = -most;
        out[table.length + 1] = most;
        return out;
    }

    private static double steep(int mode, double[] table, double t) {
        if(mode == TABLE_BAKED) {
            int last = table.length - 5;
            double each = (table[1] - table[0]) / last, s = (t - table[0]) / each;
            if(!(s >= 0) || s >= last) return 0;
            int at = (int) s;
            return (table[3 + at] - table[2 + at]) / each;
        }
        int n = (int) table[0], low = 0, high = n - 1;
        if(!(t > table[1]) || t >= table[n]) return 0;
        while(high - low > 1) {
            int middle = low + high >>> 1;
            if(table[1 + middle] <= t) low = middle;
            else high = middle;
        }
        double width = table[2 + low] - table[1 + low], steep = (table[2 + n + low] - table[1 + n + low]) / width;
        if(mode == TABLE_CURVE) return steep;
        double s = (t - table[1 + low]) / width;
        return 6 * s * (1 - s) * steep + (3 * s * s - 4 * s + 1) * table[1 + n * 2 + low] + (3 * s * s - 2 * s) * table[2 + n * 2 + low];
    }

    public static double table(int mode, double[] table, double t) {
        if(mode >= TABLE_SLOPE) return steep(mode - TABLE_SLOPE, table, t);
        if(mode == TABLE_BAKED) {
            int last = table.length - 3;
            double s = (t - table[0]) / (table[1] - table[0]) * last;
            if(!(s > 0)) return table[2];
            if(s >= last) return table[2 + last];
            int at = (int) s;
            return table[2 + at] + (table[3 + at] - table[2 + at]) * (s - at);
        }
        if(mode == TABLE_LOOKUP) return table[(int) Math.max(0, Math.min(table.length - 1, t))];
        int n = (int) table[0];
        if(!(t > table[1])) return table[1 + n];
        if(t >= table[n]) return table[n + n];
        int low = 0, high = n - 1;
        while(high - low > 1) {
            int middle = low + high >>> 1;
            if(table[1 + middle] <= t) low = middle;
            else high = middle;
        }
        double a = table[1 + n + low];
        if(mode == TABLE_STEPS) return a;
        double b = table[2 + n + low], x0 = table[1 + low], width = table[2 + low] - x0, s = (t - x0) / width;
        if(mode == TABLE_CURVE) return a + (b - a) * s;
        double m0 = table[1 + n * 2 + low] * width, m1 = table[2 + n * 2 + low] * width, s2 = s * s, s3 = s2 * s;
        return (2 * s3 - 3 * s2 + 1) * a + (s3 - 2 * s2 + s) * m0 + (3 * s2 - 2 * s3) * b + (s3 - s2) * m1;
    }
}
