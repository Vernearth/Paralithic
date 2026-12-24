package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.eval.tokenizer.ParseException;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.lang.Definition;
import com.dfsek.paralithic.node.Statefulness;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;


class LanguageTest {
    private static double at(String text, double x, double y, double z) throws ParseException {
        try {
            CompiledExpression expression = Fuzz.compile(text, "y");
            double value = expression.evaluate(Fuzz.seed(7), x, y, z);
            assertEquals(expression.interpret(Fuzz.seed(7), x, y, z), value, 0, text);
            return value;
        } catch(ParseException e) {
            throw e;
        } catch(Exception e) {
            throw new IllegalStateException(e);
        }
    }
    
    private static void is(double expected, String text) throws ParseException {
        assertEquals(expected, at(text, 3, 5, -2), 1e-9, text);
    }
    
    private static void fails(String text, String... parts) {
        ParseException error = assertThrows(ParseException.class, () -> at(text, 0, 0, 0), text);
        for(String part : parts) assertTrue(error.getMessage().contains(part), text + "\nshould say: " + part + "\nsays: " + error.getMessage());
    }
    
    @Test
    void variablesAndBlocks() throws Exception {
        is(12, "let a = x + 1; let b = a * 2; b + a");
        is(12, "let a = x + 1\nlet b = a * 2\nb + a");
        is(12, "let a := x + 1, b := a * 2 in b + a");
        is(9, "var a = x; a += 1; a *= 2; a = a + 1; a");
        is(7, "let a = 1; let c = { let a = 5; a + 1 }; a + c");
        is(20, "let q = x; let q = q + 7; q * 2");
        is(1, "x = 3");
        fails("let a = 1; a = 2; a", "'a' can't change", "1:12");
        fails("let height = 3; heigth + 1", "Unknown variable: 'heigth'", "Did you mean 'height'?");
        fails("x + 1; 3", "does nothing");
        fails("let a = 1;", "There is no value at the end");
    }
    
    /** A pack from before the language had these words can have variables with their names. */
    @Test
    void wordsAsNames() throws Exception {
        for(String word : List.of("in", "step", "out", "for", "while", "var", "fn", "include", "let", "else", "smin", "clamp", "noise", "curve", "xyz", "vec3")) {
            Scope scope = new Scope();
            scope.addInvocationVariable(word);
            scope.create("k", 2);
            for(String text : List.of("%s", "%s * k + 1", "k + (%s)", "max(%s, k)", "if(%s > 1, %s, k)", "-%s + %s", "%s > 2 && %s < 9")) {
                String real = text.replace("%s", word);
                double v = switch(text) {
                    case "%s", "max(%s, k)", "if(%s > 1, %s, k)" -> 5;
                    case "%s * k + 1" -> 11;
                    case "k + (%s)" -> 7;
                    case "-%s + %s" -> 0;
                    default -> 1;
                };
                assertEquals(v, new Parser().parse(real, scope).evaluate(5), real);
            }
        }
    }
    
    @Test
    void numbersAndFunctionsWithOneName() throws Exception {
        is(Legacy.noise(3, 5) * 2, "let f = f(x, y); f + f(x, y)");
        is(10, "let clamp = clamp(50, 0, 5); clamp(9, 0, clamp) + clamp");
        is(4, "let max = 3; max(max, 4)");
        is(1, "let c = 1; c");
    }
    
    @Test
    void conditions() throws Exception {
        is(10, "x > 2 ? 10 : 20");
        is(3, "x > 5 ? 1 : x > 4 ? 2 : 3");
        is(10, "if x > 2 { 10 } else { 20 }");
        is(2, "if x < 0 { 1 } else if y > 4 { 2 } else { 3 }");
        is(10, "if(x > 2, 10, 20)");
        is(8, "var a = 1; if x > 2 { a = 8; } else { a = 9; } a");
        is(1, "var a = 1; if x < 2 { a = 8; } a");
        is(1, "!(x < 2) && z < 0");
        fails("if x > 2 { 10 }", "needs an else");
    }
    
