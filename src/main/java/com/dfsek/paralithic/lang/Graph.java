package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.natives.NativeMath;
import com.dfsek.paralithic.node.Statefulness;

import java.lang.reflect.Method;
import java.util.*;


/**
 * The calculation itself, as a graph of numbers. Two equal calculations are the same node, so what is written twice is
 * calculated once. Nodes are simplified as they are made; nothing changes the result of ordinary numbers by a single bit,
 * except that something multiplied by a constant 0 is 0.
 */
final class Graph {
    /** Above this the expression is a mistake (a recursion that does not end, a loop of loops), not a terrain. */
    static final int LIMIT = 60_000;

    private final Map<Key, Node> known = new HashMap<>();
    private int count = 0;

    enum Op {
        CONST, ARG, ADD, SUB, MUL, DIV, REM, NEG, LT, LE, EQ, NE, GE, GT,
        /** in: condition, value when it is not 0, value when it is 0. Only one of the two is calculated. */
        SELECT,
        /** A static method, data: {@link Native}. */
        CALL,
        /** data: {@link DynamicFunction} */
        DYNAMIC,
        /** data: double[], index: how to read it, a TABLE_ of {@link Lib}; in: where. */
        TABLE,
        /** data: {@link LowRes}, in: x, y, z. */
        LOWRES,
        /** data: {@link Loop}, in: the first values of its variables. Its results are LOOP_OUT nodes. */
        LOOP,
        LOOP_OUT,
        /** A variable of a loop inside of it, data: {@link Loop}. */
        VAR
    }


    /** @param seeded the first parameter is the seed, a long, and it is not in the inputs */
    record Native(Method method, boolean seeded, int cost) {
    }


    static final class Loop {
        /** The most times it runs: fewer inside of another, since they multiply and a block of terrain can't take a second. */
        final int most;
        Node[] vars, next;
        Node condition;
        
        Loop(int most) {
            this.most = most;
        }
        
        static int most(int deep) {
            return deep == 0 ? 10_000 : deep == 1 ? 256 : 16;
        }
    }


    static final class Node {
        final int id;
        final Op op;
        final Node[] in;
        final double value;
        final int index;
        final Object data;
        /** Which arguments it depends on, a bit for each; the last one is for all from 63 on. */
        final long args;
        /** The loops whose variables it depends on. */
        final Set<Loop> loops;
        /** It gives something else each time it is called, or that can't be known. */
        final boolean stateful;
        /** About how many additions it costs, with what it needs. */
        final int cost;

        private Node(int id, Op op, Node[] in, double value, int index, Object data) {
            this.id = id;
            this.op = op;
            this.in = in;
            this.value = value;
            this.index = index;
            this.data = data;
            long args = op == Op.ARG ? 1L << Math.min(index, 63) : 0;
            Set<Loop> loops = op == Op.VAR ? Set.of((Loop) data) : Set.of();
            boolean stateful = op == Op.DYNAMIC && ((DynamicFunction) data).statefulness() == Statefulness.STATEFUL;
            long cost = switch(op) {
                case CONST, ARG, VAR, LOOP_OUT -> 0;
                case DIV, REM -> 4;
                case SELECT, TABLE -> 3;
                case CALL -> ((Native) data).cost();
                case DYNAMIC -> 60;
                case LOWRES -> 25;
                default -> 1;
            };
            List<Node> all = in.length == 0 ? List.of() : new ArrayList<>(Arrays.asList(in));
            if(op == Op.LOOP) {
                Loop loop = (Loop) data;
                all.addAll(Arrays.asList(loop.next));
                all.add(loop.condition);
                cost += 50;
            }
            for(Node node : all) {
                args |= node.args;
                stateful |= node.stateful;
                cost += node.cost;
                if(!node.loops.isEmpty()) loops = union(loops, node.loops);
            }
            if(op == Op.LOOP && loops.contains((Loop) data)) {
                loops = new HashSet<>(loops);
                loops.remove((Loop) data);
            }
            this.args = args;
            this.loops = loops;
            this.stateful = stateful;
            this.cost = (int) Math.min(cost, 1_000_000);
        }

        private static Set<Loop> union(Set<Loop> a, Set<Loop> b) {
            if(a.isEmpty() || b.containsAll(a)) return b;
            if(a.containsAll(b)) return a;
            Set<Loop> out = new HashSet<>(a);
            out.addAll(b);
            return out;
        }

