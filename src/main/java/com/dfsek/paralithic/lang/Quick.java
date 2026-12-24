package com.dfsek.paralithic.lang;

/** The functions of {@link com.dfsek.paralithic.eval.parser.Mode#FAST} and ULTRA. Public because generated classes use it. */
public final class Quick {
    private static final double INVERSE_PI = 1 / Math.PI, PI_LOW = 1.2246467991473532E-16, TURN = 0.5 / Math.PI, LOG2_E = 1.4426950408889634, LN_2 = 0.6931471805599453;
    private static final long ROOT_HALF = 0x3FE6A09E667F3BCDL;

    private Quick() {
    }

    // ------------------------------------------------------------------ fast: the error is under 1e-10

    public static double sin(double x) {
        if(!(Math.abs(x) < 1e5)) return Math.sin(x);
        double k = Math.rint(x * INVERSE_PI);
        double r = wave(x - k * Math.PI - k * PI_LOW);
        return ((int) k & 1) == 0 ? r : -r;
    }

    public static double cos(double x) {
        if(!(Math.abs(x) < 1e5)) return Math.cos(x);
        double k = Math.rint(x * INVERSE_PI - 0.5), half = k + 0.5;
        double r = wave(x - half * Math.PI - half * PI_LOW);
        return ((int) k & 1) == 0 ? -r : r;
    }

    /** The sine up to a quarter of a turn. */
    private static double wave(double r) {
        double q = r * r;
        return r + r * q * (-0.16666666666666666 + q * (0.008333333333333333 + q * (-1.984126984126984E-4 + q * (2.7557319223985893E-6 +
               q * (-2.505210838544172E-8 + q * (1.6059043836821613E-10 - q * 7.647163731819816E-13))))));
    }

    // ------------------------------------------------------------------ ultra: the error is under 1e-6

    public static double sinUltra(double x) {
        return turn(x * TURN - 0.25);
    }

    public static double cosUltra(double x) {
        return turn(x * TURN);
    }

    /** The cosine of a number of turns, without a condition in it. */
    private static double turn(double t) {
        double w = 0.25 - Math.abs(t - Math.rint(t)), q = w * w;
        return w * (6.283164045349157 + q * (-41.337142465701405 + q * (81.34077119504553 - q * 70.99344952061377)));
    }

    public static double tan(double x) {
        double t = x * TURN;
        return turn(t - 0.25) / turn(t);
    }

    /** The error is for each part of the result. */
    public static double exp(double x) {
        return exp2(x * LOG2_E);
    }

    private static double exp2(double t) {
        if(!(t < 1023)) return t >= 1023 ? Double.POSITIVE_INFINITY : t;
        if(t < -1021) return 0;
        double k = Math.rint(t), f = t - k;
        double p = 1.0000000716558084 + f * (0.6931469670515182 + f * (0.24022119717698198 + f * (0.055507132917003016 + f * (0.009675541682252778 + f * 0.0013276467191884848))));
        return p * Double.longBitsToDouble((long) (int) k + 1023 << 52);
    }

    public static double ln(double x) {
        return x > 1e-300 && x < 1e300 ? log2(x) * LN_2 : Math.log(x);
    }

    public static double log10(double x) {
        return x > 1e-300 && x < 1e300 ? log2(x) * 0.3010299956639812 : Math.log10(x);
    }

    private static double log2(double x) {
        long bits = Double.doubleToRawLongBits(x), e = bits - ROOT_HALF >> 52;
        double m = Double.longBitsToDouble(bits - (e << 52)), s = (m - 1) / (m + 1), q = s * s;
        return (int) e + s * (2.8853900817779268 + q * (0.9617966939259756 + q * (0.5770780163555854 + q * 0.41219858311113244)));
    }

    public static double pow(double x, double y) {
        return x > 1e-300 && x < 1e300 ? exp2(y * log2(x)) : Math.pow(x, y);
    }

    public static double sigmoid(double a, double b) {
        return exp(a * b);
    }

    public static double tanh(double x) {
        if(x > 18) return 1;
        return 1 - 2 / (exp(2 * x) + 1);
    }

    public static double atan(double x) {
        double a = Math.abs(x), r = a <= 1 ? arc(a) : Math.PI / 2 - arc(1 / a);
        return x < 0 ? -r : r;
    }

    public static double atan2(double y, double x) {
        double a = Math.abs(x), b = Math.abs(y), most = Math.max(a, b);
        if(!(most > 0 && most < 1e300)) return Math.atan2(y, x);
        double r = arc(Math.min(a, b) / most);
        if(b > a) r = Math.PI / 2 - r;
        if(x < 0) r = Math.PI - r;
        return y < 0 ? -r : r;
    }

    private static double arc(double x) {
        double q = x * x;
        return x * (0.9999961116551951 + q * (-0.3331736813814056 + q * (0.19807815316533 + q * (-0.13233339111358977 + q * (0.07962359544926133 +
               q * (-0.033604141167610874 + q * 0.0068117641261239426))))));
    }
}
