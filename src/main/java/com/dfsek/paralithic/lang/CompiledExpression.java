package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.Expression;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.lang.Graph.Node;

import java.util.*;


/** An expression as a Java class, with what the tools need to look inside of it. Public because generated classes extend it. */
public abstract class CompiledExpression implements Expression {
    /** @param names what the variables of the expression are worth, by name */
    record Program(Node result, Map<String, Node> names, Map<String, Node> outputs, int arguments, int inner, int operations, List<String> warnings) {
    }
    
    private Program program;
    private final Map<String, CompiledExpression> compiled = new LinkedHashMap<>();
    
    void program(Program program) {
        this.program = program;
    }
    
    /** The names with out in front of them. */
    public Set<String> outputs() {
        return program == null ? Set.of() : program.outputs().keySet();
    }
    
    /** An output as an expression of its own, which only calculates what it needs. Null when there is none. */
    public synchronized CompiledExpression output(String name) {
        return part("out " + name, program == null ? null : program.outputs().get(name));
    }
    
    /** The variables of the outermost level, with .x, .y and .z for the parts of vectors. */
    public Set<String> variables() {
        return program == null ? Set.of() : program.names().keySet();
    }
    
    /** A variable as an expression of its own. Null when there is none. */
    public synchronized CompiledExpression variable(String name) {
        return part(name, program == null ? null : program.names().get(name));
    }
    
    private CompiledExpression part(String name, Node node) {
        if(node == null) return null;
        return compiled.computeIfAbsent(name, n -> {
            CompiledExpression expression = Codegen.compile(node, program.arguments(), program.inner());
            expression.program(new Program(node, program.names(), program.outputs(), program.arguments(), program.inner(), program.operations(), program.warnings()));
            return expression;
        });
    }
    
    /** What every variable is worth at a place, in the order of the expression. */
    public Map<String, Double> inspect(Context context, double... args) {
        Map<String, Double> out = new LinkedHashMap<>();
        if(program == null) return out;
        Interpreter interpreter = new Interpreter(context, args);
        program.names().forEach((name, node) -> out.put(name, interpreter.value(node)));
        return out;
    }
    
    /** The same as evaluate, step by step instead of compiled. Slow: for the tests. */
    public double interpret(Context context, double... args) {
        return new Interpreter(context, args).value(program.result());
    }
    
    /** The functions with a context or a memory of their own that its result needs. */
    public Set<DynamicFunction> dynamics() {
        Set<DynamicFunction> out = Collections.newSetFromMap(new IdentityHashMap<>());
        if(program != null) dynamics(program.result(), out, Collections.newSetFromMap(new IdentityHashMap<>()));
        return out;
    }

    private static void dynamics(Node node, Set<DynamicFunction> out, Set<Node> seen) {
        if(!seen.add(node)) return;
        for(Node in : node.in) dynamics(in, out, seen);
        if(node.data instanceof DynamicFunction function) out.add(function);
        if(node.data instanceof LowRes grid) dynamics(grid.node, out, seen);
        if(node.op == Graph.Op.LOOP) {
            Graph.Loop loop = (Graph.Loop) node.data;
            dynamics(loop.condition, out, seen);
            for(Node next : loop.next) dynamics(next, out, seen);
        }
    }

    /** How many different operations it has, once everything repeated is one. */
    public int operations() {
        return program == null ? 0 : program.operations();
    }
    
    /** What is allowed but probably not what was meant. */
    public List<String> warnings() {
        return program == null ? List.of() : program.warnings();
    }
    
    /** Whether the result can change with this argument. */
    public boolean dependsOn(int argument) {
        return program == null || (program.result().args >> Math.min(argument, 63) & 1) != 0;
    }
    
    /**
     * Nanoseconds that each variable costs by itself, with what it needs, the most expensive first. An empty name is the
     * whole expression. A variable that others use is in the time of all of them.
     */
    public Map<String, Double> costs(Context context, double[][] places) {
        Map<String, Double> times = new LinkedHashMap<>();
        times.put("", time(this, context, places));
        for(String name : new ArrayList<>(variables())) {
            Node node = program.names().get(name);
            if(node.cost > 5) times.put(name, time(variable(name), context, places));
        }
        Map<String, Double> sorted = new LinkedHashMap<>();
        times.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }
    
    private static volatile double sink;
    
    private static double time(Expression expression, Context context, double[][] places) {
        double sum = 0;
        long best = Long.MAX_VALUE;
        // The first rounds are for the JVM to compile it.
        for(int round = 0, end = Math.max(8, 60_000 / Math.max(1, places.length)); round < end; round++) {
            long start = System.nanoTime();
            for(double[] place : places) sum += expression.evaluate(context, place);
            best = Math.min(best, System.nanoTime() - start);
        }
        sink = sum;
        return best / (double) places.length;
    }
}
