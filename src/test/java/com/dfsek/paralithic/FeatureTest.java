package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.eval.tokenizer.ParseException;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.lang.Bounds;
import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.lang.Params;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;


class FeatureTest {
    private static CompiledExpression compile(String text, Mode mode, Params params) throws ParseException {
        Scope scope = new Scope();
        for(String name : List.of("x", "y", "z")) scope.addInvocationVariable(name);
        scope.create("c", 2.5);
        Parser parser = new Parser().inner("y").mode(mode).params(params);
        parser.registerFunction("f", Fuzz.F);
        return parser.compile(text, scope);
    }
    
    static CompiledExpression compile(String text) throws ParseException {
        return compile(text, Mode.NORMAL, null);
    }
    
    private static double at(String text, double... place) throws ParseException {
        CompiledExpression expression = compile(text);
        double value = expression.evaluate(Fuzz.seed(5), place);
        assertTrue(Fuzz.same(expression.interpret(Fuzz.seed(5), place), value), text);
        return value;
    }
    
    private static void fails(String text, String part) {
        ParseException e = assertThrows(ParseException.class, () -> compile(text), text);
        assertTrue(e.getMessage().contains(part), text + ": " + e.getMessage());
    }
    
    // ---- patterns and paths
    
    @Test
    void patterns() throws Exception {
        for(String text : List.of("dunes(x / 20, z / 20, 30)", "cracks(x / 9, z / 9, 0.08)", "basalt(x / 6, z / 6)", "craters(x / 40, z / 40, 0.7)")) {
            CompiledExpression one = compile(text);
            double least = 9, most = -9, jump = 0, last = Double.NaN;
            for(int i = 0; i < 200_000; i++) {
                double value = one.evaluate(Fuzz.seed(3), i * 0.05, 0, 31.7);
                least = Math.min(least, value);
                most = Math.max(most, value);
                if(i > 0) jump = Math.max(jump, Math.abs(value - last));
                last = value;
            }
            System.out.printf("%s: %.3f to %.3f, steps of %.3f%n", text, least, most, jump);
            assertTrue(most - least > 0.5 && least >= -1 && most <= 1, text);
            if(!text.startsWith("basalt")) assertTrue(jump < 0.2, text + " jumps " + jump);
        }
    }
    
    @Test
    void paths() throws Exception {
        String points = "[[0, 0], [100, 0], [100, 100]]";
        assertEquals(0, at("path(x, z, " + points + ")", 100, 0, 0), 1e-9);
        assertEquals(20, at("path(x, z, " + points + ")", 100, 0, 120), 1e-9);
        assertEquals(1, at("pathAlong(xz, " + points + ")", 100, 0, 150), 1e-9);
        assertEquals(0.5, at("pathAlong(x, z, " + points + ")", 100, 0, 0), 0.01);
        assertEquals(50, at("pathValue(x, z, [[0, 0, 60], vec3(100, 0, 40)])", 50, 0, 7), 1e-9);
        fails("path(x, z, [[0, 0]])", "2 to 256 points");
        fails("path(x, z, [[0, 0], [x, 5]])", "beforehand");
        fails("pathValue(x, z, [[0, 0], [1, 5]])", "x, z and its value");
        // A pack that has something with the name keeps it.
        assertEquals(4, at("fn path(a) = a * 2; path(2)", 0, 0, 0));
        assertEquals(6, at("let path = 5; path + 1", 0, 0, 0));
    }
    
    // ---- warnings
    
    private static void warns(String text, String... parts) throws Exception {
        List<String> warnings = compile(text).warnings();
        assertEquals(parts.length, warnings.size(), text + ": " + warnings);
        for(int i = 0; i < parts.length; i++) assertTrue(warnings.get(i).contains(parts[i]), text + ": " + warnings);
    }
    
    @Test
    void warnings() throws Exception {
        warns("let a = 5; x", "'a' is never used");
        warns("let _a = 5; x");
        warns("let a = 5; let b = a; b + x");
        warns("var s = 0; for i in 0..3 { s += i; } s + x");
        warns("let a = 5; let a = 6; x + a");
        warns("fn g(v) { let q = v; 1 } g(x)", "'q' is never used");
        warns("10 / x", "divides by something that is 0");
        warns("10 / (z / 4 - 5)", "divides by something that is 0");
        warns("10 / abs(y)", "divides by something that is 0");
        warns("10 / 0 + x", "divides by 0");
        warns("10 / max(abs(y), 0.1)");
        warns("10 / (2 + noise(x / 20, z / 20))");
        warns("y > 0 ? 10 / y : 0");
        warns("let l = abs(x); 5 / (l = 0 ? 1 : l)");
        warns("noise(x / 20, z / 20) > 1.5 ? 4 : 5", "never holds");
        warns("if random(x, z) >= 0 { 4 } else { 5 }", "always holds");
        warns("noise(x / 20, z / 20) > 0.5 ? 4 : 5");
        // What is right for one call is not a mistake of the function.
        warns("fn g(v) = v > -5 ? v : 0; g(abs(x)) + g(x)");
        warns("erosion(x / 50, z / 50, slope(x, 1), 0, 3) + around(xyz, 5).x + cellEdge(x / 9, z / 9, 1) + bias(noise(x, z), 0.3) + rem(x)".replace(" + rem(x)", ""));
    }
    
