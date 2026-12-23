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
}