        boolean isConst() {
            return op == Op.CONST;
        }

        boolean is(double v) {
            return op == Op.CONST && value == v;
        }

        /** Always 0 or 1. */
        boolean isTruth() {
            return switch(op) {
                case LT, LE, EQ, NE, GE, GT -> true;
                case CONST -> value == 0 || value == 1;
                case SELECT -> in[1].isTruth() && in[2].isTruth();
                default -> false;
            };
        }
    }


    private record Key(Op op, List<Integer> in, long value, int index, Object data) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Key key && op == key.op && index == key.index && value == key.value && data == key.data && in.equals(key.in);
        }

        @Override
        public int hashCode() {
            return ((((op.ordinal() * 31) + in.hashCode()) * 31 + Long.hashCode(value)) * 31 + index) * 31 + System.identityHashCode(data);
        }
    }


    /** The graph got too big. */
    static final class TooBig extends RuntimeException {
        TooBig() {
            super(null, null, false, false);
        }
    }

    // ------------------------------------------------------------------ making nodes

    int size() {
        return count;
    }

    private Node make(Op op, double value, int index, Object data, Node... in) {
        boolean own = op == Op.LOOP || op == Op.VAR || op == Op.DYNAMIC && ((DynamicFunction) data).statefulness() == Statefulness.STATEFUL;
        if(own) return fresh(op, value, index, data, in);
        List<Integer> ids = switch(in.length) {
            case 0 -> List.of();
            case 1 -> List.of(in[0].id);
            case 2 -> List.of(in[0].id, in[1].id);
            default -> Arrays.stream(in).map(n -> n.id).toList();
        };
        Key key = new Key(op, ids, Double.doubleToRawLongBits(value), index, data);
        Node node = known.get(key);
        if(node == null) known.put(key, node = fresh(op, value, index, data, in));
        return node;
    }

    private Node fresh(Op op, double value, int index, Object data, Node... in) {
        if(++count > LIMIT) throw new TooBig();
        return new Node(count, op, in, value, index, data);
    }

    Node constant(double value) {
        return make(Op.CONST, value == 0 ? 0 : value, 0, null); // no -0, as it always was
    }

    Node arg(int index) {
        return make(Op.ARG, 0, index, null);
    }

    Node var(Loop loop, int index) {
        return make(Op.VAR, 0, index, loop);
    }

    Node table(int mode, double[] values, Node at) {
        if(at.isConst()) return constant(Lib.table(mode, values, at.value));
        return make(Op.TABLE, 0, mode, values, at);
    }

    Node lowRes(LowRes data, Node x, Node y, Node z) {
        return make(Op.LOWRES, 0, 0, data, x, y, z);
    }

    Node[] loop(Loop loop, Node[] first) {
        Node node = make(Op.LOOP, 0, 0, loop, first);
        Node[] out = new Node[first.length];
        for(int i = 0; i < out.length; i++) out[i] = make(Op.LOOP_OUT, 0, i, null, node);
        return out;
    }

    Node add(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value + b.value);
        if(b.is(0)) return a;
        if(a.is(0)) return b;
        return a.id < b.id ? make(Op.ADD, 0, 0, null, a, b) : make(Op.ADD, 0, 0, null, b, a);
    }

    Node sub(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value - b.value);
        if(b.is(0)) return a;
        if(a == b && !a.stateful) return constant(0);
        return make(Op.SUB, 0, 0, null, a, b);
    }

    Node mul(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value * b.value);
        if(a.is(1)) return b;
        if(b.is(1)) return a;
        if(a.is(0) || b.is(0)) return constant(0);
        Node product = a.id < b.id ? make(Op.MUL, 0, 0, null, a, b) : make(Op.MUL, 0, 0, null, b, a);
        // noise(x, y, z) * max(0, ...): the noise is not needed where the other is 0, and in a terrain that is most of the sky.
        Node mask = b.cost >= WORTH_ASKING && a.cost * 2 < b.cost && canBeZero(a) ? a
                  : a.cost >= WORTH_ASKING && b.cost * 2 < a.cost && canBeZero(b) ? b : null;
        return mask == null ? product : select(mask, product, constant(0));
    }
    
    private static final int WORTH_ASKING = 50;
    
    /** Whether it is 0 over a range, and not only at a point: what a max, a clamp or a condition does. */
    private static boolean canBeZero(Node node) {
        return switch(node.op) {
            case CALL -> {
                String name = ((Native) node.data).method().getName();
                yield (name.equals("max") || name.equals("min")) && (node.in[0].is(0) || node.in[1].is(0) || canBeZero(node.in[0]) || canBeZero(node.in[1]));
            }
            case SELECT -> node.in[1].is(0) || node.in[2].is(0) || canBeZero(node.in[1]) || canBeZero(node.in[2]);
            case MUL -> canBeZero(node.in[0]) || canBeZero(node.in[1]);
            case DIV, NEG -> canBeZero(node.in[0]);
            case LT, LE, EQ, NE, GE, GT -> true;
            default -> false;
        };
    }

    Node div(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value / b.value);
        if(b.is(1)) return a;
        // By a power of two the inverse is exact, and a multiplication is several times faster.
        if(b.isConst() && b.value != 0 && Math.abs(Math.getExponent(b.value)) < 1000 && Math.scalb(1.0, Math.getExponent(b.value)) == Math.abs(b.value)) {
            return mul(a, constant(1 / b.value));
        }
        return make(Op.DIV, 0, 0, null, a, b);
    }

    Node rem(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value % b.value);
        return make(Op.REM, 0, 0, null, a, b);
    }

    Node neg(Node a) {
        if(a.isConst()) return constant(-a.value);
        if(a.op == Op.NEG) return a.in[0];
        return make(Op.NEG, 0, 0, null, a);
    }

    /** The same steps as {@link NativeMath#intPow} for a whole exponent, written out. */
    Node pow(Node a, Node b) {
        if(b.isConst()) {
            double p = b.value;
            if(a.isConst()) return constant(Math.pow(a.value, p));
            if(p == 0) return constant(1);
            if(p == 1) return a;
            if(p == 0.5) return call(Functions.SQRT, a);
            if(p > 0 && p <= 64 && Math.floor(p) == p) {
                Node result = null, x = a;
                for(long y = (long) p; y > 0; ) {
                    if((y & 1) == 0) {
                        x = mul(x, x);
                        y >>>= 1;
                    } else {
                        result = result == null ? x : mul(result, x);
                        y--;
                    }
                }
                return result;
            }
            if(p > 0 && Math.floor(p) == p) return call(Functions.INT_POW, a, b);
        }
        return call(Functions.POW, a, b);
    }

    Node compare(Op op, Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(holds(op, a.value, b.value) ? 1 : 0);
        return make(op, 0, 0, null, a, b);
    }

    /** As the bytecode does it: something that is not a number counts as greater. */
    static boolean holds(Op op, double a, double b) {
        return switch(op) {
            case LT -> a < b;
            case LE -> a <= b;
            case EQ -> a == b;
            case NE -> a != b;
            case GE -> !(a < b);
            case GT -> !(a <= b);
            default -> throw new IllegalArgumentException(op.toString());
        };
    }

    Node truth(Node a) {
        return a.isTruth() ? a : compare(Op.NE, a, constant(0));
    }

    Node and(Node a, Node b) {
        return select(a, truth(b), constant(0));
    }

    Node or(Node a, Node b) {
        return select(a, constant(1), truth(b));
    }

    Node not(Node a) {
        return switch(a.op) {
            case EQ -> compare(Op.NE, a.in[0], a.in[1]);
            case NE -> compare(Op.EQ, a.in[0], a.in[1]);
            default -> compare(Op.EQ, a, constant(0));
        };
    }

    Node select(Node condition, Node then, Node otherwise) {
        if(condition.isConst()) return condition.value != 0 ? then : otherwise;
        if(then == otherwise && !then.stateful) return then;
        if(then.is(1) && otherwise.is(0)) return truth(condition);
        if(condition.op == Op.NE && condition.in[1].is(0)) condition = condition.in[0];
        if(then.op == Op.SELECT && then.in[0] == condition && !condition.stateful) then = then.in[1];
        return make(Op.SELECT, 0, 0, null, condition, then, otherwise);
    }

    Node call(Native target, Node... in) {
        if(!target.seeded()) {
            boolean constant = true;
            for(Node node : in) constant &= node.isConst();
            if(constant) return constant(invoke(target, 0, Arrays.stream(in).mapToDouble(n -> n.value).toArray()));
        }
        return make(Op.CALL, 0, 0, target, in);
    }

    static double invoke(Native target, long seed, double[] args) {
        Class<?>[] types = target.method().getParameterTypes();
        Object[] boxed = new Object[types.length];
        int shift = target.seeded() ? 1 : 0;
        if(target.seeded()) boxed[0] = seed;
        for(int i = 0; i < args.length; i++) {
            Class<?> type = types[i + shift];
            boxed[i + shift] = type == double.class ? (Object) args[i] : type == float.class ? (Object) (float) args[i] :
                               type == long.class ? (Object) (long) args[i] : (Object) (int) args[i];
        }
        try {
            return ((Number) target.method().invoke(null, boxed)).doubleValue();
        } catch(ReflectiveOperationException e) {
            throw new IllegalStateException("Could not call " + target.method(), e);
        }
    }

    Node dynamic(DynamicFunction function, Node... in) {
        if(function.statefulness() == Statefulness.STATELESS) {
            boolean constant = true;
            for(Node node : in) constant &= node.isConst();
            if(constant) return constant(function.eval(Arrays.stream(in).mapToDouble(n -> n.value).toArray()));
        }
        return make(Op.DYNAMIC, 0, 0, function, in);
    }

    // ------------------------------------------------------------------ the same calculation somewhere else

    /** The calculation with other values for its arguments: the noise at x + 1 is the noise with x + 1 for x. */
    Node substitute(Node node, Map<Integer, Node> args) {
        long mask = 0;
        for(int index : args.keySet()) mask |= 1L << Math.min(index, 63);
        return substitute(node, args, mask, new HashMap<>(), new HashSet<>());
    }

    /** @param copied the loops made again: what is inside of them has to be as well, even without arguments in it */
    private Node substitute(Node node, Map<Integer, Node> args, long mask, Map<Node, Node> done, Set<Loop> copied) {
        if((node.args & mask) == 0 && (copied.isEmpty() || Collections.disjoint(node.loops, copied))) return node;
        Node known = done.get(node);
        if(known != null) return known;
        Node result;
        if(node.op == Op.ARG) result = args.getOrDefault(node.index, node);
        else if(node.op == Op.VAR) result = node; // of a loop around the whole of it
        else if(node.op == Op.LOOP) {
            Loop old = (Loop) node.data, loop = new Loop(old.most);
            loop.vars = new Node[old.vars.length];
            copied.add(old);
            for(int i = 0; i < loop.vars.length; i++) {
                loop.vars[i] = var(loop, i);
                done.put(old.vars[i], loop.vars[i]);
            }
            loop.condition = substitute(old.condition, args, mask, done, copied);
            loop.next = new Node[old.next.length];
            for(int i = 0; i < loop.next.length; i++) loop.next[i] = substitute(old.next[i], args, mask, done, copied);
            Node[] first = new Node[node.in.length];
            for(int i = 0; i < first.length; i++) first[i] = substitute(node.in[i], args, mask, done, copied);
            result = make(Op.LOOP, 0, 0, loop, first);
        } else {
            Node[] in = new Node[node.in.length];
            for(int i = 0; i < in.length; i++) in[i] = substitute(node.in[i], args, mask, done, copied);
            result = rebuild(node, in);
        }
        done.put(node, result);
        return result;
    }

    private Node rebuild(Node node, Node[] in) {
        return switch(node.op) {
            case ADD -> add(in[0], in[1]);
            case SUB -> sub(in[0], in[1]);
            case MUL -> mul(in[0], in[1]);
            case DIV -> div(in[0], in[1]);
            case REM -> rem(in[0], in[1]);
            case NEG -> neg(in[0]);
            case LT, LE, EQ, NE, GE, GT -> compare(node.op, in[0], in[1]);
            case SELECT -> select(in[0], in[1], in[2]);
            case CALL -> call((Native) node.data, in);
            case DYNAMIC -> dynamic((DynamicFunction) node.data, in);
            case TABLE -> table(node.index, (double[]) node.data, in[0]);
            case LOWRES -> lowRes((LowRes) node.data, in[0], in[1], in[2]);
            default -> make(node.op, node.value, node.index, node.data, in);
        };
    }
}