    @Test
    void loops() throws Exception {
        is(10, "var s = 0; for i in 0..5 { s += i; } s");
        is(6, "var s = 0; for i in 0..5 step 2 { s += i; } s");
        is(4950, "var s = 0; for i in 0..100 { s += i; } s");
        is(3, "var s = 0; for i in 0..x { s += i; } s");
        is(8, "var a = 1; while a < y { a *= 2; } a");
        is(9, "var s = 0; for i in 0..3 { for j in 0..3 { s += 1; } } s");
        is(25, "var s = 0; for i in 0..y { for j in 0..y { s += 1; } } s");
        is(16, "var v = vec2(0, 0); for i in 0..4 { v += vec2(1, x); } sum(v)");
        fails("var s = 0; for i in 0..200 { for j in 0..300 { s += 1; } } s", "inside of another loop");
        is(1, "mod(-7, 4)");
        is(-3, "mod(1, -4)");
        fails("var s = 0; for i in 0..100000 { s += 1; } s", "The most is 10000");
    }
    
    @Test
    void functions() throws Exception {
        is(10, "fn f2(a) = a * a + 1; f2(x)");
        is(17, "fn g(a, b) { let c = a + b; c * 2 + 1 } g(x, y)");
        is(120, "fn factorial(n) = n <= 1 ? 1 : n * factorial(n - 1); factorial(5)");
        is(12, "fn twice(h, v) = h(h(v)); fn dbl(v) = v * 2; twice(dbl, x)");
        is(Math.sin(Math.sin(3)), "fn twice(h, v) = h(h(v)); twice(sin, x)");
        fails("fn r(n) = r(n + 1); r(x)", "calls itself without an end");
        fails("fn g(a) = a; g(1, 2)", "g(a) takes 1 argument(s), not 2");
        fails("smothstep(0, 1, x)", "Unknown function: 'smothstep'", "'smoothstep'");
        fails("var a = 1; fn g(v) { a = v; v } g(2)", "return the new value");
    }
    
    @Test
    void registeredFunctionsAreWrittenIn() throws Exception {
        Parser inner = new Parser();
        AtomicInteger calls = new AtomicInteger();
        DynamicFunction counted = new DynamicFunction() {
            @Override
            public double eval(double... args) {
                calls.incrementAndGet();
                return args[0] * 10;
            }
            
            @Override
            public int getArgNumber() {
                return 1;
            }
            
            @Override
            public Statefulness statefulness() {
                return Statefulness.CONTEXTUAL;
            }
        };
        inner.registerFunction("deep", counted);
        Definition definition = inner.define("deep(a) + b", List.of("a", "b"));
        Parser parser = new Parser();
        parser.registerFunction("deep", counted);
        parser.registerFunction("mine", new Definition.Source() {
            @Override
            public Definition definition() {
                return definition;
            }
            
            @Override
            public int getArgNumber() {
                return 2;
            }
            
            @Override
            public Statefulness statefulness() {
                return Statefulness.CONTEXTUAL;
            }
        });
        Scope scope = new Scope();
        scope.addInvocationVariable("x");
        assertEquals(31 + 32 + 30, parser.parse("mine(x, 1) + mine(x, 2) + deep(x)", scope).evaluate(3));
        assertEquals(1, calls.get(), "The same noise three times is calculated once");
        assertThrows(ParseException.class, () -> inner.define("a + x", List.of("a")));
    }
    
