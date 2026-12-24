package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.lang.CompiledExpression;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;


class ModeTest {
    private static CompiledExpression compile(String text, Mode mode) throws Exception {
        Scope scope = new Scope();
        for(String name : java.util.List.of("x", "y", "z")) scope.addInvocationVariable(name);
        scope.create("c", 2.5);
        Parser parser = new Parser().inner("y").mode(mode);
        parser.registerFunction("f", Fuzz.F);
        return parser.compile(text, scope);
    }
    
    /** The largest error of a function between two numbers, for each part of the result where it is more than 1. */
    private static void error(String text, double from, double to, double fast, double ultra) throws Exception {
        CompiledExpression normal = compile(text, Mode.NORMAL);
        for(Mode mode : new Mode[]{ Mode.FAST, Mode.ULTRA }) {
            CompiledExpression other = compile(text, mode);
            Random random = new Random(4);
            double worst = 0, where = 0;
            for(int i = 0; i < 200_000; i++) {
                double x = from + (to - from) * random.nextDouble(), was = normal.evaluate(null, x, 0.7, 0);
                double error = Math.abs(was - other.evaluate(null, x, 0.7, 0)) / Math.max(1, Math.abs(was));
                if(!(error <= worst)) {
                    worst = error;
                    where = x;
                }
            }
            System.out.printf("%s %-12s %.1e at %s%n", mode, text, worst, where);
            assertTrue(worst <= (mode == Mode.FAST ? fast : ultra), mode + " " + text + " is " + worst + " wrong at " + where);
        }
    }
    
    @Test
    void functions() throws Exception {
        for(String name : new String[]{ "sin(x)", "cos(x)" }) {
            error(name, -7, 7, 1e-11, 1e-6);
            error(name, -30_000_000, 30_000_000, 1e-10, 1e-6);
        }
        error("tan(x)", -1.4, 1.4, 1e-15, 1e-5);
        error("exp(x)", -30, 30, 1e-15, 1e-6);
        error("ln(x)", 1e-9, 1000, 1e-15, 1e-6);
        error("log(x)", 1e-9, 1000, 1e-15, 1e-6);
        error("tanh(x)", -25, 25, 1e-15, 1e-6);
        error("atan(x)", -50, 50, 1e-15, 1e-6);
        error("atan2(x, y)", -3, 3, 1e-15, 1e-6);
        error("atan2(y, x)", -3, 3, 1e-15, 1e-6);
        error("(x)^(y)", 0, 1000, 1e-15, 1e-5);
        error("x^1.5 + x^-2 + x^-0.5", 0.01, 100, 1e-13, 1e-13);
    }
    
    /** Where the approximations have no answer they give the one of Java. */
    @Test
    void edges() throws Exception {
        double[] edges = { 0, 1, -1, 400, -400, 800, -800, 1e200, -1e200, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN };
        for(String text : new String[]{ "exp(x)", "ln(x)", "log(x)", "tanh(x)", "atan(x)", "atan2(x, 0)", "atan2(0, x)", "x^y", "sin(x)", "cos(x)" }) {
            for(double x : edges) for(double y : new double[]{ 0.3, 3, -2 }) {
                if(Math.abs(x) > 1e100 && (text.startsWith("sin") || text.startsWith("cos")) && Double.isFinite(x)) continue;
                double was = compile(text, Mode.NORMAL).evaluate(null, x, y, 0), is = compile(text, Mode.ULTRA).evaluate(null, x, y, 0);
                assertTrue(Fuzz.same(was, is) || Math.abs(was - is) <= 1e-4 * Math.max(1, Math.abs(was)), text + " at " + x + ", " + y + " was " + was + " is " + is);
            }
        }
    }
    
    private static void same(Mode mode, String... pairs) throws Exception {
        for(String pair : pairs) {
            String[] two = pair.split(" => ");
            assertTrue(compile(two[0], mode).getClass() == compile(two[1], mode).getClass(), mode + ": " + pair);
        }
    }
    
