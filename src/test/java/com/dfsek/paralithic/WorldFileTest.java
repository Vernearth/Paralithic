package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.eval.tokenizer.ParseException;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.dynamic.ImplicitFunction;
import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.lang.Definition;
import com.dfsek.paralithic.lang.RegionProgram;
import com.dfsek.paralithic.lang.Words;
import com.dfsek.paralithic.lang.WorldFile;
import com.dfsek.paralithic.node.Statefulness;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.DoubleBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;


class WorldFileTest {
    private static final Context CONTEXT = new Context() {
    };
    private static final List<String> BIOMES = List.of("PLAINS", "OCEAN", "SNOW"), PLANTS = List.of("REEDS", "FERN", "OCEAN");

    /** What a map is for who calls it. */
    record Place(DoubleBinaryOperator value) implements ImplicitFunction {
        @Override
        public List<String> implicit() {
            return List.of("x", "z");
        }

        @Override
        public double eval(double... args) {
            return value.applyAsDouble(args[0], args[1]);
        }

        @Override
        public double eval(Context context, double... args) {
            return eval(args);
        }

        @Override
        public int getArgNumber() {
            return 2;
        }

        @Override
        public Statefulness statefulness() {
            return Statefulness.CONTEXTUAL;
        }
    }

    record Written(Definition definition) implements Definition.Source {
        @Override
        public int getArgNumber() {
            return definition.parameters().size();
        }

        @Override
        public Statefulness statefulness() {
            return Statefulness.CONTEXTUAL;
        }
    }

    private static final Words WORDS = new Words() {
        @Override
        public Map<String, Integer> things(String name) {
            Map<String, Integer> out = new LinkedHashMap<>();
            if(BIOMES.contains(name)) out.put("biome", BIOMES.indexOf(name));
            if(PLANTS.contains(name)) out.put("plant", PLANTS.indexOf(name) + 10);
            if(name.equals("nexo:note:12")) out.put("biome", 12);
            if(name.equals("biome.plants")) out.put("plant", 99);
            return out;
        }

        @Override
        public Value value(String name) {
            return name.equals("biome") ? new Value(null, "biome") : name.equals("slope") ? new Value(new Place((x, z) -> x / 10), null) : null;
        }

        @Override
        public Naming naming(String name) {
            return !name.equals("biomeDistance") ? null : new Naming() {
                @Override
                public int place() {
                    return 0;
                }

                @Override
                public DynamicFunction with(String name, int numbers) {
                    if(!BIOMES.contains(name)) throw new IllegalArgumentException("There is no biome '" + name + "'");
                    return new Place((x, z) -> BIOMES.indexOf(name) * 100 + x);
                }
            };
        }

        @Override
        public String explain(String name) {
            return name.equals("surface") ? "'surface' is not known yet here" : null;
        }

        @Override
        public Collection<String> names() {
            return BIOMES;
        }
    };

    private static Parser parser() {
        Parser parser = new Parser().words(WORDS);
        parser.registerFunction("cold", new Place((x, z) -> x + z / 1000));
        return parser;
    }

    private static Scope scope(String... names) {
        Scope scope = new Scope();
        for(String name : names) scope.addInvocationVariable(name);
        return scope;
    }

    private static WorldFile file(String text) throws ParseException {
        return parser().world(text);
    }

    private static CompiledExpression first(String text) throws ParseException {
        WorldFile.Part part = file(text).parts().get(0);
        boolean section = part instanceof WorldFile.Section;
        return parser().compile(part, section ? scope("x", "z", "biome") : scope("x", "z"), section ? "biome" : null);
    }

    private static double at(String section, double x, double z) throws ParseException {
        return first("biome {\n" + section + "\n}").evaluate(CONTEXT, x, z, 1);
    }

    private static String error(String text) {
        return assertThrows(ParseException.class, () -> first(text)).getMessage();
    }

    private static void contains(String text, String... parts) {
        for(String part : parts) assertTrue(text.contains(part), text);
    }

