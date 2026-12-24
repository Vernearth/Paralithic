package com.dfsek.paralithic.lang;


/** A curve through points, for rivers, roads and crests. Public because generated classes use it. */
public final class Route {
    static final int DISTANCE = 0, ALONG = 1, VALUE = 2;
    private static final int PIECES = 8, HEAD = 4;

    private Route() {
    }

    /**
     * How many lines it is made of, its length, the least and the most of the values; then x, z, the length so far and the value of each point.
     *
     * @param points x, z and value of each one
     */
    static double[] of(double[][] points) {
        int lines = (points.length - 1) * PIECES;
        double[] out = new double[HEAD + (lines + 1) * 4];
        double length = 0, x = points[0][0], z = points[0][1];
        out[0] = lines;
        out[2] = Double.POSITIVE_INFINITY;
        out[3] = Double.NEGATIVE_INFINITY;
        for(int i = 0; i <= lines; i++) {
            int from = Math.min(i / PIECES, points.length - 2);
            double t = (i - from * PIECES) / (double) PIECES;
            double[] a = points[Math.max(0, from - 1)], b = points[from], c = points[from + 1], d = points[Math.min(points.length - 1, from + 2)];
            double nextX = through(a[0], b[0], c[0], d[0], t), nextZ = through(a[1], b[1], c[1], d[1], t);
            // The value goes straight: a river that bends does not go up and down for it.
            double value = b[2] + (c[2] - b[2]) * t;
            length += Math.hypot(nextX - x, nextZ - z);
            int at = HEAD + i * 4;
            out[at] = x = nextX;
            out[at + 1] = z = nextZ;
            out[at + 2] = length;
            out[at + 3] = value;
            out[2] = Math.min(out[2], value);
            out[3] = Math.max(out[3], value);
        }
        out[1] = length;
        return out;
    }

    /** Catmull-Rom: it goes through every point. */
    private static double through(double a, double b, double c, double d, double t) {
        return b + t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a))) / 2;
    }

    public static double at(int part, double[] path, double x, double z) {
        double best = Double.POSITIVE_INFINITY, result = 0;
        for(int i = HEAD, end = HEAD + (int) path[0] * 4; i < end; i += 4) {
            double ax = path[i], az = path[i + 1], bx = path[i + 4] - ax, bz = path[i + 5] - az, px = x - ax, pz = z - az, size = bx * bx + bz * bz;
            double t = size == 0 ? 0 : Math.max(0, Math.min(1, (px * bx + pz * bz) / size));
            double dx = px - bx * t, dz = pz - bz * t, far = dx * dx + dz * dz;
            if(!(far < best)) continue;
            best = far;
            if(part != DISTANCE) {
                int field = part == ALONG ? 2 : 3;
                result = path[i + field] + (path[i + 4 + field] - path[i + field]) * t;
            }
        }
        return part == DISTANCE ? Math.sqrt(best) : part == ALONG ? path[1] == 0 ? 0 : result / path[1] : result;
    }
}