    // ---- a mode for a part
    
    @Test
    void parts() throws Exception {
        assertSame(compile("sin(x) + sin(z)", Mode.ULTRA, null).getClass(), compile("ultra { sin(x) + sin(z) }").getClass());
        assertSame(compile("floor(x / 49)").getClass(), compile("normal { floor(x / 49) }", Mode.ULTRA, null).getClass());
        double exact = Math.sin(3) + Math.sin(4), close = at("sin(x) + ultra { let a = sin(z); a }", 3, 0, 4);
        assertNotEquals(exact, close);
        assertEquals(exact, close, 1e-6);
        // They still are names.
        assertEquals(7, at("let fast = x; if fast { 7 } else { 8 }", 1, 0, 0));
        assertEquals(6, at("let ultra = 3; let s = 1; var r = 0; for i in s..ultra { r += ultra; } r", 1, 0, 0));
        assertEquals(5, at("let normal = 5; normal", 1, 0, 0));
        assertEquals(9, at("if (fast { x }) { 9 } else { 8 }", 1, 0, 0));
    }
    
    // ---- where the time goes
    
    @Test
    void report() throws Exception {
        CompiledExpression expression = compile("""
            let h = fbm(x / 400, z / 400, 3) * 40;
            let d = fbm(x / 12, y / 12, z / 12, 6);
            h + d + 64 - y""");
        List<CompiledExpression.Line> lines = expression.report();
        System.out.println(lines);
        assertEquals(1, lines.stream().mapToDouble(CompiledExpression.Line::share).sum(), 1e-9);
        assertEquals(2, lines.getFirst().line());
        assertTrue(lines.getFirst().share() > 0.8);
        assertTrue(lines.getFirst().advice().getFirst().contains("smaller than 2 blocks: 3 octaves"), lines.toString());
        assertTrue(compile("fbm(x / 400, y / 400, z / 400, 3) + 64 - y").report().getFirst().advice().getFirst().contains("lowres(..., 8)"));
        // What the library makes belongs to who calls it.
        assertEquals(List.of(2), compile("1 +\nsmoothstep(0, 1, sin(x))").report().stream().filter(l -> l.share() > 0.1).map(CompiledExpression.Line::line).toList());
    }
    
    // ---- tables
    
    @Test
    void baked() throws Exception {
        assertEquals(Math.sin(1.234), at("bake(sin, x, 0, 10, 4096)", 1.234, 0, 0), 1e-6);
        String hill = "fn hill(v) = exp(-v * v) * 40 + pow(abs(v), 1.7);";
        for(double v = -4; v < 4; v += 0.013) assertEquals(at(hill + "hill(x)", v, 0, 0), at(hill + "bake(hill, x, -4, 4, 2000)", v, 0, 0), 1e-3);
        assertEquals(at("smoothstep(0, 1, 0.3)", 0, 0, 0), at("fn s(v) = smoothstep(0, 1, v); bake(s, 0.3, 0, 1, 10)", 0, 0, 0), 1e-9);
        assertEquals(100, at("fn g(v) = v * v; bake(g, x, 0, 10)", 99, 0, 0));
        assertEquals(0, at("fn g(v) = v * v; bake(g, x, 0, 10)", Double.NaN, 0, 0));
        fails("fn g(v) = v * x; bake(g, x, 0, 10)", "only depend on its number");
        fails("fn g(v) = noise(v, 0); bake(g, x, 0, 10)", "only depend on its number");
        fails("fn g(v) = 1 / v; bake(g, x, 0, 10)", "no value at 0.0");
        fails("bake(5, x, 0, 10)", "name of a function");
        fails("bake(sin, x, 10, 0)", "goes from");
    }
    
    // ---- values that change
    
