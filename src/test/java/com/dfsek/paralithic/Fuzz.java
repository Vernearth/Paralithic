package com.dfsek.paralithic;

import com.dfsek.paralithic.eval.parser.Parser;
import com.dfsek.paralithic.eval.parser.Scope;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.dynamic.KeyedContext;
import com.dfsek.paralithic.lang.CompiledExpression;
import com.dfsek.paralithic.node.Statefulness;

import java.util.Random;


/** Random expressions, for the tests to compare one way of calculating them with another. */
final class Fuzz {
    static final DynamicFunction F = new DynamicFunction() {
        @Override
        public double eval(double... args) {
            return Legacy.noise(args[0], args[1]);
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
    
    private final Random random;
    private int names = 0;
    private final java.util.List<String> known = new java.util.ArrayList<>(java.util.List.of("x", "y", "z", "x", "y", "z", "c", "pi"));
    
    Fuzz(long seed) {
        random = new Random(seed);
    }
    
    private String pick(String... options) {
        return options[random.nextInt(options.length)];
    }
    
    private String atom() {
        return switch(random.nextInt(6)) {
            case 0 -> "" + random.nextInt(8);
            case 1 -> "" + (random.nextInt(400) / 16.0);
            case 2 -> pick("-", "") + random.nextInt(5) + pick("", "", ".5", "e-1", "m", "k");
            default -> known.get(random.nextInt(known.size()));
        };
    }
    
    /** What the old language had. */
    String old(int depth) {
        if(depth <= 0) return atom();
        String space = pick("", " ");
        return switch(random.nextInt(14)) {
            case 0, 1, 2, 3, 4 -> old(depth - 1) + space + pick("+", "-", "*", "/ (3.1 + abs(z)) +", "/ 3 -", "/ 8 *", "+", "-", "*") + space + old(depth - 1);
            case 5 -> random.nextBoolean() ? "(" + old(depth - 1) + ")" + pick("^", "**", " % ") + pick("2", "3", "7")
                                           : "(1 + abs(" + old(depth - 1) + "))^" + pick("0.5", "1.5", "(" + old(depth - 2) + ")");
            case 6 -> "(" + old(depth - 1) + space + pick("<", "<=", ">", ">=", "=", "!=", "&&", "||") + space + old(depth - 1) + ")";
            case 7 -> old(depth - 1) + space + pick("<", ">", "&&", "||", "% 5 +") + space + old(depth - 1);
            case 8 -> pick("sin", "cos", "abs", "floor", "ceil", "round", "tanh", "exp", "sign", "atan") + "(" + old(depth - 1) + ")";
            case 9 -> pick("min", "max", "min", "f", "f", "f", "sigmoid") + "(" + old(depth - 1) + "," + space + old(depth - 1) + ")";
            case 10 -> "if(" + old(depth - 1) + ", " + old(depth - 1) + ", " + old(depth - 1) + ")";
            case 11 -> pick("-(", "|", "(", "+(") .equals("|") ? "(|" + old(depth - 1) + "|)" : "-(" + old(depth - 1) + ")";
            case 12 -> {
                String value = old(depth - 1), name = "v" + names++;
                known.add(name);
                known.add(name);
                String body = old(depth - 1);
                known.remove(name);
                known.remove(name);
                yield "(let " + name + " := " + value + " in " + body + ")";
            }
            default -> "f(" + old(depth - 2) + ", " + old(depth - 2) + ")";
        };
    }
    
    /** With variables, loops, conditions that change them, functions and vectors. */
    String modern(int depth) {
        StringBuilder out = new StringBuilder();
        java.util.List<String> mutable = new java.util.ArrayList<>();
        out.append("fn g(a, b) { let q = a * b + f(a, b); q > 0 ? q : a - b }\n");
        for(int i = 0, n = 2 + random.nextInt(4); i < n; i++) {
            String name = "w" + names++;
            boolean var = random.nextBoolean();
            out.append(var ? "var " : "let ").append(name).append(" = ").append(value(depth)).append(";\n");
            known.add(name);
            known.add(name);
            if(var) mutable.add(name);
        }
        for(int i = 0; i < 3 && !mutable.isEmpty(); i++) {
            String name = mutable.get(random.nextInt(mutable.size())), other = mutable.get(random.nextInt(mutable.size()));
            switch(random.nextInt(5)) {
                case 4 -> out.append("for i in 0..floor(mod(").append(value(1)).append(", 5)) { let m = ").append(value(1)).append("; for j in 0..floor(mod(").append(value(1))
                    .append(", 4)) + ").append(pick("1", "i")).append(" { ").append(name).append(" = ").append(name).append(" * 0.5 + f(j, ").append(pick("i", "m", "x", other)).append("); if j > ")
                    .append(pick("i", "m", other)).append(" { ").append(other).append(" -= ").append(value(1)).append("; } } }\n");
                case 0 -> out.append("if ").append(value(depth - 1)).append(" > 0 { ").append(name).append(" = ").append(value(depth - 1)).append("; } else { ")
                    .append(other).append(" += ").append(value(depth - 2)).append("; }\n");
                case 1 -> out.append("for i in 0..").append(1 + random.nextInt(6)).append(" { ").append(name).append(" = ").append(name).append(" * 0.5 + f(i, ")
                    .append(value(depth - 2)).append("); ").append(other).append(" -= ").append(value(depth - 2)).append("; }\n");
                case 2 -> out.append("for i in 0..floor(mod(").append(value(1)).append(", 9)) { let k = ").append(value(depth - 1)).append("; if k > ").append(name)
                    .append(" { ").append(name).append(" = k * 0.25 + i; } ").append(other).append(" = ").append(other).append(" * 0.5 + f(k, i); }\n");
                default -> out.append(name).append(" = ").append(value(depth)).append(";\n");
            }
        }
        out.append("let v = vec3(").append(value(1)).append(", ").append(value(1)).append(", ").append(value(1)).append(") * ").append(value(1)).append(";\n");
        return out.append(value(depth)).append(" + g(").append(value(1)).append(", v.y) + length(v) * 0.01").toString();
    }
    
    private String value(int depth) {
        return switch(random.nextInt(8)) {
            case 0 -> "clamp(" + old(depth) + ", -5, 5)";
            case 1 -> "g(" + old(depth - 1) + ", " + old(depth - 1) + ")";
            case 2 -> "smin(" + old(depth - 1) + ", " + old(depth - 1) + ", 2)";
            default -> old(depth);
        };
    }
    
    static CompiledExpression compile(String text, String inner) throws Exception {
        Scope scope = new Scope();
        for(String name : java.util.List.of("x", "y", "z")) scope.addInvocationVariable(name);
        scope.create("c", 2.5);
        Parser parser = new Parser();
        if(inner != null) parser.inner(inner);
        parser.registerFunction("f", F);
        return parser.compile(text, scope);
    }
    
    static Context seed(long seed) {
        return (KeyedContext) () -> seed;
    }
    
    /** The same number, or both nothing that is one. */
    static boolean same(double a, double b) {
        return a == b || Double.isNaN(a) && Double.isNaN(b);
    }
}