    @Test
    void vectors() throws Exception {
        is(5, "length(vec2(x, 4))");
        is(4, "vec3(1, 4, 9).y");
        is(4, "vec2(1, 4).z");
        is(4, "xyz.x + 1");
        is(1, "sum(xyz * vec3(1, 0, 1))");
        is(0, "dot(vec3(1, 0, 0), vec3(0, 1, 0))");
        is(1, "length(normalize(xyz))");
        is(1, "rotate(vec2(1, 0), 90).z");
        is(3, "max(vec3(1, 2, 3), 0).z");
        is(9, "max(1, 5, 9, 2)");
        fails("vec2(1, 2) + vec3(1, 2, 3)", "don't go together");
        fails("vec2(1, 2)", "The result has to be a number, and it is a vec2");
        fails("x.y", "'.y' is for vectors");
    }
    
    @Test
    void curves() throws Exception {
        is(15, "curve(0.5, [0: 10, 1: 20])");
        is(10, "curve(-3, [0: 10, 1: 20])");
        is(20, "curve(3, [0: 10, 1: 20])");
        is(15, "spline(0.5, [0: 10, 1: 20])");
        is(20, "spline(1, [0: 10, 1: 20, 2: 5])");
        is(10, "steps(0.99, [0: 10, 1: 20])");
        is(4, "curve(0.5, [0: x, 1: y])");
        is(30, "[10, 20, 30][2]");
        is(20, "[10, 20, 30][x - 2]");
        is(3, "pick(0.4, [x, y])");
        is(3, "len([1, 2, 3])");
        // Never above or below its points.
        for(double t = 0; t < 3; t += 0.01) {
            double v = at("spline(x, [0: 0, 1: 0, 1.2: 50, 3: 50])", t, 0, 0);
            assertTrue(v >= -1e-9 && v <= 50 + 1e-9, "at " + t + ": " + v);
        }
        fails("curve(x, [1: 0, 0: 1])", "go up");
    }
    
    @Test
    void shapes() throws Exception {
        assertEquals(-5, at("sphere(xyz, 5)", 0, 0, 0), 1e-9);
        assertEquals(5, at("sphere(xyz, 5)", 10, 0, 0), 1e-9);
        assertEquals(-2, at("box(xyz, vec3(2, 3, 4))", 0, 0, 0), 1e-9);
        assertEquals(1, at("box(xyz, vec3(2, 3, 4))", 3, 0, 0), 1e-9);
        assertEquals(-2, at("torus(xyz, 10, 2)", 10, 0, 0), 1e-9);
        assertEquals(8, at("torus(xyz, 10, 2)", 0, 0, 0), 1e-9);
        assertEquals(-1, at("capsule(xyz, vec3(0, 0, 0), vec3(0, 10, 0), 1)", 0, 5, 0), 1e-9);
        assertTrue(at("cone(xyz, 5, 10)", 0, -5, 0) < 0 && at("cone(xyz, 5, 10)", 0, 1, 0) > 0 && at("cone(xyz, 5, 10)", 4, -2, 0) > 0);
        assertEquals(-5, at("sphere(repeat(xyz, 100), 5)", 300, 0, -200), 1e-9);
        assertEquals(at("sphere(around(xyz, 6) - vec3(20, 0, 0), 3)", 20, 0, 0),
            at("sphere(around(xyz, 6) - vec3(20, 0, 0), 3)", 20 * Math.cos(Math.PI / 3), 0, 20 * Math.sin(Math.PI / 3)), 1e-9);
        assertTrue(at("smin(1, 1, 0.5)", 0, 0, 0) < 1);
        assertEquals(1, at("solid(sphere(xyz, 5), 2)", 0, 0, 0), 1e-9);
    }
    
