package com.dfsek.paralithic;

import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.lang.Language;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;


/** Alone, since the folder and the classes in memory are the same for all tests. */
@Isolated
class StoreTest {
    // ---- classes in a folder
    
    private static List<String> texts() {
        List<String> texts = new java.util.ArrayList<>(List.of("f(x, z) + noise(x / 9, z / 9)", "curve(x, [0: 1, 5: 9]) + path(x, z, [[0, 0], [9, 9]])", "lowres(f(x, z), 4) + lowres(f(x, z), 8) - y",
            "fbm(x / 80, z / 80, 4) * sin(x) - y", "3"));
        for(int i = 0; i < 250; i++) texts.add(new Fuzz(9_000_000 + i).modern(1 + i % 4));
        return texts;
    }
    
    private static double[] values(boolean fresh, List<CompiledExpression> keep) throws Exception {
        List<String> texts = texts();
        double[] out = new double[texts.size() * CompatibilityTest.places().length];
        int at = 0;
        for(String text : texts) {
            CompiledExpression expression = FeatureTest.compile(text);
            keep.add(expression);
            for(double[] place : CompatibilityTest.places()) out[at++] = expression.evaluate(Fuzz.seed(2), place);
        }
        return out;
    }
    
    /** Forgets every class that is in memory, so that the next one comes from the folder. */
    private static void forget() throws Exception {
        var known = Class.forName("com.dfsek.paralithic.lang.Shared").getDeclaredField("KNOWN");
        known.setAccessible(true);
        ((java.util.Map<?, ?>) known.get(null)).clear();
    }
    
    @Test
    void stored(@TempDir Path folder) throws Exception {
        List<CompiledExpression> keep = new java.util.ArrayList<>();
        forget();
        double[] plain = values(true, keep);
        try {
            Language.store(folder);
            forget();
            double[] first = values(true, keep);
            long size = size(folder);
            assertTrue(size > 200_000, size + " bytes");
            Language.store(folder);
            forget();
            double[] second = values(true, keep);
            assertEquals(size, size(folder));
            Language.store(null);
            // Broken files: made again, and right.
            Random random = new Random(1);
            List<Path> all;
            try(var list = Files.list(folder)) {
                all = list.toList();
            }
            double[] third = null;
            for(int round = 0; round < 4; round++) {
                byte[] bytes = Files.readAllBytes(all.getFirst());
                if(round % 2 == 0) bytes[random.nextInt(bytes.length)] ^= 4;
                else bytes = Arrays.copyOf(bytes, random.nextInt(bytes.length));
                Files.write(all.getFirst(), bytes);
                Language.store(folder);
                forget();
                third = values(true, keep);
                // All of it is there again.
                assertEquals(size, size(folder));
                Language.store(null);
            }
            Language.store(folder);
            for(int i = 0; i < plain.length; i++) {
                assertTrue(Fuzz.same(plain[i], first[i]) && Fuzz.same(plain[i], second[i]) && Fuzz.same(plain[i], third[i]), "value " + i);
            }
            // The same shape with other functions.
            forget();
            assertEquals(0, FeatureTest.compile("f(x, z) - f(x, z + 0 * y)").evaluate(null, 3, 1, 4), 1e-9);
        } finally {
            Language.store(null);
        }
    }
    
    private static long size(Path folder) throws Exception {
        try(var list = Files.list(folder)) {
            return Files.size(list.findFirst().orElseThrow());
        }
    }
}
