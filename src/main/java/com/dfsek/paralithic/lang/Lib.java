package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.KeyedContext;


/**
 * What compiled expressions call: noises, random numbers, cells and tables. Public because generated classes use it. The
 * methods with a seed give the same for the same seed and place, on any computer.
 */
public final class Lib {
    static final int TABLE_LOOKUP = 0, TABLE_CURVE = 1, TABLE_SPLINE = 2, TABLE_STEPS = 3;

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

    private static int octaves(double v) {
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

    // ------------------------------------------------------------------ cells

    /** The last search of each thread: the distance, the edge and the number of a cell are asked for at the same place. */
    private static final ThreadLocal<double[]> CELL = ThreadLocal.withInitial(() -> {
        double[] last = new double[9];
        last[0] = Double.NaN;
        return last;
    });
    private static final int X = 0, Z = 1, SEED = 2, JITTER = 3, FIRST = 4, SECOND = 5, POINT_X = 6, POINT_Z = 7, VALUE = 8;

    private static double[] cell(long seed, double x, double z, double jitter) {
        double[] c = CELL.get();
        double s = Double.longBitsToDouble(seed);
        if(c[X] == x && c[Z] == z && Double.doubleToRawLongBits(c[SEED]) == Double.doubleToRawLongBits(s) && c[JITTER] == jitter) return c;
        long ix = floor(x), iz = floor(z), best = 0;
        double first = Double.MAX_VALUE, second = Double.MAX_VALUE, bx = 0, bz = 0;
        for(long cx = ix - 1; cx <= ix + 1; cx++) for(long cz = iz - 1; cz <= iz + 1; cz++) {
            long h = hash(seed, cx, cz, 11);
            double px = cx + 0.5 + (unit(h) - 0.5) * jitter, pz = cz + 0.5 + (unit(mix(h)) - 0.5) * jitter;
            double d = (px - x) * (px - x) + (pz - z) * (pz - z);
            if(d < first) {
                second = first;
                first = d;
                bx = px;
                bz = pz;
                best = h;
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
        double[] c = cell(seed, x, z, jitter);
        double px = c[POINT_X], pz = c[POINT_Z], edge = Double.MAX_VALUE;
        long ix = floor(px), iz = floor(pz);
        for(long cx = ix - 2; cx <= ix + 2; cx++) for(long cz = iz - 2; cz <= iz + 2; cz++) {
            if(cx == ix && cz == iz) continue;
            long h = hash(seed, cx, cz, 11);
            double qx = cx + 0.5 + (unit(h) - 0.5) * jitter, qz = cz + 0.5 + (unit(mix(h)) - 0.5) * jitter;
            double nx = qx - px, nz = qz - pz, length = Math.sqrt(nx * nx + nz * nz);
            if(length < 1e-9) continue;
            edge = Math.min(edge, (((px + qx) / 2 - x) * nx + ((pz + qz) / 2 - z) * nz) / length);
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

    public static double table(int mode, double[] table, double t) {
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