    @Test
    void space() throws Exception {
        is(4, "at(x, x + 1, z)");
        is(103, "warp(x, 100, 0)");
        is(5 + 10, "warp(y, 0, 10, 0)");
        is(2, "grad(x * 2 + z * 5).x");
        is(5, "grad(x * 2 + z * 5, 4).z");
        is(5, "slope(x * 3 + z * 4)");
        // f(x + 1) is another place of the same noise.
        assertEquals(at("f(x, z)", 4, 0, 2), at("at(f(x, z), x + 1, z)", 3, 0, 2));
        assertEquals(at("var s = 0; for i in 0..200 { s += f(x + i, z); } s", 4, 0, 2),
            at("let l = { var s = 0; for i in 0..200 { s += f(x + i, z); } s }; at(l, x + 1, z)", 3, 0, 2), 1e-9);
        // At the corners it is exact, and between them it is straight.
        assertEquals(at("f(x, z)", 8, 0, -16), at("lowres(f(x, z), 8)", 8, 3, -16), 1e-12);
        assertEquals((at("f(x, z)", 8, 0, 0) + at("f(x, z)", 16, 0, 0)) / 2, at("lowres(f(x, z), 8)", 12, 0, 0), 1e-12);
        assertEquals((at("f(x, y)", 8, 4, 0) + at("f(x, y)", 8, 8, 0)) / 2, at("lowres(f(x, y), 8, 4)", 8, 6, 0), 1e-12);
    }
    
    @Test
    void noises() throws Exception {
        double most = 0, sum = 0;
        for(int i = 0; i < 20000; i++) {
            double v = at("noise(x, z)", i * 0.37, 0, i * 0.11);
            most = Math.max(most, Math.abs(v));
            sum += v;
        }
        assertTrue(most > 0.6 && most <= 1.01, "noise reaches " + most);
        assertTrue(Math.abs(sum / 20000) < 0.03);
        for(String text : List.of("noise(x, y, z)", "fbm(x, z, 5)", "fbm(xyz, 4)", "erosion(x, z, 0.5, 0.2, 3)")) {
            for(int i = 0; i < 500; i++) assertTrue(Math.abs(at(text, i * 0.37, i * 0.2, i * 0.11)) <= 1.1, text);
        }
        for(String text : List.of("ridged(x, z, 4)", "billow(x, z, 4)", "random(x, z)", "hash(x)", "cellValue(x, z, 1)", "cellDistance(x, z, 1) / 1.5", "cellEdge(x, z, 1)")) {
            for(int i = 0; i < 500; i++) {
                double v = at(text, i * 0.37 - 50, 0, i * 0.11);
                assertTrue(v >= -1e-9 && v <= 1.1, text + " is " + v);
            }
        }
        // Another seed is another noise, and noise has no jumps between its squares.
        CompiledExpression noise = Fuzz.compile("noise(x, z)", "y");
        assertNotEquals(noise.evaluate(Fuzz.seed(1), 0.5, 0, 0.5), noise.evaluate(Fuzz.seed(2), 0.5, 0, 0.5));
        assertEquals(noise.evaluate(Fuzz.seed(1), 1 - 1e-9, 0, 0.5), noise.evaluate(Fuzz.seed(1), 1 + 1e-9, 0, 0.5), 1e-6);
        // The border of a cell is halfway between its point and the next.
        assertEquals(0, at("cellEdge(x, z, 0)", 1, 0, 0.5), 1e-9);
        assertEquals(0.5, at("cellEdge(x, z, 0)", 0.5, 0, 0.5), 1e-9);
    }
    
    @Test
    void outputsAndTools() throws Exception {
        CompiledExpression expression = Fuzz.compile("let h = f(x, z) * 10; out cave = h > 3; out river = |h| < 1; h - y", "y");
        assertEquals(java.util.Set.of("cave", "river"), expression.outputs());
        assertEquals(1, expression.output("cave").evaluate(null, 0.1, 0, 0) + expression.output("cave").evaluate(null, 4, 0, 0), 1);
        Map<String, Double> values = expression.inspect(null, 1, 2, 3);
        assertEquals(Legacy.noise(1, 3) * 10, values.get("h"));
        assertEquals(List.of("h", "cave", "river"), List.copyOf(values.keySet()));
        assertTrue(expression.costs(null, CompatibilityTest.places()).containsKey("h"));
        assertFalse(expression.variable("h").dependsOn(1));
        assertTrue(expression.dependsOn(1));
        assertEquals(1, Fuzz.compile("x-2^2", null).warnings().size());
        assertEquals(0, Fuzz.compile("x - 2^2", null).warnings().size());
    }
    
