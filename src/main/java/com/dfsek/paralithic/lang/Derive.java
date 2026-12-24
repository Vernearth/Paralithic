package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.natives.NativeMath;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.List;
import java.util.Map;


/**
 * How much a calculation changes for each block, as another calculation: the rules of the derivative, and not the difference between two
 * places. What has no rule, as a sampler of who uses this, is still measured half a block to each side.
 */
final class Derive {
    private final Graph graph;
    private final Map<Integer, Map<Node, Node>> known = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private final Map<double[], double[]> slopes = new Reference2ObjectOpenHashMap<>();

    Derive(Graph graph) {
        this.graph = graph;
    }

    Node of(Node node, int arg) {
        if((node.args >> Math.min(arg, 63) & 1) == 0) return graph.constant(0);
        Map<Node, Node> done = known.computeIfAbsent(arg, a -> new Reference2ObjectOpenHashMap<>());
        Node out = done.get(node);
        if(out == null) done.put(node, out = rule(node, arg));
        return out;
    }

    private Node number(double value) {
        return graph.constant(value);
    }

    private Node times(Node a, Node b) {
        return graph.mul(a, b);
    }

    /** a where the other is not 0, and 0 where it is: at the point of a cone there is no slope to give. */
    private Node over(Node a, Node b) {
        return graph.select(graph.compare(Op.NE, b, number(0)), graph.div(a, b), number(0));
    }

    private Node rule(Node node, int arg) {
        Node[] in = node.in;
        return switch(node.op) {
            case ARG -> number(1);
            case ADD -> graph.add(of(in[0], arg), of(in[1], arg));
            case SUB -> graph.sub(of(in[0], arg), of(in[1], arg));
            case NEG -> graph.neg(of(in[0], arg));
            case MUL -> graph.add(times(of(in[0], arg), in[1]), times(in[0], of(in[1], arg)));
            case DIV -> in[1].args == 0 ? graph.div(of(in[0], arg), in[1])
                                        : graph.div(graph.sub(times(of(in[0], arg), in[1]), times(in[0], of(in[1], arg))), times(in[1], in[1]));
            case REM -> of(in[1], arg).is(0) ? of(in[0], arg) : measured(node, arg);
            case LT, LE, EQ, NE, GE, GT -> number(0);
            case SELECT -> graph.select(in[0], of(in[1], arg), of(in[2], arg));
            case TABLE -> {
                if(node.index == Lib.TABLE_LOOKUP || node.index == Lib.TABLE_STEPS) yield number(0);
                if(node.index >= Lib.TABLE_SLOPE) yield measured(node, arg);
                double[] slope = slopes.computeIfAbsent((double[]) node.data, table -> Lib.slope(node.index, table));
                yield times(graph.table(node.index + Lib.TABLE_SLOPE, slope, in[0]), of(in[0], arg));
            }
            case CALL -> call(node, (Native) node.data, arg);
            default -> measured(node, arg);
        };
    }

    private Node measured(Node node, int arg) {
        Node place = graph.arg(arg);
        return graph.sub(graph.substitute(node, Map.of(arg, graph.add(place, number(0.5)))), graph.substitute(node, Map.of(arg, graph.sub(place, number(0.5)))));
    }

    private Node of(String name, Node... in) {
        return graph.call(Functions.ALL.get(name).getFirst(), in);
    }

    private Node call(Node node, Native target, int arg) {
        Class<?> owner = target.method().getDeclaringClass();
        String name = target.method().getName();
        Node[] in = node.in;
        if(owner == Lib.class) {
            switch(name) {
                case "hash", "random", "cellValue", "cellX", "cellZ" -> {
                    return number(0);
                }
                case "cellDistance" -> {
                    if(!of(in[2], arg).is(0)) return measured(node, arg);
                    Node x = graph.sub(in[0], of("cellX", in)), z = graph.sub(in[1], of("cellZ", in));
                    return over(graph.add(times(x, of(in[0], arg)), times(z, of(in[1], arg))), node);
                }
                case "noise", "fbm", "ridged", "billow" -> {
                    int axes = name.equals("noise") ? in.length : in.length - 1;
                    if(axes < in.length && !of(in[axes], arg).is(0)) return measured(node, arg);
                    Node sum = number(0);
                    List<Native> sides = Functions.slopes(name, axes);
                    for(int i = 0; i < axes; i++) {
                        Node inner = of(in[i], arg);
                        if(!inner.is(0)) sum = graph.add(sum, times(graph.call(sides.get(i), in), inner));
                    }
                    return sum;
                }
                default -> {
                    return measured(node, arg);
                }
            }
        }
        if(owner != Math.class && owner != Quick.class && owner != Functions.class && owner != NativeMath.class) return measured(node, arg);
        Node a = in[0], da = of(a, arg), one = number(1), square = times(node, node);
        Node b = in.length > 1 ? in[1] : null, db = b == null ? null : of(b, arg);
        return switch(name) {
            case "floor", "ceil", "round", "signum" -> number(0);
            case "abs" -> graph.select(graph.compare(Op.LT, a, number(0)), graph.neg(da), da);
            case "min" -> graph.select(graph.compare(Op.LT, b, a), db, da);
            case "max" -> graph.select(graph.compare(Op.GT, b, a), db, da);
            case "sin", "sinUltra" -> times(of("cos", a), da);
            case "cos", "cosUltra" -> graph.neg(times(of("sin", a), da));
            case "tan" -> times(graph.add(one, square), da);
            case "tanh" -> times(graph.sub(one, square), da);
            case "sinh" -> times(of("cosh", a), da);
            case "cosh" -> times(of("sinh", a), da);
            case "asin" -> over(da, of("sqrt", graph.sub(one, times(a, a))));
            case "acos" -> graph.neg(over(da, of("sqrt", graph.sub(one, times(a, a)))));
            case "atan" -> graph.div(da, graph.add(one, times(a, a)));
            case "exp" -> times(node, da);
            case "log", "ln" -> graph.div(da, a);
            case "log10" -> graph.div(da, times(a, number(Math.log(10))));
            case "toRadians" -> times(da, number(Math.PI / 180));
            case "toDegrees" -> times(da, number(180 / Math.PI));
            case "sqrt" -> over(da, times(number(2), node));
            case "cbrt" -> over(da, times(number(3), square));
            case "hypot" -> over(graph.add(times(a, da), times(b, db)), node);
            case "atan2" -> over(graph.sub(times(da, b), times(a, db)), graph.add(times(a, a), times(b, b)));
            case "sigmoid" -> times(node, graph.add(times(da, b), times(a, db)));
            case "pow", "intPow" -> {
                Node there = graph.compare(name.equals("intPow") ? Op.NE : Op.GT, a, number(0));
                if(db.is(0)) yield graph.select(there, times(times(b, graph.pow(a, graph.sub(b, one))), da), number(0));
                yield graph.select(there, times(node, graph.add(times(db, of("ln", a)), graph.div(times(b, da), a))), number(0));
            }
            default -> measured(node, arg);
        };
    }
}
