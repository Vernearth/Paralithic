package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.functions.natives.NativeMath;
import com.dfsek.paralithic.lang.Graph.Native;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectRBTreeSet;
import java.lang.reflect.Method;
import java.util.*;


/** The functions made of Java methods. The rest of the library is written in the language: {@code library.math}. */
public final class Functions {
    static final Native POW = math("pow", 2, 40), SQRT = math("sqrt", 1, 6), INT_POW = of(NativeMath.class, "intPow", 2, false, 20);

    /** By name; the ones with several take the one with the number of arguments of the call. */
    static final Map<String, List<Native>> ALL = new Object2ObjectOpenHashMap<>();
    /** What each group does, for the errors and the documentation: name to (parameters, text). */
    static final Set<String> SEEDED = new ObjectRBTreeSet<>();

    static {
        for(String name : List.of("sin", "cos", "tan", "sinh", "cosh", "tanh", "asin", "acos", "atan", "exp", "cbrt")) add(name, math(name, 1, 25));
        for(String name : List.of("floor", "ceil", "abs")) add(name, math(name, 1, 1));
        add("sqrt", SQRT);
        add("pow", POW);
        add("round", math("round", 1, 2));
        add("sign", math("signum", 1, 2));
        add("min", math("min", 2, 1));
        add("max", math("max", 2, 1));
        add("atan2", math("atan2", 2, 40));
        add("rad", math("toRadians", 1, 1));
        add("deg", math("toDegrees", 1, 1));
        add("log", math("log10", 1, 25));
        add("ln", math("log", 1, 25));
        add("hypot2", of(Functions.class, "hypot", 2, false, 8));
        add("sigmoid", of(NativeMath.class, "sigmoid", 2, false, 25));
        for(int n = 1; n <= 3; n++) {
            add("hash", of(Lib.class, "hash", n, false, 10));
            seeded("random", n, 10);
        }
        seeded("noise", 2, 25);
        seeded("noise", 3, 45);
        seeded("fbm", 3, 100);
        seeded("fbm", 4, 180);
        seeded("ridged", 3, 100);
        seeded("billow", 3, 100);
        seeded("erosion", 5, 1500);
        for(String name : List.of("cellDistance", "cellSecond", "cellValue", "cellX", "cellZ")) seeded(name, 3, 60);
        seeded("cellEdge", 3, 150);
        seeded("cellDistance3", 4, 180);
    }

    private static final Map<Native, Native> FAST = new Object2ObjectOpenHashMap<>(), ULTRA = new Object2ObjectOpenHashMap<>();

    static {
        for(String name : List.of("sin", "cos")) {
            FAST.put(ALL.get(name).getFirst(), of(Quick.class, name, 1, false, 12));
            ULTRA.put(ALL.get(name).getFirst(), of(Quick.class, name + "Ultra", 1, false, 8));
        }
        for(String name : List.of("tan", "tanh", "atan", "exp", "ln")) ULTRA.put(ALL.get(name).getFirst(), of(Quick.class, name, 1, false, 12));
        ULTRA.put(ALL.get("log").getFirst(), of(Quick.class, "log10", 1, false, 12));
        ULTRA.put(ALL.get("sigmoid").getFirst(), of(Quick.class, "sigmoid", 2, false, 12));
        ULTRA.put(ALL.get("atan2").getFirst(), of(Quick.class, "atan2", 2, false, 15));
        ULTRA.put(POW, of(Quick.class, "pow", 2, false, 18));
    }

    /** What to call instead, or the same. */
    static Native quicker(Native target, Mode mode) {
        return mode == Mode.NORMAL ? target : (mode == Mode.FAST ? FAST : ULTRA).getOrDefault(target, target);
    }

    private static final Map<String, List<Native>> SLOPES = new Object2ObjectOpenHashMap<>();

    static {
        for(String name : List.of("noise", "fbm", "ridged", "billow")) for(int axes = 2; axes <= (name.equals("noise") || name.equals("fbm") ? 3 : 2); axes++) {
            List<Native> sides = new ObjectArrayList<>();
            for(String axis : axes == 2 ? List.of("X", "Z") : List.of("X", "Y", "Z")) {
                sides.add(of(Lib.class, name + axis, axes + (name.equals("noise") ? 0 : 1), true, name.equals("noise") ? 30 * axes : 100 * axes));
            }
            SLOPES.put(name + axes, sides);
        }
    }

    /** How much a noise changes along each of its axes. */
    static List<Native> slopes(String name, int axes) {
        return SLOPES.get(name + axes);
    }

    private Functions() {
    }

    /** Without the care of Math.hypot for numbers near the limits, which costs twenty times more. */
    public static double hypot(double a, double b) {
        return Math.sqrt(a * a + b * b);
    }

    private static void add(String name, Native function) {
        ALL.computeIfAbsent(name, n -> new ObjectArrayList<>()).add(function);
    }

    private static void seeded(String name, int arguments, int cost) {
        add(name, of(Lib.class, name, arguments, true, cost));
        SEEDED.add(name);
    }

    private static Native math(String name, int arguments, int cost) {
        return of(Math.class, name, arguments, false, cost);
    }

    private static Native of(Class<?> owner, String name, int arguments, boolean seeded, int cost) {
        Class<?>[] types = new Class<?>[arguments + (seeded ? 1 : 0)];
        Arrays.fill(types, double.class);
        if(seeded) types[0] = long.class;
        try {
            Method method = owner.getMethod(name, types);
            return new Native(method, seeded, cost);
        } catch(NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
