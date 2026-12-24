package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.lang.Graph.Loop;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;


/**
 * The class of every expression that calculates the same thing: packs write the same text in many biomes. Its expressions hold it, so it goes
 * away with the last of them.
 */
final class Shared {
    private static final class Entry extends WeakReference<Shared> {
        private final int hash;

        private Entry(Shared shared) {
            super(shared, GONE);
            this.hash = shared.hash;
        }
    }

    private static final ReferenceQueue<Shared> GONE = new ReferenceQueue<>();
    private static final Int2ObjectOpenHashMap<List<Entry>> KNOWN = new Int2ObjectOpenHashMap<>();

    /** Everything about its nodes that is a number, and the rest. */
    private final long[] shape;
    private final Object[] objects;
    private final int hash;
    private final int stable;
    private Class<?> made;
    /** The nodes, in the order all that are the same have them. Only until there is a class. */
    private List<Node> nodes;

    List<Node> nodes() {
        return nodes;
    }

    int hash() {
        return hash;
    }

    /** What it is, for the name of a file. */
    String key(Store store) {
        List<String> parts = new ObjectArrayList<>();
        Reference2IntOpenHashMap<Object> first = new Reference2IntOpenHashMap<>();
        for(Object object : objects) {
            // f(x) + f(z) is not f(x) + g(z), whatever the functions are.
            first.putIfAbsent(object, parts.size());
            parts.add(first.getInt(object) + " " + switch(object) {
                case Native target -> target.method().toGenericString() + target.seeded() + target.cost();
                case com.dfsek.paralithic.functions.dynamic.DynamicFunction function -> "dynamic " + function.statefulness();
                case Params.Param ignored -> "param";
                case Shared ignored -> "lowres";
                default -> object.getClass().getName();
            });
        }
        return store.key(shape, parts);
    }

    /** @param order every node after what it needs, the result at the end */
    Shared(List<Node> order, int arguments, int inner) {
        LongArrayList shape = new LongArrayList();
        List<Object> objects = new ObjectArrayList<>();
        Reference2IntOpenHashMap<Object> numbers = new Reference2IntOpenHashMap<>(), loops = new Reference2IntOpenHashMap<>();
        shape.add(arguments);
        shape.add(inner);
        Reference2IntOpenHashMap<Node> hashes = hashes(order);
        nodes = sorted(order.getLast(), hashes);
        for(Node node : nodes) {
            numbers.put(node, numbers.size());
            shape.add(node.op.ordinal());
            shape.add(Double.doubleToRawLongBits(node.value));
            shape.add(node.index);
            nodes(shape, numbers, inputs(node, hashes));
            switch(node.data) {
                case null -> shape.add(0);
                case Loop loop -> {
                    shape.add(1);
                    if(!loops.containsKey(loop)) loops.put(loop, loops.size());
                    shape.add(loops.getInt(loop));
                    if(node.op != Graph.Op.LOOP) continue;
                    shape.add(loop.most);
                    nodes(shape, numbers, loop.next);
                    nodes(shape, numbers, loop.condition);
                }
                case double[] table -> {
                    shape.add(2);
                    shape.add(table.length);
                    for(double value : table) shape.add(Double.doubleToRawLongBits(value));
                }
                case LowRes low -> {
                    shape.add(3);
                    low.shape(shape);
                    objects.add(low.shared());
                }
                default -> {
                    shape.add(4);
                    objects.add(node.data);
                }
            }
        }
        this.shape = shape.toLongArray();
        this.objects = objects.toArray();
        int hash = Arrays.hashCode(this.shape);
        this.stable = hashes.getInt(order.getLast());
        for(Object object : this.objects) hash = hash * 31 + (object instanceof Native ? object.hashCode() : System.identityHashCode(object));
        this.hash = hash;
    }