    /** Two storeys of include "caves": nearly all of their room is one place, that a player can walk through, and it leads to the sky. */
    @Test
    void caves() throws Exception {
        String at = "include \"caves\"\n";
        int side = 600, step = 2;
        String[] floors = { "caveFloor(vec3(x, 0, z), 30, -20, 220)", "caveFloor(vec3(x, 0, z), -20, -20, 220)", "caveMouthFloor(vec3(x, 0, z), 30, 220, 80)" };
        String[] roofs = { "caveRoof(vec3(x, 0, z), 30, 220, 10, 9)", "caveRoof(vec3(x, 0, z), -20, 220, 14, 12)", "caveMouthRoof(vec3(x, 0, z), 220)" };
        double[][] low = new double[3][side * side], high = new double[3][side * side];
        for(int s = 0; s < 3; s++) {
            CompiledExpression floor = Fuzz.compile(at + floors[s], "x"), roof = Fuzz.compile(at + roofs[s], "x");
            for(int i = 0; i < side * side; i++) {
                double x = (i / side) * step, z = (i % side) * step;
                low[s][i] = floor.evaluate(Fuzz.seed(5), x, 0, z);
                high[s][i] = roof.evaluate(Fuzz.seed(5), x, 0, z);
                assertTrue(Double.isFinite(low[s][i]) && Double.isFinite(high[s][i]));
            }
        }
        int[] net = new int[3 * side * side];
        int all = 0, biggest = 0, nets = 0;
        boolean sky = false;
        for(int s = 0; s < 3; s++) for(int i = 0; i < side * side; i++) if(high[s][i] - low[s][i] > 2) all++;
        java.util.ArrayDeque<Integer> next = new java.util.ArrayDeque<>();
        for(int first = 0; first < net.length; first++) {
            if(net[first] != 0 || !(high[first / (side * side)][first % (side * side)] - low[first / (side * side)][first % (side * side)] > 2)) continue;
            int size = 0;
            boolean out = false;
            net[first] = ++nets;
            next.add(first);
            while(!next.isEmpty()) {
                int here = next.poll(), s = here / (side * side), i = here % (side * side);
                size++;
                if(s == 2 && low[s][i] > 78) out = true;
                for(int t = 0; t < 3; t++) for(int d = 0; d < 5; d++) {
                    int x = i / side + (d == 1 ? 1 : d == 2 ? -1 : 0), z = i % side + (d == 3 ? 1 : d == 4 ? -1 : 0);
                    if(x < 0 || z < 0 || x >= side || z >= side) continue;
                    int j = x * side + z, there = t * side * side + j;
                    if(net[there] != 0 || !(high[t][j] - low[t][j] > 2) || Math.abs(low[t][j] - low[s][i]) > step + 0.6) continue;
                    if(Math.min(high[t][j], high[s][i]) - Math.max(low[t][j], low[s][i]) < 2) continue;
                    net[there] = nets;
                    next.add(there);
                }
            }
            if(size > biggest) {
                biggest = size;
                sky = out;
            }
        }
        assertTrue(biggest > all * 0.97, "one network has " + 100.0 * biggest / all + "% of the room");
        assertTrue(sky, "no way out");
    }
    
