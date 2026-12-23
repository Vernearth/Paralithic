package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.node.Statefulness;

import java.util.LinkedHashMap;
import java.util.Map;


/**
 * Nanoseconds for each block of a chunk, column by column as Terra asks for them. It uses only what 0.8.1 also has, so the
 * same class runs with either in the class path.
 */
public final class Bench {
    /** As much work as a noise of a few octaves. */
    static final DynamicFunction NOISE = new DynamicFunction() {
        @Override
        public double eval(double... args) {
            double a = args[0], b = args[1];
            return Math.sin(a * 12.9898 + b * 78.233) * 0.75 + Math.sin(a * 3.7 - b * 5.1) * 0.2 + a * 0.001;
        }
        
        @Override
        public double eval(Context context, double... args) {
            return eval(args);
        }
        
        public double eval(Context context, double a, double b) {
            return Math.sin(a * 12.9898 + b * 78.233) * 0.75 + Math.sin(a * 3.7 - b * 5.1) * 0.2 + a * 0.001;
        }
        
        @Override
        public int getArgNumber() {
            return 2;
        }
        
        @Override
        public Statefulness statefulness() {
            return Statefulness.CONTEXTUAL;
        }
    };
    
    public static void main(String[] args) throws Exception {
        Map<String, String> terrains = new LinkedHashMap<>();
        terrains.put("flat", "-y + 64");
        terrains.put("hills", "-y + 64 + f(x / 100, z / 100) * 20");
        terrains.put("mountains", "-y + 64 + if(f(x / 500, z / 500) > 0, f(x / 500, z / 500) * 60 + f(x / 90, z / 90) * 12, f(x / 500, z / 500) * 20) + f(x / 30, z / 30) * 4");
        terrains.put("overhangs", "-y + 64 + f(x / 100, z / 100) * 20 + f(x / 40 + y / 25, z / 40) * 15 + f(x / 12, y / 12 + z / 12) * 5");
        for(var entry : terrains.entrySet()) {
            Scope scope = new Scope();
            for(String name : new String[]{ "x", "y", "z" }) scope.addInvocationVariable(name);
            Parser parser = new Parser();
            parser.registerFunction("f", NOISE);
            Expression expression = parse(parser, entry.getValue(), scope);
            Context seed = seed();
            System.out.printf("%-12s %6.1f ns%n", entry.getKey(), time(expression, seed));
        }
    }
    
    private static Expression parse(Parser parser, String text, Scope scope) throws Exception {
        for(var method : Parser.class.getMethods()) if(method.getName().equals("inner")) method.invoke(parser, "y");
        return parser.parse(text, scope);
    }
    
    private static Context seed() throws Exception {
        try {
            return (Context) Class.forName("com.dfsek.paralithic.Fuzz").getDeclaredMethod("seed", long.class).invoke(null, 3L);
        } catch(ReflectiveOperationException | LinkageError old) {
            return new Context() {
            };
        }
    }
    
    static volatile double sink;
    
    private static double time(Expression expression, Context context) {
        boolean direct = java.util.Arrays.stream(Expression.class.getMethods()).anyMatch(method -> method.getName().equals("evaluate") && method.getParameterCount() == 4);
        double best = Double.MAX_VALUE, sum = 0;
        for(int round = 0; round < 60; round++) {
            long start = System.nanoTime();
            for(int x = 0; x < 16; x++) for(int z = 0; z < 16; z++) for(int y = 0; y < 256; y++) {
                sum += direct ? expression.evaluate(context, x + round * 16, y, z) : expression.evaluate(context, new double[]{ x + round * 16, y, z });
            }
            best = Math.min(best, (System.nanoTime() - start) / 65536.0);
        }
        sink = sum;
        return best;
    }
}
