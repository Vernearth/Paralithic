package com.dfsek.paralithic;

import com.dfsek.paralithic.lang.CompiledExpression;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;


/** What the old language had gives what it gave, and the compiled, the interpreted and the kept values agree. */
class CompatibilityTest {
    static double[][] places() {
        double[][] at = new double[24][];
        Random random = new Random(5);
        for(int i = 0; i < at.length; i++) {
            at[i] = new double[]{ random.nextInt(3) == 0 ? random.nextInt(9) - 4 : random.nextGaussian() * 20, random.nextGaussian() * 9, random.nextGaussian() * 20 };
        }
        return at;
    }
    
    static Legacy legacy() throws Exception {
        return new Legacy(Arrays.stream(System.getProperty("legacy").split(java.io.File.pathSeparator)).map(Path::of).toList());
    }
    
    @Test
    void sameAsBefore() throws Exception {
        Legacy legacy = legacy();
        int expressions = 8000, different = 0, compared = 0;
        StringBuilder which = new StringBuilder();
        for(int i = 0; i < expressions; i++) {
            String text = new Fuzz(i).old(1 + i % 6);
            Legacy.Eval old = legacy.parse(text);
            CompiledExpression now = Fuzz.compile(text, null);
            assertTrue(old != null, () -> "The original does not take " + text);
            for(double[] place : places()) {
                double was = old.at(place);
                if(Double.isNaN(was) || Double.isInfinite(was)) continue;
                compared++;
                double is = now.evaluate(null, place);
                if(!(Math.abs(was - is) <= 1e-9 * Math.max(1, Math.abs(was)))) {
                    different++;
                    which.append(text).append(" at ").append(Arrays.toString(place)).append(" was ").append(was).append(" is ").append(is).append('\n');
                    break;
                }
            }
        }
        assertTrue(compared > 100_000);
        // The sine of a number with twenty digits is different with the least change in the order of the additions.
        assertTrue(different <= 3, which.toString());
    }
    
    @Test
    void compiledAsInterpreted() throws Exception {
        for(int i = 0; i < 3000; i++) {
            String text = new Fuzz(i + 1_000_000).modern(1 + i % 4);
            CompiledExpression plain = Fuzz.compile(text, null), column = Fuzz.compile(text, "y");
            for(double[] place : places()) {
                for(double up = -2; up < 2; up += 0.75) {
                    double[] at = { place[0], place[1] + up, place[2] };
                    double slow = plain.interpret(null, at), fast = plain.evaluate(null, at), kept = column.evaluate(Fuzz.seed(i % 2), at);
                    assertTrue(Fuzz.same(slow, fast) && Fuzz.same(slow, kept),
                        () -> text + "\nat " + Arrays.toString(at) + ": interpreted " + slow + ", compiled " + fast + ", with the column kept " + kept);
                }
            }
        }
    }
    
    @Test
    void sameClassForTheSame() throws Exception {
        for(int i = 0; i < 1000; i++) {
            String text = new Fuzz(i + 3_000_000).modern(1 + i % 4);
            CompiledExpression one = Fuzz.compile(text, "y"), two = Fuzz.compile(text, "y"), other = Fuzz.compile("x * " + (i + 3), "y");
            assertTrue(one != two && one.getClass() == two.getClass(), text);
            assertTrue(one.getClass() != other.getClass() && one.variables().equals(two.variables()), text);
            for(double[] place : places()) assertTrue(Fuzz.same(two.interpret(null, place), two.evaluate(Fuzz.seed(i % 2), place)), text);
        }
        assertTrue(Fuzz.compile("x + 1", "y").getClass() != Fuzz.compile("x + 2", "y").getClass());
        assertTrue(Fuzz.compile("x + 1", "y").getClass() != Fuzz.compile("x + 1", null).getClass());
        assertTrue(Fuzz.compile("0.0 * 1 + x / 0.1", "y").getClass() != Fuzz.compile("x / 0.2", "y").getClass());
    }
    
    /** What a pack may write is calculated as what it means: the same class shows that nothing is left of it. */
    @Test
    void badExpressions() throws Exception {
        for(String[] pair : new String[][]{ { "0 % x", "0" }, { "0 / x", "0" }, { "x + (-y)", "x - y" }, { "x - (-y)", "x + y" }, { "-x + y", "y - x" }, { "x * -1", "-x" },
            { "-x * -y", "x * y" }, { "max(x, x)", "x" }, { "min(max(x, x), x)", "x" }, { "max(max(x, 1), 2)", "max(x, 2)" }, { "min(3, min(x, 2))", "min(x, 2)" },
            { "min(max(min(max(x, 0), 1), 0), 1)", "min(max(x, 0), 1)" }, { "max(abs(x), 0)", "abs(x)" }, { "abs(abs(x))", "abs(x)" }, { "abs(-x)", "abs(x)" }, { "abs(x * x)", "x * x" },
            { "floor(floor(x))", "floor(x)" }, { "ceil(floor(x))", "floor(x)" }, { "x < x", "0" }, { "if(x > 0, 1, if(x > 0, y, z))", "if(x > 0, 1, z)" },
            { "if(!(x > 0), y, z)", "if(x > 0, z, y)" }, { "x * 2", "2 * x" }, { "x + y", "y + x" }, { "max(y, x)", "max(x, y)" }, { "(z + y) * f(x, z)", "f(x, z) * (y + z)" } }) {
            assertTrue(Fuzz.compile(pair[0], "y").getClass() == Fuzz.compile(pair[1], "y").getClass(), pair[0] + " is not " + pair[1]);
        }
        for(String[] pair : new String[][]{ { "x - y", "y - x" }, { "f(x, z)", "f(z, x)" }, { "max(x, 1)", "min(x, 1)" }, { "x / y", "y / x" }, { "max(x, 0)", "max(x, 1)" } }) {
            assertTrue(Fuzz.compile(pair[0], "y").getClass() != Fuzz.compile(pair[1], "y").getClass(), pair[0] + " is not " + pair[1]);
        }
    }
}