    @Test
    void readsEveryPart() throws ParseException {
        var parts = file("""
            # the land
            let k = 2
            fn twice(a) = a * k
            map height = twice(x)   // comment
            map smooth every 8 = height
            region soft 512 step 4 { grid h = height; h }
            biome { PLAINS }
            ground { PLAINS }
            ground 20 { PLAINS }
            ground caves { PLAINS }
            plants { REEDS }
            plants flora { }
            """).parts();
        assertEquals(List.of("Map", "Map", "Region", "Section", "Section", "Section", "Section", "Section", "Section"), parts.stream().map(p -> p.getClass().getSimpleName()).toList());
        assertEquals(8, ((WorldFile.Map) parts.get(1)).every());
        assertEquals(1, ((WorldFile.Map) parts.get(0)).every());
        assertEquals("smooth", parts.get(1).name());
        assertEquals(512, ((WorldFile.Region) parts.get(2)).size());
        assertEquals("20", ((WorldFile.Section) parts.get(5)).argument());
        assertEquals("caves", ((WorldFile.Section) parts.get(6)).argument());
        assertNull(((WorldFile.Section) parts.get(7)).argument());
        assertEquals("flora", ((WorldFile.Section) parts.get(8)).argument());
        assertEquals(4, parts.get(0).line());
        assertEquals(6, parser().compile(parts.get(0), scope("x", "z"), null).evaluate(CONTEXT, 3, 0));
    }

    @Test
    void readsSites() throws ParseException {
        var parts = file("map height = x\nsites castle 900 wide 60 steep 9 = height when height > 70 && z > 0\nsites camp 300 wide 20 = height").parts();
        var castle = (com.dfsek.paralithic.lang.WorldFile.Sites) parts.get(1);
        assertEquals("castle", castle.name());
        assertEquals(900, castle.cell());
        assertEquals(60, castle.wide());
        assertEquals(9, castle.steep());
        assertNotNull(castle.when());
        var camp = (com.dfsek.paralithic.lang.WorldFile.Sites) parts.get(2);
        assertEquals(12, camp.steep());
        assertNull(camp.when());
        contains(error("sites castle 900 = x"), "as wide 60");
        contains(error("sites castle 100 wide 60 = x"), "at most 50 wide");
        contains(error("sites castle 20 wide 6 = x"), "64 to 8192");
        contains(error("sites castle 900 wide 60 x"), "after sites castle");
    }

    @Test
    void crlfAndComments() throws ParseException {
        assertEquals(1, at("if x > 0 { OCEAN } // sea\r\n# more\r\nelse { PLAINS }\r", 5, 0));
        assertTrue(file("").parts().isEmpty());
        assertTrue(file("\r\n# nothing\r\n").parts().isEmpty());
        contains(error("biome { }"), "Expected an expression");
    }

    @Test
    void namesAreNumbersOfTheTable() throws ParseException {
        String text = "if x > 0 { OCEAN } else if z > 0 { SNOW } else { PLAINS }";
        assertEquals(1, at(text, 1, 0));
        assertEquals(2, at(text, 0, 1));
        assertEquals(0, at(text, 0, 0));
        assertEquals(2, at("pick(x, [PLAINS, OCEAN, SNOW])", 2, 0));
        assertEquals(2, at("fn cover(b) = b == OCEAN ? SNOW : b\ncover(biome)", 0, 0));
        assertEquals(2, at("var b = PLAINS; if x > 0 { b = SNOW; } b", 1, 0));
    }

    @Test
    void namesOnlyCompare() {
        contains(error("biome { OCEAN + 1 }"), "'+'", "biome");
        contains(error("biome { if OCEAN < SNOW { OCEAN } else { SNOW } }"), "'<'");
        contains(error("biome { x }"), "has to be a biome", "a number");
        contains(error("map a = OCEAN"), "has to be a number", "a biome");
        contains(error("biome { REEDS }"), "has to be a biome", "a plant");
        contains(error("biome { if biome == REEDS { OCEAN } else { SNOW } }"), "a biome", "a plant");
    }

