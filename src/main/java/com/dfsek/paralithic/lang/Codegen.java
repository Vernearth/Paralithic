package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.lang.Graph.Loop;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;
import com.dfsek.paralithic.util.DynamicClassLoader;
import org.objectweb.asm.*;

import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.*;

import static org.objectweb.asm.Opcodes.*;


/**
 * Makes a Java class of a {@link Graph}.
 * <p>
 * Each node belongs to a region: the whole method, one side of an if, the body of a loop. It is the smallest one with
 * everything that uses the node, so what both sides of an if need is calculated before it, what only one needs is
 * calculated there, and what does not change in a loop is calculated once outside.
 */
final class Codegen {
    /** HotSpot never compiles a method with more than 8000 bytes: it would run interpreted, fifty times slower. */
    private static final int MOST_BYTES = 7600;
    private static final int COLUMN_COST = 20;

    private static final String HERE = "com/dfsek/paralithic/lang/";
    private static final String CONTEXT = Type.getInternalName(Context.class), DYNAMIC = Type.getInternalName(DynamicFunction.class);
    private static final String COLUMN = HERE + "Column", LOWRES = HERE + "LowRes", LIB = HERE + "Lib", BASE = HERE + "CompiledExpression";
    /** Every method that is not evaluate starts with the context, the seed and the column. */
    private static final String HEAD = "L" + CONTEXT + ";JL" + COLUMN + ";";
    private static final int HEAD_SLOTS = 4;

    private static final class Region {
        private final Region parent;
        private final int depth;
        private final Loop loop;

        private Region(Region parent, Loop loop) {
            this.parent = parent;
            this.depth = parent == null ? 0 : parent.depth + 1;
            this.loop = loop;
        }

        private boolean inside(Region other) {
            Region at = this;
            while(at.depth > other.depth) at = at.parent;
            return at == other;
        }

        private static Region common(Region a, Region b) {
            if(a == null) return b;
            while(a != b) {
                if(a.depth >= b.depth) a = a.parent;
                else b = b.parent;
            }
            return a;
        }
    }

    private final Node root;
    private final int arguments, inner;
    /** A bit for each argument that does not say which column it is. */
    private final long changing;
    private final int partSize;

    private final List<Node> order = new ObjectArrayList<>();
    private final Map<Node, Region> regions = new Object2ObjectOpenHashMap<>();
    private final Map<Node, Region[]> arms = new Object2ObjectOpenHashMap<>();
    private final Map<Node, Region> own = new Object2ObjectOpenHashMap<>();
    private final Map<Node, Integer> uses = new Object2IntOpenHashMap<>();
    private final Map<Node, Integer> columns = new Object2IntLinkedOpenHashMap<>();
    private final Set<Node> parts = new ObjectOpenHashSet<>();

    private final List<Object> objects = new ObjectArrayList<>();
    private final Map<Object, Integer> objectIndex = new Reference2IntOpenHashMap<>();
    private final Deque<Runnable> waiting = new ArrayDeque<>();
    private ClassWriter writer;
    private String name;
    private Labels labels;
    private int methods = 0, largest = 0;

    private Codegen(Node root, int arguments, int inner, int partSize) {
        this.root = root;
        this.arguments = arguments;
        this.inner = inner;
        long bits = inner < 0 ? 0 : 1L << inner;
        // Too many to compare them all: a column is where it is, and what comes after that can change inside of it, as the depth of a ground.
        if(inner >= 0 && arguments > Column.MOST + 1) for(int i = inner + 2; i < arguments; i++) bits |= 1L << i;
        this.changing = bits;
        this.partSize = partSize;
    }

    /** @param inner the argument that changes fastest, as y in a terrain, or -1: what does not depend on it is kept */
    static CompiledExpression compile(Node root, int arguments, int inner, Labels labels) {
        Codegen nodes = new Codegen(root, arguments, inner, Integer.MAX_VALUE);
        nodes.sort();
        Shared shared = new Shared(nodes.order, arguments, inner), known = shared.known();
        if(known == null) {
            CompiledExpression first = first(root, arguments, inner, shared, labels);
            known = shared.keep(first.getClass());
            if(known == shared) {
                first.shared = shared;
                return first;
            }
        }
        return known.expression();
    }