    /** What each node is without its place, so that x + y and y + x are the same. */
    private static Reference2IntOpenHashMap<Node> hashes(List<Node> order) {
        Reference2IntOpenHashMap<Node> hashes = new Reference2IntOpenHashMap<>(order.size());
        for(Node node : order) {
            int hash = (node.op.ordinal() * 31 + Double.hashCode(node.value)) * 31 + node.index;
            hash = hash * 31 + switch(node.data) {
                case null -> 0;
                case Loop loop -> loop.most;
                case double[] table -> Arrays.hashCode(table);
                // Nothing of where it is in memory: a file from the last start has to be found again.
                case LowRes low -> low.shared().stable;
                case com.dfsek.paralithic.functions.dynamic.DynamicFunction function -> function.getArgNumber() * 31 + function.statefulness().ordinal();
                case Native target -> target.hashCode();
                default -> 7;
            };
            for(Node need : needs(node, hashes)) hash = hash * 31 + hashes.getInt(need);
            hashes.put(node, hash * 0x9E3779B9 ^ hash >>> 15);
        }
        return hashes;
    }

    private static Node[] inputs(Node node, Reference2IntOpenHashMap<Node> hashes) {
        if(!Graph.commutes(node) || hashes.getInt(node.in[0]) <= hashes.getInt(node.in[1])) return node.in;
        return new Node[]{ node.in[1], node.in[0] };
    }

    private static Node[] needs(Node node, Reference2IntOpenHashMap<Node> hashes) {
        return node.op == Graph.Op.LOOP ? Codegen.needs(node) : inputs(node, hashes);
    }

    /** Every node after what it needs, whatever order the text had. */
    private static List<Node> sorted(Node root, Reference2IntOpenHashMap<Node> hashes) {
        List<Node> out = new ObjectArrayList<>(hashes.size());
        ReferenceOpenHashSet<Node> seen = new ReferenceOpenHashSet<>(hashes.size());
        Deque<Node[]> needs = new ArrayDeque<>();
        Deque<Node> nodes = new ArrayDeque<>();
        IntArrayList places = new IntArrayList();
        for(Node next = root; ; ) {
            if(next != null && seen.add(next)) {
                nodes.push(next);
                needs.push(needs(next, hashes));
                places.push(0);
            }
            if(nodes.isEmpty()) return out;
            int at = places.popInt();
            if(at < needs.peek().length) {
                next = needs.peek()[at];
                places.push(at + 1);
            } else {
                next = null;
                out.add(nodes.pop());
                needs.pop();
            }
        }
    }

    private static void nodes(LongArrayList shape, Reference2IntOpenHashMap<Object> numbers, Node... nodes) {
        shape.add(nodes.length);
        for(Node node : nodes) shape.add(numbers.getInt(node));
    }

    private boolean same(Shared other) {
        if(hash != other.hash || objects.length != other.objects.length || !Arrays.equals(shape, other.shape)) return false;
        for(int i = 0; i < objects.length; i++) {
            // Two functions are only the same when they are one: nobody knows what is inside of them.
            if(objects[i] != other.objects[i] && !(objects[i] instanceof Native && objects[i].equals(other.objects[i]))) return false;
        }
        return true;
    }

    /** One like this that has a class, or null. */
    Shared known() {
        synchronized(KNOWN) {
            List<Entry> here = KNOWN.get(hash);
            if(here != null) for(Entry entry : here) {
                Shared shared = entry.get();
                if(shared != null && same(shared)) return shared;
            }
            return null;
        }
    }

    /** Keeps the class for the next ones, unless another thread was faster: then it is the one of that thread. */
    Shared keep(Class<?> type) {
        synchronized(KNOWN) {
            for(Object gone; (gone = GONE.poll()) != null; ) {
                List<Entry> here = KNOWN.get(((Entry) gone).hash);
                if(here == null) continue;
                here.remove(gone);
                if(here.isEmpty()) KNOWN.remove(((Entry) gone).hash);
            }
            Shared other = known();
            if(other != null) return other;
            made = type;
            nodes = null;
            KNOWN.computeIfAbsent(hash, h -> new ObjectArrayList<>(1)).add(new Entry(this));
            return this;
        }
    }

    CompiledExpression expression() {
        try {
            CompiledExpression expression = (CompiledExpression) made.getDeclaredConstructor().newInstance();
            expression.shared = this;
            return expression;
        } catch(ReflectiveOperationException e) {
            throw new IllegalStateException("Could not start the class of the expression", e);
        }
    }
}