    @Test
    void params() throws Exception {
        String text = "param height = 40 in 0..100; param wide = 20; height + noise(x / wide, z / wide) * 0 + lowres(height * 2 + x * 0, 4) - y";
        assertSame(compile("40 + noise(x / 20, z / 20) * 0 + lowres(80 + x * 0, 4) - y").getClass(), compile(text).getClass());
        Params params = new Params();
        CompiledExpression expression = compile(text, Mode.NORMAL, params);
        assertEquals(List.of("height", "wide"), params.all().stream().map(p -> p.name).toList());
        assertEquals(120, expression.evaluate(Fuzz.seed(1), 5, 0, 5));
        // The same column again: nothing kept from before stays.
        assertEquals(50, params.set("height", 50));
        assertEquals(150, expression.evaluate(Fuzz.seed(1), 5, 0, 5));
        assertEquals(150, expression.interpret(Fuzz.seed(1), 5, 0, 5));
        assertEquals(100, params.set("height", 5000));
        params.reset();
        assertEquals(120, expression.evaluate(Fuzz.seed(1), 5, 0, 5));
        // One with this name for the whole pack.
        assertEquals(40, compile("param height = 40 in 0..100; height", Mode.NORMAL, params).evaluate(null, 0, 0, 0));
        assertThrows(ParseException.class, () -> compile("param height = 41; height", Mode.NORMAL, params));
        assertThrows(IllegalArgumentException.class, () -> params.set("heigth", 1));
        assertThrows(IllegalArgumentException.class, () -> params.set("height", Double.NaN));
        Params fixed = Params.fixed(java.util.Map.of("height", 55.0, "other", 3.0));
        assertSame(compile("55 + 0 - y").getClass(), compile("param height = 40 in 0..100; param low = 0; height + low - y", Mode.NORMAL, fixed).getClass());
        assertEquals(55, fixed.all().getFirst().value);
        assertEquals(40, fixed.all().getFirst().initial);
        assertThrows(IllegalArgumentException.class, () -> fixed.set("height", 1));
        fails("param a = 5 in 10..20; a", "not in");
        fails("param a = x; a", "beforehand");
        assertEquals(3, at("let param = 3; param", 0, 0, 0));
    }
    
    // ---- slopes
    
    @Test
    void gradients() throws Exception {
        String[] texts = { "x * x * z", "sin(x / 7) * cos(z / 5)", "noise(x / 9, z / 11) * 20", "noise(x / 9, y / 7, z / 11) * 20", "fbm(x / 40, z / 40, 4) * 30", "fbm(x / 40, y / 30, z / 40, 3) * 30",
            "ridged(x / 40, z / 40, 3) * 30", "billow(x / 40, z / 40, 3) * 30", "sqrt(x * x + z * z + 1)", "x^1.7 + 2^(z / 30)", "x / (z + 200) + atan2(x, z + 90)", "tanh(x / 50) + exp(z / 90) + ln(x + 100)",
            "smoothstep(0, 80, x) * 9 + smax(x, z, 20)", "spline(x, [0: 1, 30: 9, 70: 4]) + curve(z, [0: 1, 90: 9])", "cellDistance(x / 60, z / 60, 0.8) * 9", "asin(x / 200) + acos(z / 200) + cosh(x / 50) + sinh(z / 60) + tan(x / 90)",
            "hypot(x, z) + sigmoid(x / 50, z / 50) + log(x + 50) + cbrt(z + 100)", "warp(noise(x / 20, z / 20), sin(z / 9) * 4, 0) * 9", "fn g(v) = v * v; bake(g, x, 0, 100, 64)", "f(x / 200, z / 200)", "path(x, z, [[0, 0], [90, 90]])" };
        for(Mode mode : Mode.values()) for(String text : texts) {
            int cut = text.indexOf(';') + 1;
            CompiledExpression e = compile(text, Mode.NORMAL, null), gx = compile(text.substring(0, cut) + " gradient(" + text.substring(cut) + ").x", mode, null),
                gz = compile(text.substring(0, cut) + " gradient(" + text.substring(cut) + ").z", mode, null), s = compile(text.substring(0, cut) + " steepness(" + text.substring(cut) + ")", mode, null);
            Random random = new Random(8);
            int wrong = 0;
            for(int i = 0; i < 400; i++) {
                double x = 1 + random.nextDouble() * 80, y = random.nextDouble() * 50, z = 1 + random.nextDouble() * 80, h = 1e-4;
                Context seed = Fuzz.seed(6);
                double dx = (e.evaluate(seed, x + h, y, z) - e.evaluate(seed, x - h, y, z)) / (2 * h), dz = (e.evaluate(seed, x, y, z + h) - e.evaluate(seed, x, y, z - h)) / (2 * h);
                double ax = gx.evaluate(seed, x, y, z), az = gz.evaluate(seed, x, y, z);
                // On a corner of it, as where two cells meet, there are two slopes.
                double close = text.startsWith("f(") || text.startsWith("path") ? 0.1 : mode == Mode.ULTRA ? 2e-4 : 2e-5;
                if(Math.abs(ax - dx) > close * Math.max(1, Math.abs(dx)) || Math.abs(az - dz) > close * Math.max(1, Math.abs(dz))) wrong++;
                assertEquals(Math.hypot(ax, az), s.evaluate(seed, x, y, z), 1e-6 * Math.max(1, Math.hypot(ax, az)));
            }
            assertTrue(wrong <= 4, mode + " " + text + ": " + wrong + " of 400 are wrong");
        }
        assertEquals(0, at("steepness(length(xz))", 0, 0, 0));
        assertEquals(0, at("steepness(y)", 1, 2, 3));
        fails("var s = 0; for i in 0..100 { s += steepness(sin(x * i)); } s", "inside of a loop");
    }
    
