package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.BoundedFunction;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;


/**
 * Between what each node of a graph stays when its arguments are anywhere in a box. Rounding goes up with what is rounded, so the ends of
 * a sum or a product, calculated as the expression does, already are safe. What is approximated has some room added.
 */
final class Ranges {
    private static final double INF = Double.POSITIVE_INFINITY;
    /** The most a noise and its slope along one side can be, whatever the seed: the largest over a cell with the worst gradients, and a bit more. */
    private static final double FLAT = 1.0001, FLAT_SLOPE = 2.95, DEEP = 1.04, DEEP_SLOPE = 3.8;

    /** The nodes of an expression, each after what it needs. What is inside of a loop is not looked at. */
    static final class Tape {
        private final Node[] nodes;
        private final int[][] in;

        Tape(Node root) {
            List<Node> order = new ObjectArrayList<>();
            Reference2IntOpenHashMap<Node> places = new Reference2IntOpenHashMap<>();
            sort(root, order, places);
            nodes = order.toArray(Node[]::new);
            in = new int[nodes.length][];
            for(int i = 0; i < nodes.length; i++) in[i] = nodes[i].op == Op.LOOP_OUT ? new int[0] : Arrays.stream(nodes[i].in).mapToInt(places::getInt).toArray();
        }

        Bounds bounds(Context context, double[] low, double[] high) {
            Ranges ranges = new Ranges(context, true, low, high, nodes.length);
            for(int i = 0; i < nodes.length; i++) ranges.set(i, nodes[i], in[i]);
            return ranges.get(nodes.length - 1);
        }
    }

    private static void sort(Node root, List<Node> order, Reference2IntOpenHashMap<Node> places) {
        if(places.containsKey(root)) return;
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(root);
        while(!stack.isEmpty()) {
            Node node = stack.peek();
            boolean ready = true;
            if(!places.containsKey(node) && node.op != Op.LOOP_OUT) for(Node need : node.in) if(!places.containsKey(need)) {
                stack.push(need);
                ready = false;
            }
            if(!ready) continue;
            stack.pop();
            if(places.containsKey(node)) continue;
            places.put(node, places.size());
            order.add(node);
        }
    }

    /** What is true everywhere in any world: for the warnings, one node after the other. */
    static final class Everywhere {
        private final Ranges ranges;
        private final Reference2IntOpenHashMap<Node> places = new Reference2IntOpenHashMap<>();

        Everywhere(int arguments) {
            double[] low = new double[arguments], high = new double[arguments];
            Arrays.fill(low, -3e7);
            Arrays.fill(high, 3e7);
            ranges = new Ranges(null, false, low, high, 64);
        }

        Bounds of(Node node) {
            List<Node> missing = new ObjectArrayList<>();
            int from = places.size();
            sort(node, missing, places);
            for(int i = 0; i < missing.size(); i++) {
                Node one = missing.get(i);
                ranges.set(from + i, one, one.op == Op.LOOP_OUT ? new int[0] : Arrays.stream(one.in).mapToInt(places::getInt).toArray());
            }
            return ranges.get(places.getInt(node));
        }
    }

    private final Context context;
    /** With a seed and the values that can be changed as they are now. */
    private final boolean here;
    private final double[] argLow, argHigh;
    private double[] low, high;
    private boolean[] nan;

    private Ranges(Context context, boolean here, double[] argLow, double[] argHigh, int size) {
        this.context = context;
        this.here = here;
        this.argLow = argLow;
        this.argHigh = argHigh;
        low = new double[size];
        high = new double[size];
        nan = new boolean[size];
    }

    private Bounds get(int at) {
        return new Bounds(low[at], high[at], nan[at]);
    }

