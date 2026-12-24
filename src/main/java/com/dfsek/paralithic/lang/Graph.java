package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.natives.NativeMath;
import com.dfsek.paralithic.node.Statefulness;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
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

    private Mode mode;
    /** Where what is being read is written, for who asks what each line costs. */
    Place at = null;

    /** @param file the name of an include, or null */
    record Place(String file, int line) {
    }

    Mode mode() {
        return mode;
    }

    /** From now on. What is already made stays. */
    void mode(Mode mode) {
        this.mode = mode;
    }

    private final Map<Key, Node> known = new Object2ObjectOpenHashMap<>();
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
        /** data: double[], index: what of it, a constant of {@link Route}; in: x and z. */
        PATH,
        /** data: {@link Params.Param} */
        PARAM,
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
        final Place place;

        private Node(int id, Op op, Node[] in, double value, int index, Object data, Place place) {
            this.id = id;
            this.place = place;
            this.op = op;
            this.in = in;
            this.value = value;
            this.index = index;
            this.data = data;
            long args = op == Op.ARG ? 1L << Math.min(index, 63) : 0;
            Set<Loop> loops = op == Op.VAR ? Set.of((Loop) data) : Set.of();
            boolean stateful = op == Op.DYNAMIC && ((DynamicFunction) data).statefulness() == Statefulness.STATEFUL;
            long cost = own(op, data);
            List<Node> all = in.length == 0 ? List.of() : new ObjectArrayList<>(Arrays.asList(in));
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
                loops = new ObjectOpenHashSet<>(loops);
                loops.remove((Loop) data);
            }
            this.args = args;
            this.loops = loops;
            this.stateful = stateful;
            this.cost = (int) Math.min(cost, 1_000_000);
        }

        /** About how many additions it costs without what it needs. */
        static int own(Op op, Object data) {
            return switch(op) {
                case CONST, ARG, VAR, LOOP_OUT -> 0;
                case DIV, REM -> 4;
                case SELECT, TABLE -> 3;
                case CALL -> ((Native) data).cost();
                case DYNAMIC -> 60;
                case LOWRES -> 25;
                case PATH -> 2 * ((double[]) data).length / 4 + 5;
                default -> 1;
            };
        }

        private static Set<Loop> union(Set<Loop> a, Set<Loop> b) {
            if(a.isEmpty() || b.containsAll(a)) return b;
            if(a.containsAll(b)) return a;
            Set<Loop> out = new ObjectOpenHashSet<>(a);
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

    Graph(Mode mode) {
        this.mode = mode;
    }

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
        return new Node(count, op, in, value, index, data, at);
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

    Node path(int part, double[] path, Node x, Node z) {
        if(x.isConst() && z.isConst()) return constant(Route.at(part, path, x.value, z.value));
        return make(Op.PATH, 0, part, path, x, z);
    }

    Node param(Params.Param param) {
        return make(Op.PARAM, 0, 0, param);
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
        if(mode != Mode.NORMAL) return looseAdd(a, b);
        return plainAdd(a, b);
    }

    private Node plainAdd(Node a, Node b) {
        if(b.op == Op.NEG) return sub(a, b.in[0]);
        if(a.op == Op.NEG && !(a.stateful && b.stateful)) return sub(b, a.in[0]);
        return a.id < b.id ? make(Op.ADD, 0, 0, null, a, b) : make(Op.ADD, 0, 0, null, b, a);
    }

    Node sub(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value - b.value);
        if(b.is(0)) return a;
        if(a == b && !a.stateful) return constant(0);
        if(b.op == Op.NEG) return add(a, b.in[0]);
        if(mode != Mode.NORMAL) return looseSub(a, b);
        return make(Op.SUB, 0, 0, null, a, b);
    }

    Node mul(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value * b.value);
        if(a.is(1)) return b;
        if(b.is(1)) return a;
        if(a.is(0) || b.is(0)) return constant(0);
        if(a.is(-1)) return neg(b);
        if(b.is(-1)) return neg(a);
        if(a.op == Op.NEG && b.op == Op.NEG) return mul(a.in[0], b.in[0]);
        return mode == Mode.NORMAL ? product(a, b) : looseMul(a, b);
    }

    private Node product(Node a, Node b) {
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
        if(a.is(0) && !b.stateful) return constant(0);
        if(mode != Mode.NORMAL) return looseDiv(a, b);
        // By a power of two the inverse is exact, and a multiplication is several times faster.
        if(b.isConst() && b.value != 0 && Math.abs(Math.getExponent(b.value)) < 1000 && Math.scalb(1.0, Math.getExponent(b.value)) == Math.abs(b.value)) {
            return mul(a, constant(1 / b.value));
        }
        return make(Op.DIV, 0, 0, null, a, b);
    }

    // ------------------------------------------------------------------ the same up to rounding

    /** Whether a factor or a term of it can be joined with others: a number that is large or small enough would be lost. */
    private static boolean fits(double value) {
        double size = Math.abs(value);
        return size > 1e-150 && size < 1e150;
    }

    /** The constant a product has, or the one it is divided by. Null when there is none. */
    private static Node factor(Node node) {
        if(node.op == Op.MUL) for(Node in : node.in) if(in.isConst() && fits(in.value)) return in;
        return node.op == Op.DIV && node.in[1].isConst() && fits(node.in[1].value) ? node.in[1] : null;
    }

    private static double over(Node node) {
        Node factor = factor(node);
        return node.op == Op.NEG ? -1 : factor == null || node.op == Op.DIV ? 1 : factor.value;
    }

    private static double under(Node node) {
        Node factor = factor(node);
        return factor == null || node.op != Op.DIV ? 1 : factor.value;
    }

    /** Without its factor. */
    private static Node bare(Node node) {
        if(node.op == Op.NEG) return node.in[0];
        Node factor = factor(node);
        return factor == null ? node : node.in[0] == factor ? node.in[1] : node.in[0];
    }

    private static boolean isScaled(Node node) {
        return node.op == Op.NEG || factor(node) != null;
    }

    /** node * over / under, with one constant for all of it. A division by a whole number stays one: x / 49 has to be a whole number where it was. */
    private Node scaled(Node node, double over, double under) {
        while(isScaled(node)) {
            over *= over(node);
            under *= under(node);
            node = bare(node);
        }
        if(node.isConst()) return constant(node.value * over / under);
        if(over == under) return node;
        if(over == -under) return make(Op.NEG, 0, 0, null, node);
        double value = over / under, inverse = under / over;
        // x * 2 / 98 as well
        if(mode == Mode.FAST && value != Math.rint(value) && inverse == Math.rint(inverse) && Math.scalb(1.0, Math.getExponent(inverse)) != Math.abs(inverse)) {
            return make(Op.DIV, 0, 0, null, node, constant(inverse));
        }
        return product(constant(value), node);
    }

    private Node looseMul(Node a, Node b) {
        if(a.isConst() && !fits(a.value) || b.isConst() && !fits(b.value)) return product(a, b);
        if(a.isConst()) return scaled(b, a.value, 1);
        if(b.isConst()) return scaled(a, b.value, 1);
        if(isScaled(a) || isScaled(b)) {
            double over = over(a) * over(b), under = under(a) * under(b);
            return fits(over) && fits(under) ? scaled(mul(bare(a), bare(b)), over, under) : product(a, b);
        }
        if(mode == Mode.ULTRA && a == b && calls(a, Functions.SQRT) && !a.stateful) return a.in[0];
        return product(a, b);
    }

    private Node looseDiv(Node a, Node b) {
        if(b.isConst()) return fits(b.value) ? scaled(a, 1, b.value) : make(Op.DIV, 0, 0, null, a, b);
        if(a == b && !a.stateful) return constant(1);
        if(a.isConst()) {
            double value = a.value * under(b) / over(b);
            return isScaled(b) && fits(value) ? div(constant(value), bare(b)) : make(Op.DIV, 0, 0, null, a, b);
        }
        if(isScaled(a) || isScaled(b)) {
            double over = over(a) * under(b), under = under(a) * over(b);
            return fits(over) && fits(under) ? scaled(div(bare(a), bare(b)), over, under) : make(Op.DIV, 0, 0, null, a, b);
        }
        if(mode == Mode.ULTRA && !b.stateful) {
            if(calls(b, Functions.SQRT) && !a.stateful) {
                if(a == b.in[0]) return b;
                if(a.op == Op.MUL) for(int i = 0; i < 2; i++) if(a.in[i] == b.in[0]) return mul(a.in[1 - i], b);
            }
            if(a.op == Op.DIV) return div(a.in[0], mul(a.in[1], b));
        }
        return make(Op.DIV, 0, 0, null, a, b);
    }

    /** The constant that is added to it, or 0. */
    private static double term(Node node) {
        if(node.isConst()) return fits(node.value) ? node.value : 0;
        if(node.op == Op.ADD) for(Node in : node.in) if(in.isConst() && fits(in.value)) return in.value;
        return node.op == Op.SUB && node.in[0].isConst() && fits(node.in[0].value) ? node.in[0].value : 0;
    }

    /** Without its term. */
    private Node rest(Node node) {
        if(term(node) == 0) return node;
        if(node.isConst()) return constant(0);
        if(node.op == Op.SUB) return neg(node.in[1]);
        return node.in[0].isConst() && node.in[0].value == term(node) ? node.in[1] : node.in[0];
    }

    private Node moved(Node node, double term) {
        term += term(node);
        node = rest(node);
        if(node.isConst()) return constant(node.value + term);
        if(term == 0) return node;
        return node.op == Op.NEG ? make(Op.SUB, 0, 0, null, constant(term), node.in[0]) : plainAdd(node, constant(term));
    }

    private Node looseAdd(Node a, Node b) {
        if(term(a) != 0 || term(b) != 0) {
            if(a.isConst() && b.op != Op.ADD && b.op != Op.SUB) return moved(b, term(a) == 0 ? a.value : term(a));
            if(b.isConst() && a.op != Op.ADD && a.op != Op.SUB) return moved(a, term(b) == 0 ? b.value : term(b));
            return moved(add(rest(a), rest(b)), term(a) + term(b));
        }
        Node joined = joined(a, b, 1);
        return joined == null ? plainAdd(a, b) : joined;
    }

    private Node looseSub(Node a, Node b) {
        if(a.is(0)) return neg(b);
        if(term(a) != 0 || term(b) != 0) {
            if(a.isConst() && term(b) == 0) return make(Op.SUB, 0, 0, null, a, b);
            return moved(sub(rest(a), rest(b)), term(a) - term(b));
        }
        Node joined = joined(a, b, -1);
        return joined == null ? make(Op.SUB, 0, 0, null, a, b) : joined;
    }

    /** x * 3 + x * 2 is x * 5, and in ultra x * y + x * z is x * (y + z). Null when they have nothing in common. */
    private Node joined(Node a, Node b, int sign) {
        if(a.stateful || b.stateful) return null;
        Node x = bare(a), y = bare(b);
        if(x == y) {
            double factor = over(a) / under(a) + sign * over(b) / under(b);
            return factor == 0 ? constant(0) : fits(factor) ? scaled(x, factor, 1) : null;
        }
        if(mode != Mode.ULTRA || a.op != Op.MUL || b.op != Op.MUL || factor(a) != null || factor(b) != null) return null;
        for(int i = 0; i < 2; i++) for(int j = 0; j < 2; j++) if(a.in[i] == b.in[j]) {
            return mul(a.in[i], sign > 0 ? add(a.in[1 - i], b.in[1 - j]) : sub(a.in[1 - i], b.in[1 - j]));
        }
        return null;
    }

    Node rem(Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(a.value % b.value);
        if(a.is(0) && !b.stateful) return constant(0); // the slowest of all operations
        return make(Op.REM, 0, 0, null, a, b);
    }

    Node neg(Node a) {
        if(a.isConst()) return constant(-a.value);
        if(a.op == Op.NEG) return a.in[0];
        if(mode != Mode.NORMAL) {
            if(a.op == Op.SUB) return sub(a.in[1], a.in[0]);
            if(factor(a) != null) return scaled(a, -1, 1);
        }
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
            if(mode != Mode.NORMAL && !a.stateful && Math.abs(p) <= 64 && Math.floor(p * 2) == p * 2) {
                if(p < 0) return div(constant(1), pow(a, constant(-p)));
                return mul(pow(a, constant(p - 0.5)), call(Functions.SQRT, a));
            }
        }
        return call(Functions.POW, a, b);
    }

    Node compare(Op op, Node a, Node b) {
        if(a.isConst() && b.isConst()) return constant(holds(op, a.value, b.value) ? 1 : 0);
        if(a == b && !a.stateful && (op == Op.LT || op == Op.GE)) return constant(op == Op.GE ? 1 : 0); // the others are not the same for NaN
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
        if(otherwise.op == Op.SELECT && otherwise.in[0] == condition && !condition.stateful) otherwise = otherwise.in[2];
        if(then == otherwise && !then.stateful && !condition.stateful) return then;
        // Not a: the sides change places. What is an && or an || stays, those jump without a value in between.
        if(condition.op == Op.EQ && condition.in[1].is(0) && !otherwise.is(0) && !(then.isConst() && then.value != 0)) {
            return select(condition.in[0], otherwise, then);
        }
        return make(Op.SELECT, 0, 0, null, condition, then, otherwise);
    }

    Node call(Native target, Node... in) {
        if(!target.seeded()) {
            boolean constant = true;
            for(Node node : in) constant &= node.isConst();
            if(constant) return constant(invoke(target, 0, Arrays.stream(in).mapToDouble(n -> n.value).toArray()));
        }
        target = Functions.quicker(target, mode);
        if(mode == Mode.ULTRA && target.equals(Functions.SQRT) && in[0].op == Op.MUL && in[0].in[0] == in[0].in[1] && !in[0].stateful) return call(ABS, in[0].in[0]);
        Node simple = simple(target, in);
        return simple == null ? make(Op.CALL, 0, 0, target, in) : simple;
    }

    private static final Native MAX = Functions.ALL.get("max").getFirst(), MIN = Functions.ALL.get("min").getFirst(), ABS = Functions.ALL.get("abs").getFirst(),
        FLOOR = Functions.ALL.get("floor").getFirst(), CEIL = Functions.ALL.get("ceil").getFirst(), ROUND = Functions.ALL.get("round").getFirst();

    private static boolean calls(Node node, Native target) {
        return node.op == Op.CALL && node.data.equals(target);
    }

    /** What gives the very same bits with less, or null. */
    private Node simple(Native target, Node[] in) {
        if(target.equals(MAX) || target.equals(MIN)) {
            boolean max = target.equals(MAX);
            Node a = in[0], b = in[1];
            if(a.stateful || b.stateful) return null;
            if(a == b) return a;
            if(a.isConst()) {
                Node swap = a;
                a = b;
                b = swap;
            }
            if(b.isConst()) {
                if(max ? least(a, 0) >= b.value : most(a, 0) <= b.value) return a;
                if(calls(a, target)) for(int i = 0; i < 2; i++) {
                    if(a.in[i].isConst()) return call(target, a.in[1 - i], constant(max ? Math.max(a.in[i].value, b.value) : Math.min(a.in[i].value, b.value)));
                }
            }
            return a.id < b.id ? make(Op.CALL, 0, 0, target, a, b) : make(Op.CALL, 0, 0, target, b, a);
        }
        if(target.equals(ABS)) return in[0].op == Op.NEG ? call(ABS, in[0].in[0]) : least(in[0], 0) >= 0 ? in[0] : null;
        if(target.equals(FLOOR) || target.equals(CEIL)) return calls(in[0], FLOOR) || calls(in[0], CEIL) || calls(in[0], ROUND) ? in[0] : null;
        return target.equals(ROUND) && calls(in[0], ROUND) ? in[0] : null;
    }

    private static final int DEEP = 6;

    /** It is never less than this, unless it is NaN. When this is 0 it is never -0 either. */
    private static double least(Node node, int depth) {
        if(node.isConst()) return node.value;
        if(node.isTruth()) return 0;
        if(depth == DEEP) return Double.NEGATIVE_INFINITY;
        if(node.op == Op.MUL && node.in[0] == node.in[1] && !node.stateful) return 0;
        if(calls(node, ABS)) return 0;
        if(calls(node, MAX)) return Math.max(least(node.in[0], depth + 1), least(node.in[1], depth + 1));
        if(calls(node, MIN)) return Math.min(least(node.in[0], depth + 1), least(node.in[1], depth + 1));
        return Double.NEGATIVE_INFINITY;
    }

    /** It is never more than this, unless it is NaN. */
    private static double most(Node node, int depth) {
        if(node.isConst()) return node.value;
        if(node.isTruth()) return 1;
        if(depth == DEEP) return Double.POSITIVE_INFINITY;
        if(calls(node, MAX)) return Math.max(most(node.in[0], depth + 1), most(node.in[1], depth + 1));
        if(calls(node, MIN)) return Math.min(most(node.in[0], depth + 1), most(node.in[1], depth + 1));
        return Double.POSITIVE_INFINITY;
    }

    /** Whether its two inputs can change places without changing a bit. */
    static boolean commutes(Node node) {
        return !node.stateful && node.in.length == 2 && (node.op == Op.ADD || node.op == Op.MUL || calls(node, MAX) || calls(node, MIN));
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
        return substitute(node, args, mask, new Object2ObjectOpenHashMap<>(), new ObjectOpenHashSet<>());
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
            case PATH -> path(node.index, (double[]) node.data, in[0], in[1]);
            case LOWRES -> lowRes((LowRes) node.data, in[0], in[1], in[2]);
            default -> make(node.op, node.value, node.index, node.data, in);
        };
    }
}