    @Test
    void wrongNames() {
        contains(error("biome { OCEEN }"), "Unknown", "Did you mean 'OCEAN'?");
        contains(error("biome {\n  if surface > 3 { OCEAN } else { PLAINS } }"), "'surface' is not known yet here", "2:");
        contains(error("map a = biomeDistance(OCEEN)"), "There is no biome 'OCEEN'");
        contains(error("map a = biomeDistance(3)"), "name");
        contains(error("biome { if x > 0 { OCEAN } }"), "else");
        contains(error("map x = 3"), "x");
        contains(error("map a = 1\nmap a = 2"), "'a'", "twice");
        contains(error("while x { }"), "map", "biome");
    }

    @Test
    void theSameNameForTwoKinds() throws ParseException {
        // OCEAN is a biome and a plant.
        assertEquals(1, at("biome == OCEAN ? OCEAN : SNOW", 0, 0));
        var set = parser().places(file("plants { if biome == OCEAN { OCEAN } }").parts().get(0), scope("x", "z", "biome"), "plant");
        assertEquals(List.of(12), set.at(CONTEXT, 0, 0, 1));
    }

    @Test
    void declaredNameWins() throws ParseException {
        CompiledExpression expression = parser().compile("let OCEAN = 5; OCEAN + x", scope("x"));
        assertEquals(6, expression.evaluate(CONTEXT, 1));
        contains(String.join("\n", expression.warnings()), "'OCEAN'", "biome");
        contains(String.join("\n", parser().compile("let cold = 5; cold + x", scope("x")).warnings()), "'cold'");
    }

    @Test
    void quotedNames() throws ParseException {
        assertEquals(12, at("\"nexo:note:12\"", 0, 0));
        assertThrows(ParseException.class, () -> new Parser().compile("\"stone\"", scope("x")));
    }

    @Test
    void valuesOfThePlace() throws ParseException {
        assertEquals(3.5, first("map a = cold + slope").evaluate(CONTEXT, 3, 200), 1e-12);
        assertEquals(10, first("map a = cold(10, 0)").evaluate(CONTEXT, 3, 0));
        assertEquals(6, first("map a = at(cold, x + 3, z)").evaluate(CONTEXT, 3, 0));
        assertEquals(3, first("fn f(x) = cold\nmap a = f(100)").evaluate(CONTEXT, 3, 0), "a parameter with the name x does not move a map");
        assertEquals(103, first("map a = biomeDistance(OCEAN)").evaluate(CONTEXT, 3, 0));
        assertEquals(109, first("map a = biomeDistance(OCEAN, 9, z)").evaluate(CONTEXT, 3, 0));
        // Written into another expression, the place is the one it is called for.
        Parser inner = parser(), outer = parser();
        outer.registerFunction("land", new Written(inner.define("cold * 2", List.of("x", "z"))));
        assertEquals(20, outer.compile("land(10, 0)", scope("x", "z")).evaluate(CONTEXT, 3, 0));
        assertEquals(1, first("map a = cold").dynamics().size());
        assertEquals(0, first("let b = cold\nmap a = 3").dynamics().size());
    }

    @Test
    void aSharedLetCanBeForLater() throws ParseException {
        // It uses the biome, which a map does not have.
        WorldFile file = file("let sea = biome == OCEAN\nmap a = x\nbiome { if sea { SNOW } else { PLAINS } }");
        assertEquals(4, parser().compile(file.parts().get(0), scope("x", "z"), null).evaluate(CONTEXT, 4, 0));
        assertEquals(2, parser().compile(file.parts().get(1), scope("x", "z", "biome"), "biome").evaluate(CONTEXT, 4, 0, 1));
        file.check();
        WorldFile wrong = file("let sea = oops\nmap a = x");
        parser().compile(wrong.parts().get(0), scope("x", "z"), null);
        contains(assertThrows(ParseException.class, wrong::check).getMessage(), "oops");
    }