    private void set(int at, Node node, int[] in) {
        if(at >= low.length) {
            low = Arrays.copyOf(low, at * 2 + 1);
            high = Arrays.copyOf(high, at * 2 + 1);
            nan = Arrays.copyOf(nan, at * 2 + 1);
        }
        boolean odd = false;
        for(int i : in) odd |= nan[i];
        double al = in.length > 0 ? low[in[0]] : 0, ah = in.length > 0 ? high[in[0]] : 0, bl = in.length > 1 ? low[in[1]] : 0, bh = in.length > 1 ? high[in[1]] : 0;
        switch(node.op) {
            case CONST -> put(at, node.value, node.value, Double.isNaN(node.value));
            case ARG -> {
                if(node.index < argLow.length) put(at, argLow[node.index], argHigh[node.index], false);
                else any(at);
            }
            case ADD -> put(at, al + bl, ah + bh, odd || ah == INF && bl == -INF || al == -INF && bh == INF);
            case SUB -> put(at, al - bh, ah - bl, odd || ah == INF && bh == INF || al == -INF && bl == -INF);
            case NEG -> put(at, -ah, -al, odd);
            case MUL -> {
                if(node.in[0] == node.in[1]) {
                    double a = al * al, b = ah * ah;
                    put(at, al <= 0 && ah >= 0 ? 0 : Math.min(a, b), Math.max(a, b), odd);
                } else corners(at, al * bl, al * bh, ah * bl, ah * bh, odd || infinite(al, ah) && bl <= 0 && bh >= 0 || infinite(bl, bh) && al <= 0 && ah >= 0);
            }
            case DIV -> {
                if(bl <= 0 && bh >= 0) put(at, -INF, INF, odd || al <= 0 && ah >= 0 || infinite(al, ah) && infinite(bl, bh));
                else corners(at, al / bl, al / bh, ah / bl, ah / bh, odd || infinite(al, ah) && infinite(bl, bh));
            }
            case REM -> {
                double size = Math.max(Math.abs(bl), Math.abs(bh));
                odd |= infinite(al, ah) || bl <= 0 && bh >= 0;
                // In one turn of it, it only goes up.
                if(bl == bh && !odd && (al >= 0 || ah <= 0) && (long) (al / bl) == (long) (ah / bl) && ah - al < size && al % bl <= ah % bl) put(at, al % bl, ah % bl, false);
                else put(at, al >= 0 ? 0 : Math.max(-size, al), ah <= 0 ? 0 : Math.min(size, ah), odd);
            }
            case LT -> truth(at, ah < bl, al >= bh, odd);
            case GE -> truth(at, al >= bh, ah < bl, odd);
            case LE -> truth(at, ah <= bl, al > bh, odd);
            case GT -> truth(at, al > bh, ah <= bl, odd);
            case EQ -> truth(at, al == ah && bl == bh && al == bl, ah < bl || al > bh, odd);
            case NE -> truth(at, ah < bl || al > bh, al == ah && bl == bh && al == bl, odd);
            case SELECT -> {
                int then = in[1], otherwise = in[2];
                if(al > 0 || ah < 0) put(at, low[then], high[then], nan[then]);
                else if(al == 0 && ah == 0 && !nan[in[0]]) put(at, low[otherwise], high[otherwise], nan[otherwise]);
                else put(at, Math.min(low[then], low[otherwise]), Math.max(high[then], high[otherwise]), nan[then] || nan[otherwise]);
            }
            case TABLE -> table(at, node.index, (double[]) node.data, al, ah, odd);
            case PATH -> path(at, node.index, (double[]) node.data, al, ah, bl, bh, odd);
            case PARAM -> {
                Params.Param param = (Params.Param) node.data;
                if(here) put(at, param.value, param.value, false);
                else put(at, Math.max(-1e9, param.low), Math.min(1e9, param.high), false);
            }
            case LOWRES -> lowRes(at, (LowRes) node.data, in, odd);
            case DYNAMIC -> {
                if(!(node.data instanceof BoundedFunction function) || !here || odd) any(at);
                else {
                    Bounds bounds = function.bounds(context, Arrays.stream(in).mapToDouble(i -> low[i]).toArray(), Arrays.stream(in).mapToDouble(i -> high[i]).toArray());
                    put(at, bounds.low(), bounds.high(), bounds.nan());
                }
            }
            case CALL -> call(at, node, in, odd, al, ah, bl, bh);
            default -> any(at);
        }
    }

    private static boolean infinite(double low, double high) {
        return low == -INF || high == INF || low == INF || high == -INF;
    }

    private void any(int at) {
        put(at, -INF, INF, true);
    }

    private void put(int at, double least, double most, boolean odd) {
        // Not even the ends are numbers.
        boolean lost = Double.isNaN(least) || Double.isNaN(most);
        low[at] = lost ? -INF : least;
        high[at] = lost ? INF : most;
        nan[at] = odd || lost;
    }

    /** With some room, for what is not exact. */
    private void about(int at, double least, double most, double room, boolean odd) {
        put(at, least - room * Math.max(1, Math.abs(least)), most + room * Math.max(1, Math.abs(most)), odd);
    }