    /** Every landscape has ground below, air above, and something that is not flat between them. */
    @Test
    void recipes() throws Exception {
        for(String recipe : List.of("hills(xyz, 70, 20, 200)", "mesa(xyz, 70, 60, 220)", "canyon(xyz, 110, 70, 30)", "fjord(xyz, 63, 110, 70)", "karst(xyz, 66, 70, 60)",
            "archipelago(xyz, 63, 50, 260)", "volcano(xyz, 68, 120, 130)", "floatingIslands(xyz, 160, 150, 50)", "overhangCliff(xyz, 66, 60, 18)", "naturalArch(xyz, 68, 26, 7)")) {
            CompiledExpression expression = Fuzz.compile("include \"recipes\"\n" + recipe, "y");
            double lowest = 1000, highest = -1000;
            int columns = 0, holes = 0;
            for(int x = 0; x < 900; x += 15) {
                for(int z = 0; z < 900; z += 15) {
                    double top = -1000;
                    boolean ground = false, air = false;
                    for(int y = 300; y >= -60; y -= 4) {
                        double v = expression.evaluate(Fuzz.seed(5), x, y, z);
                        assertTrue(Double.isFinite(v), recipe);
                        if(v > 0 && top < -999) top = y;
                        if(ground && v <= 0) air = true;
                        ground |= v > 0;
                        if(y >= 296) assertTrue(v <= 0, recipe + " reaches the sky");
                    }
                    if(air) holes++;
                    if(top > -999) {
                        columns++;
                        lowest = Math.min(lowest, top);
                        highest = Math.max(highest, top);
                    }
                }
            }
            if(System.getProperty("show") != null) System.out.println(recipe + ": " + lowest + " to " + highest + ", ground in " + columns + " of 3600, open below in " + holes + ", " + expression.operations() + " operations");
            assertTrue(columns > 200 && highest - lowest >= 12, recipe + " is flat or empty: " + lowest + " to " + highest + " in " + columns);
        }
    }
    
    /** The examples of docs/language.md work, and every function it names exists. */
    @Test
    void documentation() throws Exception {
        String text = java.nio.file.Files.readString(java.nio.file.Path.of("docs/language.md"));
        var blocks = java.util.regex.Pattern.compile("```rust\\R(.*?)```", java.util.regex.Pattern.DOTALL).matcher(text);
        int count = 0;
        while(blocks.find()) {
            count++;
            for(double y = -60; y < 200; y += 37) assertTrue(Double.isFinite(at(blocks.group(1), 31, y, -77)), blocks.group(1));
        }
        assertTrue(count >= 10);
        java.util.Set<String> all = com.dfsek.paralithic.lang.Language.functions();
        List<String> missing = all.stream().filter(name -> !text.matches("(?s).*\\b" + name + "\\b.*")).toList();
        assertEquals(List.of(), missing, "not in the documentation");
    }
    
    /** A pack with a lerp of its own, with other arguments: both work, and what comes with the language uses its own. */
    @Test
    void packFunctionsWithNamesOfTheLibrary() throws Exception {
        Parser parser = new Parser();
        for(String name : List.of("lerp", "fbm", "smoothstep")) {
            Definition definition = new Parser().define("a + b + c + d + e", List.of("a", "b", "c", "d", "e"));
            parser.registerFunction(name, new Definition.Source() {
                @Override
                public Definition definition() {
                    return definition;
                }
                
                @Override
                public int getArgNumber() {
                    return 5;
                }
                
                @Override
                public Statefulness statefulness() {
                    return Statefulness.STATELESS;
                }
            });
        }
        Scope scope = new Scope();
        for(String name : List.of("x", "y", "z")) scope.addInvocationVariable(name);
        assertEquals(15, parser.parse("lerp(1, 2, 3, 4, 5)", scope).evaluate(0, 0, 0));
        assertEquals(1.5, parser.parse("lerp(1, 2, 0.5)", scope).evaluate(0, 0, 0));
        String fjord = "include \"recipes\"; fjord(xyz, 63, 110, 70)";
        assertEquals(Fuzz.compile(fjord, "y").evaluate(Fuzz.seed(1), 9, 70, 30), parser.parse(fjord, scope).evaluate(Fuzz.seed(1), 9, 70, 30));
        assertTrue(assertThrows(ParseException.class, () -> parser.parse("lerp(1, 2)", scope)).getMessage().contains("takes 5"));
    }
    