    private static CompiledExpression first(Node root, int arguments, int inner, Shared shared, Labels labels) {
        Store store = Store.now();
        String name = HERE + labels.type() + "_" + Integer.toHexString(shared.hash());
        if(store == null) {
            Codegen made = make(root, arguments, inner, name, labels);
            return load(name, made.bytes, made.objects.toArray());
        }
        String key = shared.key(store);
        Store.Made known = store.read(key);
        if(known != null) {
            Object[] objects = new Object[known.objects().length];
            for(int i = 0; i < objects.length; i++) {
                int from = known.objects()[i];
                objects[i] = from < 0 ? Column.each(-from) : shared.nodes().get(from).data;
            }
            return load(known.name(), known.bytes(), objects);
        }
        Codegen made = make(root, arguments, inner, name, labels);
        int[] from = new int[made.objects.size()];
        for(int i = 0; i < from.length; i++) {
            Object object = made.objects.get(i);
            if(object instanceof ThreadLocal<?>) {
                from[i] = -made.columns.size();
                continue;
            }
            while(shared.nodes().get(from[i]).data != object) from[i]++;
        }
        store.write(key, new Store.Made(name, made.bytes, from));
        return load(name, made.bytes, made.objects.toArray());
    }

    private static Codegen make(Node root, int arguments, int inner, String name, Labels labels) {
        try {
            return sized(root, arguments, inner, name, labels);
        } catch(StackOverflowError deep) {
            // A long chain of operations. Not worth the care everywhere for what a larger stack solves.
            Codegen[] out = new Codegen[1];
            Throwable[] error = new Throwable[1];
            Thread thread = new Thread(null, () -> {
                try {
                    out[0] = sized(root, arguments, inner, name, labels);
                } catch(Throwable e) {
                    error[0] = e;
                }
            }, "Paralithic", 512L << 20);
            thread.start();
            try {
                thread.join();
            } catch(InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if(error[0] != null) throw new IllegalStateException("Could not compile the expression", error[0]);
            return out[0];
        }
    }

    private byte[] bytes;

    private static Codegen sized(Node root, int arguments, int inner, String name, Labels labels) {
        Codegen best = null;
        for(int size : new int[]{ Integer.MAX_VALUE, 3000, 1200, 500, 200, 80 }) {
            Codegen codegen = new Codegen(root, arguments, inner, size);
            codegen.name = name;
            codegen.labels = labels;
            try {
                codegen.bytes = codegen.write();
            } catch(MethodTooLargeException e) {
                continue;
            }
            if(best == null || codegen.largest < best.largest) best = codegen;
            if(codegen.largest <= MOST_BYTES) break;
        }
        if(best == null) throw new IllegalStateException("The expression is too large for a Java method");
        return best;
    }

    private static CompiledExpression load(String name, byte[] bytes, Object[] objects) {
        Bridge.leave(objects);
        try {
            // A loader for each class: it goes away when the expression does.
            return (CompiledExpression) new DynamicClassLoader().defineClass(name.replace('/', '.'), bytes).getDeclaredConstructor().newInstance();
        } catch(ReflectiveOperationException e) {
            throw new IllegalStateException("Could not start the class of the expression", e);
        } finally {
            Bridge.take();
        }
    }

    // ------------------------------------------------------------------ where everything is calculated

    static Node[] needs(Node node) {
        if(node.op != Op.LOOP) return node.in;
        Loop loop = (Loop) node.data;
        Node[] all = Arrays.copyOf(node.in, node.in.length + loop.next.length + 1);
        System.arraycopy(loop.next, 0, all, node.in.length, loop.next.length);
        all[all.length - 1] = loop.condition;
        return all;
    }

    /** Every node after what it needs. */
    private void sort() {
        Set<Node> done = new ObjectOpenHashSet<>();
        Deque<Node> nodes = new ArrayDeque<>();
        Deque<int[]> places = new ArrayDeque<>();
        nodes.push(root);
        places.push(new int[1]);
        done.add(root);
        while(!nodes.isEmpty()) {
            Node[] needs = needs(nodes.peek());
            int at = places.peek()[0]++;
            if(at < needs.length) {
                if(done.add(needs[at])) {
                    nodes.push(needs[at]);
                    places.push(new int[1]);
                }
            } else {
                order.add(nodes.pop());
                places.pop();
            }
        }
        for(Node node : order) for(Node need : needs(node)) uses.merge(need, 1, Integer::sum);
        uses.merge(root, 1, Integer::sum);
    }

    private static boolean trivial(Node node) {
        return switch(node.op) {
            case CONST, ARG, VAR, LOOP_OUT, LOOP -> true;
            default -> false;
        };
    }

    private boolean varies(Node node) {
        return (node.args & changing) != 0 || !node.loops.isEmpty() || node.stateful;
    }

    /** What is worth keeping for a column: the largest calculations without y in it, and the ones they share. */
    private void columns() {
        if(inner < 0 || arguments - Long.bitCount(changing) > Column.MOST) return;
        Map<Node, Boolean> wanted = new Object2BooleanOpenHashMap<>();
        if(!varies(root)) wanted.put(root, true);
        for(Node node : order) {
            for(Node need : needs(node)) if(varies(node) && !varies(need)) wanted.put(need, true);
            if(uses.get(node) > 1 && !varies(node)) wanted.put(node, true);
        }
        List<Node> chosen = new ObjectArrayList<>();
        for(Node node : order) if(wanted.containsKey(node) && !trivial(node) && node.cost >= COLUMN_COST) chosen.add(node);
        chosen.sort(Comparator.comparingInt(node -> -node.cost));
        for(Node node : chosen.subList(0, Math.min(64, chosen.size()))) columns.put(node, columns.size());
    }

    /** What gets a method of its own, so that none is too large to be compiled. */
    private void parts() {
        if(partSize == Integer.MAX_VALUE) return;
        // The code of a node is where everything that uses it is: what it adds to is the last node all of them lead to.
        Map<Node, Node> to = new Object2ObjectOpenHashMap<>();
        Map<Node, Integer> depths = new Object2IntOpenHashMap<>();
        for(int i = order.size() - 1; i >= 0; i--) {
            Node node = order.get(i);
            Node owner = to.get(node);
            depths.put(node, owner == null ? 0 : depths.get(owner) + 1);
            for(Node need : needs(node)) {
                Node a = to.get(need), b = node;
                while(a != null && a != b) {
                    if(depths.get(a) >= depths.get(b)) a = to.get(a);
                    else b = to.get(b);
                }
                to.put(need, b);
            }
        }
        Map<Node, Integer> inside = new Object2IntOpenHashMap<>();
        for(Node node : order) {
            int size = switch(node.op) {
                case CONST, ARG, VAR, LOOP_OUT -> 3;
                case SELECT -> 14;
                case LOOP -> 40;
                case CALL, DYNAMIC, TABLE, LOWRES, PATH -> 12;
                case LT, LE, EQ, NE, GE, GT -> 9;
                default -> 1;
            };
            size += 4 * needs(node).length + inside.getOrDefault(node, 0);
            if(size > partSize && !trivial(node)) {
                parts.add(node);
                size = 12;
            }
            if(to.get(node) != null) inside.merge(to.get(node), size, Integer::sum);
        }
    }

    private void regions() {
        Region whole = new Region(null, null);
        regions.put(root, whole);
        for(int i = order.size() - 1; i >= 0; i--) {
            Node node = order.get(i);
            Region region = regions.get(node);
            if(!node.stateful) {
                // Out of every loop it does not change in, up to the first where it does.
                for(Region at = region; at != null; at = at.parent) {
                    if(at.loop == null) continue;
                    if(node.loops.contains(at.loop)) break;
                    region = at.parent;
                }
                regions.put(node, region);
            }
            Region inside = region;
            if(parts.contains(node) || columns.containsKey(node)) own.put(node, inside = new Region(region, null));
            if(node.op == Op.SELECT) {
                Region[] two = { new Region(inside, null), new Region(inside, null) };
                arms.put(node, two);
                use(node.in[0], inside);
                use(node.in[1], two[0]);
                use(node.in[2], two[1]);
            } else if(node.op == Op.LOOP) {
                Loop loop = (Loop) node.data;
                Region body = new Region(inside, loop);
                arms.put(node, new Region[]{ body });
                for(Node first : node.in) use(first, inside);
                for(Node next : loop.next) use(next, body);
                use(loop.condition, body);
            } else for(Node need : node.in) use(need, inside);
        }
    }

    private void use(Node node, Region region) {
        regions.merge(node, region, Region::common);
    }

    // ------------------------------------------------------------------ the class

    private byte[] write() {
        sort();
        columns();
        parts();
        regions();
        writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String a, String b) {
                return "java/lang/Object";
            }
        };
        writer.visit(V17, ACC_PUBLIC | ACC_FINAL, name, null, BASE, null);
        // The lines are of the text, for a profiler to show them.
        writer.visitSource(labels.type(), null);
        MethodVisitor constructor = writer.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(ALOAD, 0);
        constructor.visitMethodInsn(INVOKESPECIAL, BASE, "<init>", "()V", false);
        constructor.visitInsn(RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();

        // With few arguments they come as they are, and the one with an array only hands them over.
        boolean direct = arguments >= 1 && arguments <= 4;
        String array = "(L" + CONTEXT + ";[D)D", plain = direct ? "(L" + CONTEXT + ";" + "D".repeat(arguments) + ")D" : array;
        if(direct) {
            MethodVisitor over = writer.visitMethod(ACC_PUBLIC | ACC_FINAL, "evaluate", array, null, null);
            over.visitCode();
            over.visitVarInsn(ALOAD, 0);
            over.visitVarInsn(ALOAD, 1);
            for(int i = 0; i < arguments; i++) {
                over.visitVarInsn(ALOAD, 2);
                push(over, i);
                over.visitInsn(DALOAD);
            }
            over.visitMethodInsn(INVOKEVIRTUAL, name, "evaluate", plain, false);
            over.visitInsn(DRETURN);
            over.visitMaxs(0, 0);
            over.visitEnd();
        }
        Sized mv = new Sized(writer.visitMethod(ACC_PUBLIC | ACC_FINAL, "evaluate", plain, null, null));
        mv.visitCode();
        // this, context, the arguments; then the seed and the column.
        int free = direct ? 2 + arguments * 2 : 3;
        Body body = new Body(mv, 1, free, free + 2, free + 3);
        boolean seeded = false;
        for(Node node : order) seeded |= node.op == Op.CALL && ((Native) node.data).seeded();
        if(seeded) {
            mv.visitVarInsn(ALOAD, 1);
            mv.visitMethodInsn(INVOKESTATIC, LIB, "key", "(L" + CONTEXT + ";)J", false);
        } else mv.visitInsn(LCONST_0);
        mv.visitVarInsn(LSTORE, free);
        if(columns.isEmpty()) mv.visitInsn(ACONST_NULL);
        else {
            object(mv, Column.each(columns.size()), "java/lang/ThreadLocal");
            mv.visitVarInsn(ALOAD, 1);
            int given = 0;
            for(int i = 0; i < arguments; i++) {
                if((changing >> i & 1) != 0) continue;
                if(direct) mv.visitVarInsn(DLOAD, 2 + i * 2);
                else {
                    mv.visitVarInsn(ALOAD, 2);
                    push(mv, i);
                    mv.visitInsn(DALOAD);
                }
                given++;
            }
            for(; given < Column.MOST; given++) mv.visitInsn(DCONST_0);
            mv.visitMethodInsn(INVOKESTATIC, COLUMN, "open", "(Ljava/lang/ThreadLocal;L" + CONTEXT + ";DDD)L" + COLUMN + ";", false);
        }
        mv.visitVarInsn(ASTORE, free + 2);
        for(Node node : order) {
            if(node.op != Op.ARG) continue;
            if(direct) {
                body.slots.put(node, 2 + node.index * 2);
                continue;
            }
            mv.visitVarInsn(ALOAD, 2);
            push(mv, node.index);
            mv.visitInsn(DALOAD);
            body.store(node);
        }
        body.gen(root);
        mv.visitInsn(DRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        largest = mv.bytes;
        while(!waiting.isEmpty()) waiting.poll().run();

        MethodVisitor start = writer.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
        start.visitCode();
        if(!objects.isEmpty()) {
            start.visitMethodInsn(INVOKESTATIC, HERE + "Bridge", "take", "()[Ljava/lang/Object;", false);
            start.visitVarInsn(ASTORE, 0);
            for(int i = 0; i < objects.size(); i++) {
                String type = types.get(i);
                writer.visitField(ACC_STATIC | ACC_FINAL, "o" + i, descriptor(type), null, null).visitEnd();
                start.visitVarInsn(ALOAD, 0);
                push(start, i);
                start.visitInsn(AALOAD);
                start.visitTypeInsn(CHECKCAST, type);
                start.visitFieldInsn(PUTSTATIC, name, "o" + i, descriptor(type));
            }
        }
        start.visitInsn(RETURN);
        start.visitMaxs(0, 0);
        start.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private final List<String> types = new ObjectArrayList<>();

    private static String descriptor(String type) {
        return type.startsWith("[") ? type : "L" + type + ";";
    }

    /** A constant of the class. */
    private void object(MethodVisitor mv, Object object, String type) {
        int index = objectIndex.computeIfAbsent(object, o -> {
            objects.add(o);
            types.add(type);
            return objects.size() - 1;
        });
        mv.visitFieldInsn(GETSTATIC, name, "o" + index, descriptor(type));
    }

    private static void push(MethodVisitor mv, int value) {
        if(value >= -1 && value <= 5) mv.visitInsn(ICONST_0 + value);
        else if(value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) mv.visitIntInsn(BIPUSH, value);
        else if(value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) mv.visitIntInsn(SIPUSH, value);
        else mv.visitLdcInsn(value);
    }

    /** Counts the bytes of a method, a little too many. */
    private static final class Sized extends MethodVisitor {
        private int bytes = 0;

        private Sized(MethodVisitor mv) {
            super(ASM9, mv);
        }

        @Override
        public void visitInsn(int opcode) {
            bytes++;
            super.visitInsn(opcode);
        }

        @Override
        public void visitVarInsn(int opcode, int index) {
            bytes += index < 4 ? 1 : index < 256 ? 2 : 4;
            super.visitVarInsn(opcode, index);
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            bytes += 3;
            super.visitIntInsn(opcode, operand);
        }

        @Override
        public void visitLdcInsn(Object value) {
            bytes += 3;
            super.visitLdcInsn(value);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            bytes += 3;
            super.visitFieldInsn(opcode, owner, name, descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            bytes += opcode == INVOKEINTERFACE ? 5 : 3;
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            bytes += 3;
            super.visitJumpInsn(opcode, label);
        }

        @Override
        public void visitIincInsn(int index, int increment) {
            bytes += 6;
            super.visitIincInsn(index, increment);
        }
    }


    /** A method while it is written. */
    private final class Body {
        private final Sized mv;
        private final int context, seed, column;
        private int next;
        private final Map<Node, Integer> slots = new Object2IntOpenHashMap<>();
        private final Map<Loop, Integer> loops = new Object2IntOpenHashMap<>();

        private Body(Sized mv, int context, int seed, int column, int next) {
            this.mv = mv;
            this.context = context;
            this.seed = seed;
            this.column = column;
            this.next = next;
        }

        private int reserve(int size) {
            int slot = next;
            next += size;
            return slot;
        }

        private void store(Node node) {
            int slot = reserve(2);
            mv.visitVarInsn(DSTORE, slot);
            slots.put(node, slot);
        }

        /** Leaves the value on the stack. */
        private void gen(Node node) {
            Integer slot = slots.get(node);
            if(slot != null) {
                mv.visitVarInsn(DLOAD, slot);
                return;
            }
            switch(node.op) {
                case CONST -> {
                    if(node.value == 1) mv.visitInsn(DCONST_1);
                    else if(node.value == 0 && 1 / node.value > 0) mv.visitInsn(DCONST_0);
                    else mv.visitLdcInsn(node.value);
                    return;
                }
                case VAR -> {
                    mv.visitVarInsn(DLOAD, loops.get((Loop) node.data) + node.index * 2);
                    return;
                }
                case LOOP_OUT -> {
                    Loop loop = (Loop) node.in[0].data;
                    if(!loops.containsKey(loop)) loop(node.in[0]);
                    mv.visitVarInsn(DLOAD, loops.get(loop) + node.index * 2);
                    return;
                }
                default -> {
                }
            }
            if(parts.contains(node)) part(node);
            else if(columns.containsKey(node)) kept(node);
            else raw(node);
            if(uses.get(node) > 1) {
                mv.visitInsn(DUP2);
                store(node);
            }
        }

        /** Calculates it now and leaves nothing on the stack, for what comes after a jump to find it. */
        private void ready(Node node) {
            if(slots.containsKey(node) || node.op == Op.CONST || node.op == Op.VAR) return;
            if(node.op == Op.LOOP) {
                if(!loops.containsKey((Loop) node.data)) loop(node);
                return;
            }
            if(node.op == Op.LOOP_OUT) {
                ready(node.in[0]);
                return;
            }
            gen(node);
            if(slots.containsKey(node)) mv.visitInsn(POP2);
            else store(node);
        }

        /** Everything these need that belongs outside of the region is calculated before going into it. */
        private void prepare(Region region, Node... roots) {
            for(Node node : outside(region, roots)) ready(node);
        }

        private Set<Node> outside(Region region, Node... roots) {
            Set<Node> out = new ObjectLinkedOpenHashSet<>(), seen = new ObjectOpenHashSet<>();
            Deque<Node> stack = new ArrayDeque<>(Arrays.asList(roots));
            while(!stack.isEmpty()) {
                Node node = stack.pop();
                if(!seen.add(node) || node.op == Op.CONST) continue;
                // A result of a loop is where its loop is.
                if(node.op == Op.LOOP_OUT) {
                    if(regions.get(node.in[0]).inside(region)) stack.push(node.in[0]);
                    else out.add(node);
                } else if(node.op == Op.VAR || node.op == Op.ARG || !regions.get(node).inside(region)) out.add(node);
                else for(Node need : needs(node)) stack.push(need);
            }
            return out;
        }

        /** From what is kept for the column, or calculated and kept. */
        private void kept(Node node) {
            int index = columns.get(node);
            prepare(own.get(node), needs(node));
            Label missing = new Label(), end = new Label();
            mv.visitVarInsn(ALOAD, column);
            mv.visitFieldInsn(GETFIELD, COLUMN, "mask", "J");
            mv.visitLdcInsn(1L << index);
            mv.visitInsn(LAND);
            mv.visitInsn(LCONST_0);
            mv.visitInsn(LCMP);
            mv.visitJumpInsn(IFEQ, missing);
            mv.visitVarInsn(ALOAD, column);
            mv.visitFieldInsn(GETFIELD, COLUMN, "values", "[D");
            push(mv, index);
            mv.visitInsn(DALOAD);
            mv.visitJumpInsn(GOTO, end);
            mv.visitLabel(missing);
            raw(node);
            mv.visitVarInsn(ALOAD, column);
            push(mv, index);
            mv.visitMethodInsn(INVOKESTATIC, COLUMN, "put", "(DL" + COLUMN + ";I)D", false);
            mv.visitLabel(end);
        }

        /** In a method of its own, with what it needs from here as arguments. */
        private void part(Node node) {
            Region region = own.get(node);
            List<Node> given = new ObjectArrayList<>();
            // The variables of a loop that is not running yet are of a loop inside of the part.
            for(Node need : outside(region, needs(node))) {
                if(need.op != Op.VAR || slots.containsKey(need) || loops.containsKey((Loop) need.data)) given.add(need);
            }
            // 255 is the most a method takes, and a number counts as two.
            if(given.size() * 2 + HEAD_SLOTS > 250) {
                if(columns.containsKey(node)) kept(node);
                else {
                    prepare(region, needs(node));
                    raw(node);
                }
                return;
            }
            for(Node need : given) ready(need);
            mv.visitVarInsn(ALOAD, context);
            mv.visitVarInsn(LLOAD, seed);
            mv.visitVarInsn(ALOAD, column);
            for(Node need : given) gen(need);
            String method = labels.method(node, methods++), descriptor = "(" + HEAD + "D".repeat(given.size()) + ")D";
            mv.visitMethodInsn(INVOKESTATIC, name, method, descriptor, false);
            waiting.add(() -> {
                Sized to = new Sized(writer.visitMethod(ACC_PRIVATE | ACC_STATIC, method, descriptor, null, null));
                to.visitCode();
                Body body = new Body(to, 0, 1, 3, HEAD_SLOTS);
                for(Node need : given) body.slots.put(need, body.reserve(2));
                if(columns.containsKey(node)) body.kept(node);
                else body.raw(node);
                to.visitInsn(DRETURN);
                to.visitMaxs(0, 0);
                to.visitEnd();
                largest = Math.max(largest, to.bytes);
            });
        }

        private int line = -1;

        /** From here on the code is of the line of this node. In an include it is of none: a class has only one file. */
        private void line(Node node) {
            if(node.place == null) return;
            int now = node.place.file() == null && node.place.line() < 1 << 16 ? node.place.line() : 0;
            if(now == line) return;
            line = now;
            Label here = new Label();
            mv.visitLabel(here);
            mv.visitLineNumber(now, here);
        }

        private void raw(Node node) {
            line(node);
            switch(node.op) {
                case ADD, SUB, MUL, DIV, REM -> {
                    gen(node.in[0]);
                    gen(node.in[1]);
                    mv.visitInsn(switch(node.op) {
                        case ADD -> DADD;
                        case SUB -> DSUB;
                        case MUL -> DMUL;
                        case DIV -> DDIV;
                        default -> DREM;
                    });
                }
                case NEG -> {
                    gen(node.in[0]);
                    mv.visitInsn(DNEG);
                }
                case LT, LE, EQ, NE, GE, GT -> {
                    Label no = new Label(), end = new Label();
                    compare(node, no);
                    mv.visitInsn(DCONST_1);
                    mv.visitJumpInsn(GOTO, end);
                    mv.visitLabel(no);
                    mv.visitInsn(DCONST_0);
                    mv.visitLabel(end);
                }
                case SELECT -> {
                    Region[] two = arms.get(node);
                    prepare(two[0], node.in[1]);
                    prepare(two[1], node.in[2]);
                    Label no = new Label(), end = new Label();
                    jump(node.in[0], no);
                    gen(node.in[1]);
                    mv.visitJumpInsn(GOTO, end);
                    mv.visitLabel(no);
                    gen(node.in[2]);
                    mv.visitLabel(end);
                }
                case CALL -> {
                    Native target = (Native) node.data;
                    Class<?>[] types = target.method().getParameterTypes();
                    int shift = target.seeded() ? 1 : 0;
                    if(target.seeded()) mv.visitVarInsn(LLOAD, seed);
                    for(int i = 0; i < node.in.length; i++) {
                        gen(node.in[i]);
                        Class<?> type = types[i + shift];
                        if(type == long.class) mv.visitInsn(D2L);
                        else if(type == float.class) mv.visitInsn(D2F);
                        else if(type != double.class) mv.visitInsn(D2I);
                    }
                    Class<?> owner = target.method().getDeclaringClass(), result = target.method().getReturnType();
                    mv.visitMethodInsn(INVOKESTATIC, Type.getInternalName(owner), target.method().getName(), Type.getMethodDescriptor(target.method()), owner.isInterface());
                    if(result == long.class) mv.visitInsn(L2D);
                    else if(result == float.class) mv.visitInsn(F2D);
                    else if(result != double.class) mv.visitInsn(I2D);
                }
                case DYNAMIC -> {
                    object(mv, node.data, DYNAMIC);
                    mv.visitVarInsn(ALOAD, context);
                    int n = node.in.length;
                    if(n >= 1 && n <= 4) for(Node in : node.in) gen(in);
                    else {
                        push(mv, n);
                        mv.visitIntInsn(NEWARRAY, T_DOUBLE);
                        for(int i = 0; i < n; i++) {
                            mv.visitInsn(DUP);
                            push(mv, i);
                            gen(node.in[i]);
                            mv.visitInsn(DASTORE);
                        }
                    }
                    mv.visitMethodInsn(INVOKEINTERFACE, DYNAMIC, "eval", "(L" + CONTEXT + ";" + (n >= 1 && n <= 4 ? "D".repeat(n) : "[D") + ")D", true);
                }
                case TABLE -> {
                    push(mv, node.index);
                    object(mv, node.data, "[D");
                    gen(node.in[0]);
                    mv.visitMethodInsn(INVOKESTATIC, LIB, "table", "(I[DD)D", false);
                }
                case PATH -> {
                    push(mv, node.index);
                    object(mv, node.data, "[D");
                    for(Node in : node.in) gen(in);
                    mv.visitMethodInsn(INVOKESTATIC, HERE + "Route", "at", "(I[DDD)D", false);
                }
                case PARAM -> {
                    object(mv, node.data, HERE + "Params$Param");
                    mv.visitFieldInsn(GETFIELD, HERE + "Params$Param", "value", "D");
                }
                case LOWRES -> {
                    object(mv, node.data, LOWRES);
                    mv.visitVarInsn(ALOAD, context);
                    for(Node in : node.in) gen(in);
                    mv.visitMethodInsn(INVOKEVIRTUAL, LOWRES, "sample", "(L" + CONTEXT + ";DDD)D", false);
                }
                default -> throw new IllegalStateException(node.op.toString());
            }
        }

        /** Jumps to no when the comparison does not hold. */
        private void compare(Node node, Label no) {
            gen(node.in[0]);
            gen(node.in[1]);
            mv.visitInsn(DCMPG);
            mv.visitJumpInsn(switch(node.op) {
                case LT -> IFGE;
                case LE -> IFGT;
                case EQ -> IFNE;
                case NE -> IFEQ;
                case GE -> IFLT;
                default -> IFLE;
            }, no);
        }

        /** Jumps to no when the condition is 0. */
        private void jump(Node node, Label no) {
            boolean here = uses.get(node) == 1 && !slots.containsKey(node) && !own.containsKey(node);
            if(here) {
                switch(node.op) {
                    case LT, LE, EQ, NE, GE, GT -> {
                        compare(node, no);
                        return;
                    }
                    case SELECT -> {
                        Region[] two = arms.get(node);
                        if(node.in[2].is(0)) { // a && b
                            prepare(two[0], node.in[1]);
                            jump(node.in[0], no);
                            jump(node.in[1], no);
                            return;
                        }
                        if(node.in[1].isConst() && node.in[1].value != 0) { // a || b
                            prepare(two[1], node.in[2]);
                            Label right = new Label(), yes = new Label();
                            jump(node.in[0], right);
                            mv.visitJumpInsn(GOTO, yes);
                            mv.visitLabel(right);
                            jump(node.in[2], no);
                            mv.visitLabel(yes);
                            return;
                        }
                    }
                    default -> {
                    }
                }
            }
            gen(node);
            mv.visitInsn(DCONST_0);
            mv.visitInsn(DCMPG);
            mv.visitJumpInsn(IFEQ, no);
        }

        private void loop(Node node) {
            Loop loop = (Loop) node.data;
            Region body = arms.get(node)[0];
            for(Node first : node.in) gen(first);
            int base = reserve(node.in.length * 2), count = reserve(1);
            for(int i = node.in.length - 1; i >= 0; i--) mv.visitVarInsn(DSTORE, base + i * 2);
            // What does not change in it. The variables of the loop itself are not ready before it, they are it.
            List<Node> roots = new ObjectArrayList<>(Arrays.asList(loop.next));
            roots.add(loop.condition);
            for(Node need : outside(body, roots.toArray(Node[]::new))) if(need.op != Op.VAR) ready(need);
            loops.put(loop, base);
            mv.visitInsn(ICONST_0);
            mv.visitVarInsn(ISTORE, count);
            Label again = new Label(), end = new Label();
            mv.visitLabel(again);
            mv.visitVarInsn(ILOAD, count);
            push(mv, loop.most);
            mv.visitJumpInsn(IF_ICMPGE, end);
            jump(loop.condition, end);
            for(Node next : loop.next) gen(next);
            for(int i = loop.next.length - 1; i >= 0; i--) mv.visitVarInsn(DSTORE, base + i * 2);
            mv.visitIincInsn(count, 1);
            mv.visitJumpInsn(GOTO, again);
            mv.visitLabel(end);
        }
    }
}