    private void corners(int at, double a, double b, double c, double d, boolean odd) {
        put(at, Math.min(Math.min(a, b), Math.min(c, d)), Math.max(Math.max(a, b), Math.max(c, d)), odd);
    }

    private void truth(int at, boolean always, boolean never, boolean odd) {
        put(at, always && !odd ? 1 : 0, never && !odd ? 0 : 1, false);
    }

    private void table(int at, int mode, double[] table, double al, double ah, boolean odd) {
        double least = INF, most = -INF;
        int from = Lib.tableValues(mode, table), size = Lib.tableSize(mode, table);
        if(mode >= Lib.TABLE_SLOPE) {
            about(at, table[table.length - 2], table[table.length - 1], 1e-9, false);
            return;
        }
        if(odd) {
            al = -INF;
            ah = INF;
        }
        double first = Lib.table(mode, table, al), last = Lib.table(mode, table, ah);
        least = Math.min(first, last);
        most = Math.max(first, last);
        for(int i = 0; i < size; i++) {
            double place = Lib.tablePlace(mode, table, i);
            if(place < al || place > ah) continue;
            least = Math.min(least, table[from + i]);
            most = Math.max(most, table[from + i]);
        }
        if(mode == Lib.TABLE_LOOKUP || mode == Lib.TABLE_STEPS) put(at, least, most, false);
        else about(at, least, most, 1e-12, false);
    }

    private void path(int at, int part, double[] path, double al, double ah, double bl, double bh, boolean odd) {
        if(part == Route.ALONG) put(at, 0, 1, odd);
        else if(part == Route.VALUE) about(at, path[2], path[3], 1e-12, odd);
        else if(infinite(al, ah) || infinite(bl, bh)) put(at, 0, INF, odd);
        else {
            double middle = Route.at(Route.DISTANCE, path, (al + ah) / 2, (bl + bh) / 2), far = Math.hypot(ah - al, bh - bl) / 2;
            put(at, Math.max(0, (middle - far) * (1 - 1e-12) - 1e-6), (middle + far) * (1 + 1e-12) + 1e-6, odd);
        }
    }

    private void lowRes(int at, LowRes data, int[] in, boolean odd) {
        double[] least = new double[data.arguments()], most = new double[data.arguments()];
        for(int i = 0; i < 3; i++) {
            int axis = data.axis(i);
            if(axis < 0) continue;
            double step = i == 1 ? data.up : data.step;
            // The corners around it.
            least[axis] = Math.floor(low[in[i]] / step) * step;
            most[axis] = (Math.floor(high[in[i]] / step) + 1) * step;
        }
        Ranges inside = new Ranges(context, here, least, most, 0);
        Tape tape = data.tape();
        inside.low = new double[tape.nodes.length];
        inside.high = new double[tape.nodes.length];
        inside.nan = new boolean[tape.nodes.length];
        for(int i = 0; i < tape.nodes.length; i++) inside.set(i, tape.nodes[i], tape.in[i]);
        Bounds bounds = inside.get(tape.nodes.length - 1);
        about(at, bounds.low(), bounds.high(), 1e-12, odd || bounds.nan() || infinite(bounds.low(), bounds.high()));
    }

    // ------------------------------------------------------------------ functions