    /** What is kept for a column has to be right when depth, biome or y change, and when the column itself does. */
    @Test
    void groundKeepsItsColumn() throws ParseException {
        CompiledExpression ground = parser().compile(file("""
            ground {
              let wide = sin(x / 7) * cos(z / 9) + sqrt(abs(x * z)) + exp(sin(x + z))
              let deep = wide * 3 + sin(y / 5) + sqrt(abs(wide)) * depth
              depth < 2 && wide > 4 ? floor(deep) : biome == SNOW ? floor(wide * 10) : floor(deep * wide)
            }
            """).parts().get(0), scope("x", "y", "z", "depth", "biome"), null);
        com.dfsek.paralithic.functions.dynamic.KeyedContext keyed = () -> 4;
        var random = new java.util.Random(3);
        for(int i = 0; i < 4000; i++) {
            double x = random.nextInt(3), z = random.nextInt(3), y = random.nextInt(60), depth = random.nextInt(5), biome = random.nextInt(4);
            assertEquals(ground.evaluate(CONTEXT, x, y, z, depth, biome), ground.evaluate(keyed, x, y, z, depth, biome));
        }
    }

    private static List<Integer> placed(String text, double x, double z) throws ParseException {
        return parser().places(file("plants {\n" + text + "\n}").parts().get(0), scope("x", "z", "biome"), "plant").at(CONTEXT, x, z, 1);
    }

    @Test
    void placesInOrder() throws ParseException {
        String text = """
            FERN
            if x > 0 {
              REEDS
              if z > 0 { FERN } else { biome.plants }
            }
            let near = x > 5
            if near { REEDS; REEDS }
            biome.plants
            """;
        assertEquals(List.of(11, 99), placed(text, 0, 0));
        assertEquals(List.of(11, 10, 99, 99), placed(text, 1, 0));
        assertEquals(List.of(11, 10, 11, 10, 10, 99), placed(text, 6, 1));
        assertEquals(List.of(), placed("", 0, 0));
        assertEquals(List.of(10, 10, 10), placed("for i in 0..3 { REEDS }", 0, 0));
        assertEquals(List.of(11), placed("x > 0 ? REEDS : FERN", 0, 0));
        assertEquals(60, placed("for i in 0..60 { if x > i { REEDS } }", 100, 0).size());
    }

    @Test
    void placesInsideOfALoop() {
        contains(assertThrows(ParseException.class, () -> placed("for i in 0..200 { REEDS }", 0, 0)).getMessage(), "loop");
        contains(assertThrows(ParseException.class, () -> placed("x + 1", 0, 0)).getMessage(), "plant");
    }

    private static RegionProgram region(String text) throws ParseException {
        WorldFile file = file(text);
        return parser().region((WorldFile.Region) file.parts().get(file.parts().size() - 1), scope("x", "z"));
    }

    @Test
    void regionReadsThePreviousGrid() throws ParseException {
        // Both writes of a round read what the round before left, whatever the order of the cells.
        RegionProgram region = region("region a 64 step 4 { grid h = x; repeat 3 { h = h[1, 0] } h }");
        double[] values = region.run(CONTEXT, 64, 128);
        assertEquals(17, region.side());
        assertEquals(64 + 3 * 4, values[0]);
        assertEquals(64 + 16 * 4 + 12, values[16 * 17]);
        assertEquals(3, region.reach());
    }

    @Test
    void regionReach() throws ParseException {
        assertEquals(6, region("region a 512 { grid h = x; repeat 6 { h = (h[-1, 0] + h[0, 1]) / 2 } h }").reach());
        assertEquals(10, region("region a 512 { nearest(x > 3, 40) }").reach());
        contains(assertThrows(ParseException.class, () -> region("region a 64 { grid h = x; repeat 20 { h = h[1, 0] } h }")).getMessage(), "80", "64");
    }

    @Test
    void nearestIsTheDistance() throws ParseException {
        double[] values = region("region a 64 step 4 { nearest(x == 32 && z == 32, 40) }").run(CONTEXT, 0, 0);
        assertEquals(0, values[8 * 17 + 8]);
        assertEquals(20, values[13 * 17 + 8]);
        assertEquals(Math.sqrt(2) * 8, values[10 * 17 + 10], 1e-12);
        assertEquals(40, values[0]);
    }