    @Test
    void joined() throws Exception {
        String[] fast = { "x + 1 + 2 => x + 3", "x * 2 * 3 => x * 6", "x / 3 * 3 => x", "x / 3 / 4 => x / 12", "x * 3 + x * 2 => x * 5", "x * 3 - x * 2 => x", "x + x => x * 2",
            "5 - (x - 2) => 7 - x", "(x + 1) + (y + 2) => x + y + 3", "(2 * x) * (3 * y) => 6 * (x * y)", "(2 * x) / (4 * y) => 0.5 * (x / y)", "x * 2 / 98 => x / 49",
            "x^-2 => 1 / (x * x)", "x^1.5 => x * sqrt(x)", "x / x => 1", "-(x - y) => y - x" };
        same(Mode.FAST, fast);
        same(Mode.ULTRA, fast);
        same(Mode.ULTRA, "x * y + x * z => x * (y + z)", "x / sqrt(x) => sqrt(x)", "sqrt(x * x) => abs(x)", "x / y / z => x / (y * z)", "sqrt(x) * sqrt(x) => x");
        // The edge of a cell stays where it is.
        for(int size = 1; size < 400; size++) {
            CompiledExpression cell = compile("floor(x / " + size + ") + floor(x * 2 / " + size * 2 + ")", Mode.FAST);
            for(int at = -50; at < 50; at++) assertEquals(2 * at, cell.evaluate(null, at * size, 0, 0));
        }
    }
    
    /** Numbers of a kind that does not grow the error by itself: nothing is taken from something almost equal. */
    private static String text(Random random, int depth) {
        if(depth == 0) return new String[]{ "x", "y", "z", "2", "0.3", "7", "x" }[random.nextInt(7)];
        String a = text(random, depth - 1), b = text(random, depth - 1);
        return switch(random.nextInt(13)) {
            case 0, 1, 2 -> "(" + a + " + " + b + ")";
            case 3, 4 -> "(" + a + " * " + b + ")";
            case 5, 6 -> "(" + a + " / " + b + ")";
            case 7 -> "(sin(" + a + " % 9) + 2)";
            case 8 -> "sqrt(" + a + ")";
            case 9 -> "(" + a + ")^" + new String[]{ "0.5", "1.5", "2", "-1", "-0.5", "0.7" }[random.nextInt(6)];
            case 10 -> "(tanh(" + a + ") + atan(" + b + "))";
            case 11 -> "max(" + a + ", " + b + ")";
            default -> "(ln(" + a + " + 2) + exp(-" + b + "))";
        };
    }
    
    @Test
    void closeToNormal() throws Exception {
        double[] worst = new double[3];
        for(int i = 0; i < 6000; i++) {
            Random random = new Random(i);
            String text = text(random, 1 + i % 4);
            CompiledExpression[] all = new CompiledExpression[3];
            for(Mode mode : Mode.values()) all[mode.ordinal()] = compile(text, mode);
            for(int j = 0; j < 20; j++) {
                double[] at = { 0.2 + random.nextDouble() * 3, 0.2 + random.nextDouble() * 3, 0.2 + random.nextDouble() * 3 };
                double was = all[0].evaluate(null, at);
                if(!(Math.abs(was) > 1e-100 && Math.abs(was) < 1e100)) continue;
                // A sine of something large, or the edge of a remainder, is another number with the last bit of what is in it.
                if(text.contains("%")) continue;
                for(int mode = 1; mode < 3; mode++) {
                    double is = all[mode].evaluate(null, at), error = Math.abs(was - is) / Math.abs(was);
                    int m = mode;
                    assertTrue(error < (mode == 1 ? 1e-11 : 1e-4), () -> Mode.values()[m] + " " + text + " at " + Arrays.toString(at) + " was " + was + " is " + is);
                    worst[mode] = Math.max(worst[mode], error);
                }
            }
        }
        System.out.printf("expressions: fast %.1e, ultra %.1e%n", worst[1], worst[2]);
    }
    
    @Test
    void compiledAsInterpreted() throws Exception {
        for(int i = 0; i < 3000; i++) {
            String text = new Fuzz(i + 4_000_000).modern(1 + i % 4);
            for(Mode mode : new Mode[]{ Mode.FAST, Mode.ULTRA }) {
                CompiledExpression expression = compile(text, mode);
                for(double[] at : CompatibilityTest.places()) {
                    double slow = expression.interpret(null, at), quick = expression.evaluate(Fuzz.seed(i % 2), at);
                    assertTrue(Fuzz.same(slow, quick), () -> mode + " " + text + " at " + Arrays.toString(at) + ": " + slow + ", " + quick);
                }
            }
        }
    }
}