    private void call(int at, Node node, int[] in, boolean odd, double al, double ah, double bl, double bh) {
        Native target = (Native) node.data;
        Class<?> owner = target.method().getDeclaringClass();
        String name = target.method().getName();
        if(owner == Lib.class) {
            lib(at, name, target.seeded(), in, odd);
            return;
        }
        double room = 0;
        if(owner == Quick.class) {
            room = 1e-5;
            name = switch(name) {
                case "sinUltra" -> "sin";
                case "cosUltra" -> "cos";
                case "ln" -> "log";
                default -> name;
            };
        } else if(owner != Math.class && owner != Functions.class && owner != com.dfsek.paralithic.functions.natives.NativeMath.class) {
            any(at);
            return;
        }
        switch(name) {
            case "abs" -> put(at, al <= 0 && ah >= 0 ? 0 : Math.min(Math.abs(al), Math.abs(ah)), Math.max(Math.abs(al), Math.abs(ah)), odd);
            case "min" -> put(at, Math.min(al, bl), Math.min(ah, bh), odd);
            case "max" -> put(at, Math.max(al, bl), Math.max(ah, bh), odd);
            case "floor" -> put(at, Math.floor(al), Math.floor(ah), odd);
            case "ceil" -> put(at, Math.ceil(al), Math.ceil(ah), odd);
            case "round" -> put(at, odd ? Math.min(0, Math.round(al)) : Math.round(al), odd ? Math.max(0, Math.round(ah)) : Math.round(ah), false);
            case "signum" -> put(at, Math.signum(al), Math.signum(ah), odd);
            case "sqrt" -> put(at, Math.sqrt(Math.max(0, al)), Math.sqrt(Math.max(0, ah)), odd || al < 0);
            case "cbrt" -> put(at, Math.cbrt(al), Math.cbrt(ah), odd);
            case "exp" -> relative(at, Math.exp(al), Math.exp(ah), room, odd);
            case "sinh" -> put(at, Math.sinh(al), Math.sinh(ah), odd);
            case "tanh" -> about(at, Math.tanh(al), Math.tanh(ah), room, odd);
            case "atan" -> about(at, Math.atan(al), Math.atan(ah), room, odd);
            case "asin", "acos" -> {
                boolean outside = al < -1 || ah > 1;
                double a = Math.clamp(al, -1, 1), b = Math.clamp(ah, -1, 1);
                put(at, name.equals("asin") ? Math.asin(a) : Math.acos(b), name.equals("asin") ? Math.asin(b) : Math.acos(a), odd || outside);
            }
            case "log" -> about(at, Math.log(Math.max(0, al)), Math.log(Math.max(0, ah)), room, odd || al < 0);
            case "log10" -> about(at, Math.log10(Math.max(0, al)), Math.log10(Math.max(0, ah)), room, odd || al < 0);
            case "toRadians" -> put(at, Math.toRadians(al), Math.toRadians(ah), odd);
            case "toDegrees" -> put(at, Math.toDegrees(al), Math.toDegrees(ah), odd);
            case "sin" -> wave(at, al, ah, Math.PI / 2, Math.sin(al), Math.sin(ah), odd);
            case "cos" -> wave(at, al, ah, 0, Math.cos(al), Math.cos(ah), odd);
            case "cosh" -> {
                double a = Math.cosh(al), b = Math.cosh(ah);
                put(at, al <= 0 && ah >= 0 ? 1 : Math.min(a, b), Math.max(a, b), odd);
            }
            case "atan2" -> put(at, -3.1416, 3.1416, odd);
            case "hypot" -> {
                double a = al <= 0 && ah >= 0 ? 0 : Math.min(Math.abs(al), Math.abs(ah)), b = bl <= 0 && bh >= 0 ? 0 : Math.min(Math.abs(bl), Math.abs(bh));
                put(at, Functions.hypot(a, b), Functions.hypot(Math.max(Math.abs(al), Math.abs(ah)), Math.max(Math.abs(bl), Math.abs(bh))), odd);
            }
            case "pow", "intPow" -> {
                boolean whole = name.equals("intPow");
                if(!(al >= 0) || whole && bl != bh || infinite(al, ah) || infinite(bl, bh)) any(at);
                else {
                    double a = power(whole, al, bl), b = power(whole, al, bh), c = power(whole, ah, bl), d = power(whole, ah, bh);
                    relative(at, Math.min(Math.min(a, b), Math.min(c, d)), Math.max(Math.max(a, b), Math.max(c, d)), room, odd);
                }
            }
            default -> any(at);
        }
    }

    private static double power(boolean whole, double a, double b) {
        return whole ? com.dfsek.paralithic.functions.natives.NativeMath.intPow(a, b) : Math.pow(a, b);
    }

    /** For what is never below 0. */
    private void relative(int at, double least, double most, double room, boolean odd) {
        put(at, least * (1 - room), most * (1 + room), odd);
    }

    private void wave(int at, double al, double ah, double top, double first, double last, boolean odd) {
        double turn = Math.PI * 2;
        if(!(ah - al < turn) || Math.abs(al) > 1e6 || Math.abs(ah) > 1e6) {
            put(at, -1.00001, 1.00001, odd || infinite(al, ah));
            return;
        }
        boolean high = Math.ceil((al - top) / turn - 1e-9) * turn + top <= ah + 1e-8, low = Math.ceil((al - top) / turn - 0.5 - 1e-9) * turn + top + Math.PI <= ah + 1e-8;
        put(at, low ? -1.00001 : Math.min(first, last) - 1e-5, high ? 1.00001 : Math.max(first, last) + 1e-5, odd);
    }