    @Test
    void includes() throws Exception {
        Map<String, String> files = Map.of("a.math", "include \"b.math\"; fn plus(v) = v + ONE;", "b.math", "let ONE = 1;", "bad.math", "fn q(v) = v +;");
        Parser parser = new Parser().includes(path -> {
            if(!files.containsKey(path)) throw new java.io.IOException("there is no such file");
            return files.get(path);
        });
        assertEquals(4, parser.parse("include \"a.math\"; include \"b.math\"; plus(3)").evaluate());
        assertTrue(assertThrows(ParseException.class, () -> parser.parse("include \"no.math\"; 1")).getMessage().contains("no such file"));
        assertTrue(assertThrows(ParseException.class, () -> parser.parse("include \"bad.math\"; 1")).getMessage().contains("In \"bad.math\""));
    }
    
    /** A column asks for the noise of its x and z once. */
    @Test
    void columnsAreKept() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Parser parser = new Parser().inner("y");
        parser.registerFunction("n", new DynamicFunction() {
            @Override
            public double eval(double... args) {
                throw new UnsupportedOperationException();
            }
            
            @Override
            public double eval(Context context, double... args) {
                calls.incrementAndGet();
                return args[0] * 3 + args[1];
            }
            
            @Override
            public int getArgNumber() {
                return 2;
            }
            
            @Override
            public Statefulness statefulness() {
                return Statefulness.CONTEXTUAL;
            }
        });
        Scope scope = new Scope();
        for(String name : List.of("x", "y", "z")) scope.addInvocationVariable(name);
        Expression expression = parser.parse("let h = n(x, z); let far = n(x + 100, z); y < h ? h - y : (h - y) * far", scope);
        for(int y = 0; y < 100; y++) expression.evaluate(Fuzz.seed(1), 20, y, 5);
        assertEquals(2, calls.get(), "one for h, one for far");
        expression.evaluate(Fuzz.seed(2), 20, 0, 5);
        assertEquals(3, calls.get(), "another seed is another h, and far is not needed there");
        // Without a seed that can be compared nothing is kept.
        expression.evaluate(new Context() {
        }, 20, 1, 5);
        expression.evaluate(new Context() {
        }, 20, 2, 5);
        assertEquals(5, calls.get());
    }
    
    /** A noise times 0 is not calculated. */
    @Test
    void masksSkipTheNoise() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Parser parser = new Parser();
        parser.registerFunction("n", new DynamicFunction() {
            @Override
            public double eval(double... args) {
                calls.incrementAndGet();
                return args[0] + 10;
            }
            
            @Override
            public int getArgNumber() {
                return 1;
            }
            
            @Override
            public Statefulness statefulness() {
                return Statefulness.CONTEXTUAL;
            }
        });
        Scope scope = new Scope();
        scope.addInvocationVariable("x");
        for(String text : List.of("1 - |n(x)| * 100 * max(0, min(x, 5 - x))", "n(x) * clamp(x / 3, 0, 1)", "n(x) * (x > 2)", "n(x) * if(x > 2, 4, 0)")) {
            Expression expression = parser.parse(text, scope);
            calls.set(0);
            expression.evaluate(-3);
            assertEquals(0, calls.get(), text);
            expression.evaluate(3);
            assertEquals(1, calls.get(), text);
        }
    }
    
    /** Thousands of operations: more than a Java method can have and still be compiled. */
    @Test
    void large() throws Exception {
        StringBuilder text = new StringBuilder("var s = 0;\n");
        for(int i = 0; i < 1500; i++) text.append("s = s * 0.9 + f(x + ").append(i).append(", s) * (y > ").append(i % 70).append(" ? z : ").append(i).append(");\n");
        text.append("s");
        at(text.toString(), 1, 30, 2);
        fails("fn b(n) = n <= 0 ? x : b(n - 1) * y + b(n - 1.5) + n; b(60)", "gets too big");
    }
}
