package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.lang.Graph.Loop;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;

import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import java.util.Map;


/** Calculates a graph node by node. For looking at values, for expressions that run once, and to check the compiler. */
final class Interpreter {
    private final Context context;
    private final double[] args;
    /** What is known in one turn of a loop, or in all of the expression when there is no loop. */
    private static final class Turn {
        private final Loop loop;
        private double[] state;
        private final Map<Node, Double> values = new Object2DoubleOpenHashMap<>();
        private final Map<Node, double[]> loops = new Object2ObjectOpenHashMap<>();
        
        private Turn(Loop loop) {
            this.loop = loop;
        }
    }
    
    /** The loops that are running, the innermost last. */
    private final List<Turn> turns = new ObjectArrayList<>(List.of(new Turn(null)));
    
    Interpreter(Context context, double[] args) {
        this.context = context;
        this.args = args;
    }
    
    double value(Node node) {
        if(node.op == Op.CONST) return node.value;
        Turn turn = turn(node);
        if(node.op == Op.VAR) return turn.state[node.index];
        Double value = turn.values.get(node);
        if(value == null) {
            value = calculate(node);
            turn.values.put(node, value);
        }
        return value;
    }
    
    /** The innermost loop it changes in. */
    private Turn turn(Node node) {
        int at = turns.size() - 1;
        while(at > 0 && !node.loops.contains(turns.get(at).loop)) at--;
        return turns.get(at);
    }
    
    private double calculate(Node node) {
        Node[] in = node.in;
        return switch(node.op) {
            case ARG -> args[node.index];
            case ADD -> value(in[0]) + value(in[1]);
            case SUB -> value(in[0]) - value(in[1]);
            case MUL -> value(in[0]) * value(in[1]);
            case DIV -> value(in[0]) / value(in[1]);
            case REM -> value(in[0]) % value(in[1]);
            case NEG -> -value(in[0]);
            case LT, LE, EQ, NE, GE, GT -> Graph.holds(node.op, value(in[0]), value(in[1])) ? 1 : 0;
            case SELECT -> value(in[0]) != 0 ? value(in[1]) : value(in[2]);
            case CALL -> Graph.invoke((Native) node.data, Lib.key(context), all(in));
            case DYNAMIC -> ((DynamicFunction) node.data).eval(context, all(in));
            case TABLE -> Lib.table(node.index, (double[]) node.data, value(in[0]));
            case PATH -> Route.at(node.index, (double[]) node.data, value(in[0]), value(in[1]));
            case PARAM -> ((Params.Param) node.data).value;
            case LOWRES -> ((LowRes) node.data).sample(context, value(in[0]), value(in[1]), value(in[2]));
            case LOOP_OUT -> loop(in[0])[node.index];
            default -> throw new IllegalStateException(node.op.toString());
        };
    }
    
    private double[] all(Node[] nodes) {
        double[] out = new double[nodes.length];
        for(int i = 0; i < out.length; i++) out[i] = value(nodes[i]);
        return out;
    }
    
    private double[] loop(Node node) {
        Turn outside = turn(node);
        double[] done = outside.loops.get(node);
        if(done != null) return done;
        Loop loop = (Loop) node.data;
        double[] state = all(node.in);
        Turn turn = new Turn(loop);
        turns.add(turn);
        for(int i = 0; i < loop.most; i++) {
            turn.state = state;
            turn.values.clear();
            turn.loops.clear();
            if(value(loop.condition) == 0) break;
            state = all(loop.next);
        }
        turns.remove(turns.size() - 1);
        outside.loops.put(node, state);
        return state;
    }
}