    private double middle(int at) {
        return (low[at] + high[at]) / 2;
    }

    private double half(int at) {
        return (high[at] - low[at]) / 2;
    }

    private void lib(int at, String name, boolean seeded, int[] in, boolean odd) {
        for(int i : in) odd |= infinite(low[i], high[i]);
        int last = in.length - 1;
        boolean near = seeded && here && !odd;
        long seed = Lib.key(context);
        switch(name) {
            case "hash", "random", "cellValue" -> put(at, 0, 1, false);
            case "noise" -> {
                double top = in.length == 2 ? FLAT : DEEP;
                if(near) around(at, octave(seed, in, 0, in.length, 0), top, 1);
                else put(at, -top, top, odd);
            }
            case "fbm", "ridged", "billow" -> {
                boolean fbm = name.equals("fbm");
                double top = in.length == 3 ? FLAT : DEEP;
                if(!near || low[in[last]] != high[in[last]]) {
                    put(at, fbm ? -top : 0, top, odd);
                    return;
                }
                double least = 0, most = 0, strength = 1, total = 0, beforeLow = 1, beforeHigh = 1;
                for(int i = 0, n = Lib.octaves(low[in[last]]); i < n; i++) {
                    double[] noise = octave(seed + i * 7919L, in, i, last, i);
                    double a = Math.max(-top, noise[0] - noise[1]), b = Math.min(top, noise[0] + noise[1]);
                    if(!fbm) {
                        double small = a <= 0 && b >= 0 ? 0 : Math.min(Math.abs(a), Math.abs(b)), large = Math.max(Math.abs(a), Math.abs(b));
                        a = small;
                        b = large;
                        if(name.equals("ridged")) {
                            // 1 - |n| can go a hair below 0, and its square not.
                            double c = Math.max(0, 1 - large), d = Math.max(1 - small, large - 1);
                            a = c * c;
                            b = d * d;
                            double keepLow = a, keepHigh = b;
                            a *= beforeLow;
                            b *= beforeHigh;
                            beforeLow = keepLow;
                            beforeHigh = keepHigh;
                        }
                    }
                    least += a * strength;
                    most += b * strength;
                    total += strength;
                    strength *= 0.5;
                }
                about(at, least / total, most / total, 1e-9, false);
            }
            case "noiseX", "noiseY", "noiseZ" -> {
                double top = in.length == 2 ? FLAT_SLOPE : DEEP_SLOPE;
                put(at, -top, top, odd);
            }
            case "erosion" -> put(at, -1.00001, 1.00001, odd);
            case "cellDistance", "cellDistance3", "cellX", "cellZ" -> {
                boolean usual = low[in[last]] >= 0 && high[in[last]] <= 1;
                if(!usual) any(at);
                else if(name.equals("cellX") || name.equals("cellZ")) {
                    int axis = in[name.equals("cellX") ? 0 : 1];
                    put(at, Math.floor(low[axis]) - 1, Math.floor(high[axis]) + 2, odd);
                } else put(at, 0, name.equals("cellDistance") ? 1.4143 : 1.7321, odd);
            }
            default -> any(at);
        }
    }

    /** The noise in the middle of the box, and how far from it the noise can be anywhere in it. The same steps as fbm. */
    private double[] octave(long seed, int[] in, int times, int axes, int doubled) {
        double x = middle(in[0]), y = axes == 3 ? middle(in[1]) : 0, z = middle(in[axes - 1]);
        for(int i = 0; i < times; i++) {
            x = x * 2 + 17.3;
            y = y * 2 + 4.7;
            z = z * 2 - 9.1;
        }
        double reach = 0;
        for(int i = 0; i < axes; i++) reach += half(in[i]);
        reach *= (axes == 3 ? DEEP_SLOPE : FLAT_SLOPE) * (1 << doubled);
        return new double[]{ axes == 3 ? Lib.noise(seed, x, y, z) : Lib.noise(seed, x, z), reach + 1e-6 };
    }

    private void around(int at, double[] noise, double top, double scale) {
        put(at, Math.max(-top, noise[0] - noise[1]) * scale, Math.min(top, noise[0] + noise[1]) * scale, false);
    }
}
