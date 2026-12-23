package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.eval.tokenizer.ParseException;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.dynamic.KeyedContext;
import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.node.Statefulness;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;


/** What docs/examples.md shows. */
class ExamplesTest {
    record Seed(long key) implements KeyedContext {}
    
    private static List<String> blocks(String language) throws Exception {
        var found = Pattern.compile("```" + language + "\\R(.*?)```", Pattern.DOTALL).matcher(Files.readString(Path.of("docs/examples.md")));
        List<String> out = new ArrayList<>();
        while(found.find()) out.add(found.group(1));
        return out;
    }
    
    private static Scope scope() {
        Scope scope = new Scope();
        for(String name : List.of("x", "y", "z")) scope.addInvocationVariable(name);
        return scope;
    }
    
    /** Each one is a landscape: ground below, air above, and not flat between them. */
    @Test
    void terrains() throws Exception {
        List<String> blocks = blocks("rust");
        assertTrue(blocks.size() >= 20);
        for(String text : blocks) {
            CompiledExpression terrain = Fuzz.compile(text, "y");
            assertEquals(List.of(), terrain.warnings(), text);
            int lowest = 1000, highest = -1000;
            for(int x = -500; x < 500; x += 9) {
                for(int z = -500; z < 500; z += 9) {
                    assertTrue(terrain.evaluate(Fuzz.seed(5), x, 318, z) <= 0, "reaches the sky: " + text);
                    int top = 316;
                    while(top > -64 && terrain.evaluate(Fuzz.seed(5), x, top, z) <= 0) top -= 2;
                    lowest = Math.min(lowest, top);
                    highest = Math.max(highest, top);
                }
            }
            if(System.getProperty("show") != null) System.out.println(lowest + " to " + highest + "  " + text.lines().filter(l -> !l.startsWith("include")).findFirst().orElse(""));
            assertTrue(highest - lowest >= 8, "flat, " + lowest + " to " + highest + ": " + text);
        }
    }
    
    @Test
    void beforeAndAfterAreTheSame() throws Exception {
        CompiledExpression before = Fuzz.compile(blocks("rust").get(0), "y"), after = Fuzz.compile(blocks("rust").get(1), "y");
        for(int x = -900; x < 900; x += 13) assertEquals(before.evaluate(Fuzz.seed(3), x, 70, x * 0.7), after.evaluate(Fuzz.seed(3), x, 70, x * 0.7), 1e-9);
    }
    
    @Test
    void everyRecipeOfTheTable() throws Exception {
        var rows = Pattern.compile("^\\| `(\\w+\\(xyz.*?\\))`", Pattern.MULTILINE).matcher(Files.readString(Path.of("docs/examples.md")));
        int count = 0;
        while(rows.find()) {
            count++;
            assertTrue(Double.isFinite(Fuzz.compile("include \"recipes\"\n" + rows.group(1), "y").evaluate(Fuzz.seed(1), 10, 70, 20)));
        }
        assertEquals(10, count);
    }
    
    @Test
    void fromJava() throws Exception {
        Scope constants = new Scope();
        constants.addInvocationVariable("x");
        constants.create("height", 40);
        assertEquals(Math.sin(0.5) * 40, new Parser().parse("sin(x / 20) * height", constants).evaluate(10), 1e-9);
        
        Parser parser = new Parser().inner("y");
        Expression terrain = parser.parse("include \"recipes\"\nmesa(xyz, 70, 60, 220)", scope());
        Context seed = new Seed(1234);
        assertTrue(terrain.evaluate(seed, 5, -64, 9) > 0 && terrain.evaluate(seed, 5, 319, 9) < 0);
        
        CompiledExpression compiled = parser.compile("""
            let h = 64 + fbm(x / 180, z / 180, 4) * 30;
            out cave = 0.1 - abs(noise(x / 40, y / 30, z / 40));
            h - y
            """, scope());
        Map<String, Double> values = compiled.inspect(seed, 10, 70, 20);
        assertEquals(List.of("h", "cave"), List.copyOf(values.keySet()));
        assertEquals(values.get("h") - 70, compiled.evaluate(seed, 10, 70, 20), 1e-9);
        assertEquals(values.get("cave"), compiled.output("cave").evaluate(seed, 10, 70, 20), 1e-9);
        assertFalse(compiled.variable("h").dependsOn(1));
        assertEquals(List.of(), compiled.warnings());
        
        parser.registerFunction("river", new DynamicFunction() {
            @Override
            public int getArgNumber() { return 2; }
            
            @Override
            public double eval(double... args) { return Math.abs(Math.sin(args[0] / 90) * 40 - args[1]); }
            
            @Override
            public Statefulness statefulness() { return Statefulness.STATELESS; }
        });
        assertEquals(0, parser.parse("max(river(x, z) / 4, 60) - y", scope()).evaluate(seed, 0, 60, 8));
        assertEquals(6, new Parser().includes(path -> "fn twice(v) = v * 2;").parse("include \"mine.math\"; twice(3)").evaluate());
    }
    
    /** The message in the page is the one that comes. */
    @Test
    void error() throws Exception {
        String text = "let hill = fbm(x / 120, z / 120, 4) * 30;\n64 + hil - y";
        String message = assertThrows(ParseException.class, () -> new Parser().parse(text, scope())).getMessage();
        if(System.getProperty("show") != null) System.out.println("ERROR<<" + message + ">>");
        String page = Files.readString(Path.of("docs/examples.md")).replace("\r", "");
        for(String line : message.replace("\r", "").split("\n")) assertTrue(page.contains(line.stripTrailing()), message);
    }
}