    // ---- bounds
    
    /** Whatever is found in a box is between its bounds. */
    @Test
    void bounds() throws Exception {
        List<String> texts = new java.util.ArrayList<>(List.of("fbm(x / 90, z / 90, 4) * 40 + 64 - y", "noise(x / 20, y / 20, z / 20) * 30 + 64 - y", "ridged(x / 90, z / 90, 4)", "billow(x / 30, z / 30, 3)",
            "fbm(x / 30, y / 30, z / 30, 3)", "x % 16", "(x - 40) % 7 * (z - 30)", "sin(x / 3) + cos(z / 9)", "lowres(noise(x / 30, z / 30) * 30 + y, 4, 8)", "path(x, z, [[0, 0], [50, 90]]) - y", "atan2(x - 40, z - 40)",
            "spline(x, [0: 1, 30: 9, 70: 4]) + curve(z, [0: 1, 90: 9])", "smin(x, z, 8) + smoothstep(3, 60, y)", "(x - 40)^3 + abs(y - 9)^1.5", "cellDistance(x / 20, z / 20, 1) + cellValue(x / 20, z / 20, 1) + cellX(x / 20, z / 20, 1)",
            "craters(x / 40, z / 40, 0.7) + dunes(x / 20, z / 20, 30) + basalt(x / 6, z / 6)", "sphere(xyz - vec3(40, 30, 40), 20)", "exp(-x / 20) + ln(z + 1) + sqrt(y) + tanh(x - 40)", "steepness(fbm(x / 90, z / 90, 4) * 40)"));
        for(int i = 0; i < 1500; i++) texts.add(new Fuzz(7_000_000 + i).modern(1 + i % 3));
        Random random = new Random(2);
        int known = 0;
        for(int t = 0; t < texts.size(); t++) for(Mode mode : t < 19 ? Mode.values() : new Mode[]{ Mode.values()[t % 3] }) {
            CompiledExpression expression = compile(texts.get(t), mode, null);
            for(int box = 0; box < (t < 19 ? 200 : 10); box++) {
                double size = box % 2 == 0 ? 8 : 40 * random.nextDouble();
                double[] low = new double[3], high = new double[3];
                for(int i = 0; i < 3; i++) high[i] = (low[i] = random.nextInt(-30, 90)) + size;
                Context seed = Fuzz.seed(box);
                Bounds bounds = expression.bounds(seed, low, high);
                if(Double.isFinite(bounds.low()) && Double.isFinite(bounds.high())) known++;
                for(int i = 0; i < 60; i++) {
                    double[] at = new double[3];
                    for(int k = 0; k < 3; k++) at[k] = i < 8 ? (i >> k & 1) == 0 ? low[k] : high[k] : low[k] + random.nextDouble() * size;
                    double value = expression.evaluate(seed, at);
                    boolean fits = Double.isNaN(value) ? bounds.nan() : value >= bounds.low() && value <= bounds.high();
                    assertTrue(fits, () -> mode + " " + expression.warnings() + " " + value + " is not in " + bounds + " at " + Arrays.toString(at));
                }
            }
        }
        System.out.println("bounds: " + known + " boxes with both ends");
        CompiledExpression land = compile("fbm(x / 90, z / 90, 4) * 40 + 64 - y");
        assertTrue(land.bounds(null, new double[]{ 0, 120, 0 }, new double[]{ 16, 136, 16 }).below());
        assertTrue(land.bounds(null, new double[]{ 0, 0, 0 }, new double[]{ 16, 16, 16 }).above());
    }
}
