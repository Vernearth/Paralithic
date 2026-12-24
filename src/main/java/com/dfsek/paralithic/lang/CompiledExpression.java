package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.Expression;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.lang.Graph.Node;

import it.unimi.dsi.fastutil.objects.Object2DoubleLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.*;


/** An expression as a Java class, with what the tools need to look inside of it. Public because generated classes extend it. */
public abstract class CompiledExpression implements Expression {
    /** @param names what the variables of the expression are worth, by name */
    record Program(Node result, Map<String, Node> names, Map<String, Node> outputs, int arguments, int inner, int operations, List<String> warnings, Labels labels) {
    }
    
    private Program program;
    /** Held for the next expression that is the same to find it. */
    Shared shared;
    private final Map<String, CompiledExpression> compiled = new Object2ObjectLinkedOpenHashMap<>();
    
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
            CompiledExpression expression = Codegen.compile(node, program.arguments(), program.inner(), program.labels().piece(name));
            expression.program(new Program(node, program.names(), program.outputs(), program.arguments(), program.inner(), program.operations(), program.warnings(), program.labels()));
            return expression;
        });
    }
    
    /** What every variable is worth at a place, in the order of the expression. */
    public Map<String, Double> inspect(Context context, double... args) {
        Map<String, Double> out = new Object2DoubleLinkedOpenHashMap<>();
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
        Set<DynamicFunction> out = new ReferenceOpenHashSet<>();
        if(program != null) dynamics(program.result(), out, new ReferenceOpenHashSet<>());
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

    private volatile Ranges.Tape tape = null;

    /**
     * Between what the result stays when each argument is anywhere from low to high: a box of the terrain where it is below 0 everywhere is air,
     * and does not have to be calculated. The smaller the box, the closer it is.
     */
    public Bounds bounds(Context context, double[] low, double[] high) {
        if(program == null) return Bounds.ANY;
        Ranges.Tape known = tape;
        if(known == null) tape = known = new Ranges.Tape(program.result());
        return known.bounds(context, low, high);
    }

    /**
     * What a line of the text costs.
     *
     * @param file   the include it is in, or null
     * @param share  its part of the whole, from 0 to 1. An estimate, by what it calculates
     * @param advice what would be faster, if anything
     */
    public record Line(String file, int line, double share, List<String> advice) {
        @Override
        public String toString() {
            return (file == null ? "" : file + ", ") + "line " + line + ": " + Math.round(share * 100) + "%" + (advice.isEmpty() ? "" : " - " + String.join(" ", advice));
        }
    }

    /** Where the time goes, line by line, the most expensive first. */
    public List<Line> report() {
        return program == null ? List.of() : Report.of(program);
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
        Map<String, Double> times = new Object2DoubleLinkedOpenHashMap<>();
        times.put("", time(this, context, places));
        for(String name : new ObjectArrayList<>(variables())) {
            Node node = program.names().get(name);
            if(node.cost > 5) times.put(name, time(variable(name), context, places));
        }
        Map<String, Double> sorted = new Object2DoubleLinkedOpenHashMap<>();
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