    @Test
    void nearestReadsWhatWasReadOutside() throws ParseException {
        // The value of the grid was read before the condition, that has a grid of its own.
        double[] plain = region("region a 64 step 4 { grid h = x\n grid d = nearest(h > 40, 64)\n d }").run(CONTEXT, 0, 0);
        double[] given = region("fn shore(v) = nearest(v > 40, 64)\nregion a 64 step 4 { grid h = x\n grid d = shore(h)\n d }").run(CONTEXT, 0, 0);
        assertArrayEquals(plain, given);
        double[] both = region("fn over(a, g) = g > 0 ? nearest(a > g, 64) : 0\nregion a 64 step 4 { grid h = x\n grid g = 40\n grid d = over(h, g)\n d }").run(CONTEXT, 0, 0);
        assertArrayEquals(plain, both);
    }

    @Test
    void erosionAgreesBetweenRegions() throws ParseException {
        String text = "region a 128 step 4 { grid h = 80 + 30 * sin(x * 0.031) * cos(z * 0.017)\n erode(h, 10) }";
        double[] west = region(text).run(CONTEXT, -128, 0), east = region(text).run(CONTEXT, 0, 0);
        boolean changed = false;
        for(int z = 0; z < 33; z++) {
            assertEquals(west[32 * 33 + z], east[z]);
            changed |= Math.abs(east[z] - 80) > 0.5;
        }
        assertTrue(changed);
    }

    @Test
    void neighboursAgree() throws ParseException {
        String text = "region a 64 step 4 { grid h = sin(x * 0.31) * cos(z * 0.17)\n repeat 5 { h = (h[-1, 0] + h[1, 0] + h[0, -1] + h[0, 1]) / 4 }\n grid d = nearest(h > 0.05, 24)\n h + d }";
        double[] west = region(text).run(CONTEXT, -64, 0), east = region(text).run(CONTEXT, 0, 0);
        for(int z = 0; z < 17; z++) assertEquals(west[16 * 17 + z], east[z]);
    }

    @Test
    void regionErrors() {
        for(String[] pair : new String[][] {
            { "region a 64 { grid h = x; h[x, 0] }", "known" }, { "region a 60 { x }", "multiple of 16" }, { "region a 32 { x }", "64" },
            { "region a 64 step 5 { x }", "step" }, { "region a 64 { q = x; q }", "grid q" }, { "region a 64 { grid h = x }", "value" },
            { "region a 64 { grid h = x; at(h, x + 1, z) }", "h[1, 0]" }, { "region a 64 { let q = x; q }", "grid q" },
            { "region a 64 { grid h = x; h[0.5, 0] }", "whole" }, { "region a 64 { OCEAN }", "number" } })
            contains(assertThrows(ParseException.class, () -> region(pair[0]), pair[0]).getMessage(), pair[1]);
    }

    @Test
    void namesForTheProfiler() throws ParseException {
        CompiledExpression map = first("map profiled = noise(x / 71, z / 71) * 3 + 1");
        assertTrue(map.getClass().getSimpleName().startsWith("map_profiled_"), map.getClass().getName());
        StringBuilder text = new StringBuilder();
        for(int i = 0; i < 400; i++) text.append("let step").append(i).append(" = noise(x / ").append(i + 11).append(", z) * sin(x + ").append(i).append(");\n");
        text.append("step0");
        for(int i = 1; i < 400; i++) text.append(" + step").append(i);
        Scope scope = scope("x", "z");
        CompiledExpression large = parser().name("big one: 1").compile(text.toString(), scope);
        assertTrue(large.getClass().getSimpleName().startsWith("big_one__1_"), large.getClass().getName());
        assertTrue(java.util.Arrays.stream(large.getClass().getDeclaredMethods()).anyMatch(m -> m.getName().matches("(step|line)\\d+_\\d+")),
            java.util.Arrays.toString(large.getClass().getDeclaredMethods()));
    }
}
