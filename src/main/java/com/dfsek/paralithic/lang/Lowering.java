package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.tokenizer.ParseError;
import com.dfsek.paralithic.eval.tokenizer.Position;
import com.dfsek.paralithic.functions.Function;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;
import com.dfsek.paralithic.functions.dynamic.ImplicitFunction;
import com.dfsek.paralithic.functions.natives.NativeFunction;
import com.dfsek.paralithic.lang.Graph.Loop;
import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;

import java.lang.reflect.Method;
import java.util.*;


/** Turns an {@link Ast} into a {@link Graph}: vectors become numbers, functions are written into their calls, short loops unrolled. */
final class Lowering {
    private static final int UNROLL = 64, DEPTH = 200;

    /** A value while the expression is read. Only numbers are left when it runs. */
    private sealed interface Val {
    }


    private record Num(Node node) implements Val {
    }


    private record Vec(Node[] parts) implements Val {
    }


    private record Items(List<Node> keys, List<Val> values) implements Val {
    }


    private record Fun(Ast.Fn fn, Env closure) implements Val {
    }


    /** A function that is not of the language, given to one that is: with the functions of where it was named. */
    private record Named(String name, Map<String, Function> functions) implements Val {
    }


    /** Something with a name, as a biome: its number for each kind of thing it can still be. */
    private record Thing(String name, Map<String, Node> kinds) implements Val {
    }


    /** A grid of a region. */
    private record Grid(int index) implements Val {
    }


    /** What is shared by the parts of a file and can't be calculated in this one. */
    private record Broken(Fail fail) implements Val {
    }


    /** A thing to place where the condition holds. */
    record Order(Node condition, int thing) {
    }


    private static final class Cell {
        private Val value;
        private final boolean mutable;

        private Cell(Val value, boolean mutable) {
            this.value = value;
            this.mutable = mutable;
        }
    }


    private static final class Env {
        private final Env parent;
        /** The body of a function: what is around it can be read and not changed. */
        private final boolean function;
        private final Map<String, Cell> names = new LinkedHashMap<>();

        private Env(Env parent, boolean function) {
            this.parent = parent;
            this.function = function;
        }

        private Cell find(String name) {
            for(Env env = this; env != null; env = env.parent) {
                Cell cell = env.names.get(name);
                if(cell != null) return cell;
            }
            return null;
        }
    }


    /** Already reported, or reported by who catches it. */
    private static final class Fail extends RuntimeException {
        private final Position pos;

        private Fail(Position pos, String message) {
            super(message, null, false, false);
            this.pos = pos;
        }
    }

    final Graph graph = new Graph();
    /** What the lets, vars and outs of the outermost block are worth at the end. */
    final Map<String, Node> names = new LinkedHashMap<>();
    final Map<String, Node> outputs = new LinkedHashMap<>();

    private final Source source;
    private final List<ParseError> errors, warnings;
    /** Names of the arguments, by index. */
    private final List<String> arguments;
    private final Map<String, Double> constants;
    private Map<String, Function> functions;
    private final Words words;
    private final Set<String> warned = new HashSet<>();
    /** The orders found so far, the condition to reach the place being read, and what kind of thing an order is. */
    private List<Order> orders = null;
    private Node path;
    private String placed;
    /** In a region: what the expression being read takes from grids, as arguments after the usual ones. */
    private List<RegionProgram.Read> reads = null;
    private List<RegionProgram.Pass> passes = null;
    private int gridCount = 0;
    private int depth = 0, steps = 0, looping = 0;
    private static final int STEPS = 3_000_000;
    private boolean arguable = true;
    private final Set<String> including = new LinkedHashSet<>();
    private final Map<Method, Native> methods = new HashMap<>();
    private final Map<List<Object>, LowRes> grids = new HashMap<>();

    Lowering(Source source, List<String> arguments, Map<String, Double> constants, Map<String, Function> functions, Words words,
             List<ParseError> errors, List<ParseError> warnings) {
        this.source = source;
        this.arguments = arguments;
        this.constants = constants;
        this.functions = functions;
        this.words = words;
        this.errors = errors;
        this.warnings = warnings;
    }

    /** The result, or null after an error. */
    Node run(Ast.Block program) {
        return attempt(program.pos(), () -> {
            Env env = new Env(Library.ENV, false);
            for(Ast.Statement statement : program.statements()) statement(statement, env);
            Node result = number(value(program.result(), env), program.result().pos(), "The result");
            name(env);
            return result;
        });
    }

    private void name(Env env) {
        env.names.forEach((name, cell) -> {
            if(cell.value instanceof Num num) names.put(name, num.node);
            else if(cell.value instanceof Vec vec) for(int i = 0; i < vec.parts.length; i++) names.put(name + "." + "xyz".charAt(i), vec.parts[i]);
        });
    }

    /** A part of a file. @param kind what its value has to be, or null for a number */
    Node run(WorldFile.Raw part, String kind) {
        return attempt(part.pos(), () -> {
            Env env = shared(part);
            for(Ast.Statement statement : part.body().statements()) statement(statement, env);
            Ast last = part.body().result();
            Val result = value(last, env);
            name(env);
            return kind == null ? number(result, last.pos(), "Its value") : thing(result, kind, last.pos());
        });
    }

    /** Every order of a section, or null after an error. */
    List<Order> places(WorldFile.Raw part, String kind) {
        return attempt(part.pos(), () -> {
            Env env = shared(part);
            orders = new ArrayList<>();
            path = graph.constant(1);
            placed = kind;
            for(Ast.Statement statement : part.body().statements()) statement(statement, env);
            return orders;
        });
    }

    /** The steps of a region, or null after an error. */
    RegionProgram region(WorldFile.Region region) {
        return attempt(region.raw().pos(), () -> {
            Env env = shared(region.raw());
            passes = new ArrayList<>();
            for(Ast.Statement step : region.raw().body().statements()) step(step, env);
            Ast value = region.raw().body().result();
            pass(gridCount++, value, env);
            return new RegionProgram(region.size(), region.step(), gridCount, List.copyOf(passes), warnings.stream().map(w -> w.getMessage().trim()).toList());
        });
    }

    private void step(Ast.Statement statement, Env env) {
        switch(statement) {
            case Ast.Grid grid -> {
                if(env.names.get(grid.name()) instanceof Cell cell && cell.value instanceof Grid) throw new Fail(grid.pos(), "The region already has a grid '" + grid.name() + "': change it with " + grid.name() + " = ...");
                int index = gridCount++;
                pass(index, grid.value(), env);
                env.names.put(grid.name(), new Cell(new Grid(index), false));
            }
            case Ast.Assign assign -> {
                if(!(env.find(assign.name()) instanceof Cell cell && cell.value instanceof Grid grid)) {
                    throw new Fail(assign.pos(), "There is no grid '" + assign.name() + "' to change. To make it: grid " + assign.name() + " = ...");
                }
                pass(grid.index(), assign.value(), env);
            }
            case Ast.Repeat repeat -> {
                Node times = number(value(repeat.times(), env), repeat.times().pos(), "How many times to repeat");
                if(!times.isConst() || times.value != Math.rint(times.value) || times.value < 0 || times.value > 1000) {
                    throw new Fail(repeat.times().pos(), "How many times to repeat is a whole number up to 1000 that is known beforehand");
                }
                for(Ast.Statement inner : repeat.body()) if(inner instanceof Ast.Grid grid) throw new Fail(grid.pos(), "A grid is made outside of the repeat, and changed inside");
                for(int i = 0; i < times.value; i++) for(Ast.Statement inner : repeat.body()) step(inner, env);
                if(passes.size() > 4000) throw new Fail(repeat.pos(), "The region has too many steps: " + passes.size());
            }
            default -> throw new IllegalStateException(statement.toString());
        }
    }

    private void pass(int target, Ast value, Env env) {
        reads = new ArrayList<>();
        Node node = number(value(value, env), value.pos(), "The value of a grid");
        passes.add(new RegionProgram.Pass(target, compiled(node), reads, 0, 0, 0));
        reads = null;
    }

    private CompiledExpression compiled(Node node) {
        return Language.made(node, this, arguments.size() + reads.size(), -1, List.of());
    }

    private Node read(int grid, int dx, int dz) {
        RegionProgram.Read read = new RegionProgram.Read(grid, dx, dz);
        int at = reads.indexOf(read);
        if(at < 0) {
            at = reads.size();
            reads.add(read);
        }
        return graph.arg(arguments.size() + at);
    }

    private int distance(Ast ast, Env env) {
        Node node = number(value(ast, env), ast.pos(), "A distance in a grid");
        if(!node.isConst()) throw new Fail(ast.pos(), "The distances of a grid are known beforehand: h[1, 0], and not something of the place");
        if(node.value != Math.rint(node.value) || Math.abs(node.value) > 512) throw new Fail(ast.pos(), "The distances of a grid are whole numbers of cells up to 512");
        return (int) node.value;
    }

    private Val nearest(Ast.Call call, Env env) {
        need(call, 2, "nearest(condition, blocks)");
        Node most = number(value(call.args().get(1), env), call.args().get(1).pos(), "How far to look");
        if(!most.isConst() || !(most.value > 0) || most.value > 2048) throw new Fail(call.args().get(1).pos(), "How far to look is a number of blocks up to 2048 that is known beforehand");
        // The condition is a grid of its own, made before the one being read.
        List<RegionProgram.Read> outer = reads;
        // It starts with what was read outside, so a value from there is still the same argument here.
        reads = new ArrayList<>(outer);
        Node condition = number(value(call.args().get(0), env), call.args().get(0).pos(), "The condition");
        if(!condition.loops.isEmpty()) throw new Fail(call.pos(), "nearest can't use the variables of a loop around it");
        int target = gridCount++;
        passes.add(new RegionProgram.Pass(target, compiled(graph.truth(condition)), reads, most.value, 0, 0));
        reads = outer;
        return new Num(read(target, 0, 0));
    }

    /** {@code erode(h, 40)} and {@code erode(h, 40, 1.5)}: what is left of a height after water ran over it that many times. */
    private Val erode(Ast.Call call, Env env) {
        if(call.args().size() != 3) need(call, 2, "erode(height, times)");
        Node times = number(value(call.args().get(1), env), call.args().get(1).pos(), "How many times");
        if(!times.isConst() || times.value != Math.rint(times.value) || times.value < 1 || times.value > 200) {
            throw new Fail(call.args().get(1).pos(), "How many times the water runs is a whole number from 1 to 200 that is known beforehand");
        }
        double strength = 1;
        if(call.args().size() == 3) {
            Node given = number(value(call.args().get(2), env), call.args().get(2).pos(), "The strength");
            if(!given.isConst() || !(given.value > 0) || given.value > 10) throw new Fail(call.args().get(2).pos(), "The strength is a number above 0 and up to 10 that is known beforehand");
            strength = given.value;
        }
        List<RegionProgram.Read> outer = reads;
        reads = new ArrayList<>(outer);
        Node height = number(value(call.args().get(0), env), call.args().get(0).pos(), "The height");
        if(!height.loops.isEmpty()) throw new Fail(call.pos(), "erode can't use the variables of a loop around it");
        int target = gridCount++;
        passes.add(new RegionProgram.Pass(target, compiled(height), reads, 0, (int) times.value, strength));
        reads = outer;
        return new Num(read(target, 0, 0));
    }

    /** What is around the parts of a file. */
    private Env shared(WorldFile.Raw part) {
        Env env = new Env(Library.ENV, false);
        for(WorldFile.Shared one : part.shared()) {
            try {
                statement(one.statement, env);
                one.worked = true;
            } catch(Fail fail) {
                // It can be for another part. Where it is used, it is an error.
                one.failure = ParseError.error(fail.pos, fail.getMessage());
                if(!(one.statement instanceof Ast.Let let)) throw fail;
                env.names.put(let.name(), new Cell(new Broken(fail), false));
            }
        }
        return env;
    }

    private <T> T attempt(Position start, java.util.function.Supplier<T> run) {
        try {
            return run.get();
        } catch(Fail fail) {
            errors.add(ParseError.error(fail.pos, fail.getMessage()));
        } catch(Graph.TooBig big) {
            errors.add(ParseError.error(start, "This expression gets too big (over " + Graph.LIMIT + " operations). A function that calls " +
                                                       "itself needs an if that ends it with a condition known without x, y and z, and loops inside " +
                                                       "loops multiply"));
        } catch(StackOverflowError deep) {
            errors.add(ParseError.error(start, "This expression is too deep"));
        }
        return null;
    }

    // ------------------------------------------------------------------ statements

    private void statement(Ast.Statement statement, Env env) {
        switch(statement) {
            case Ast.Let let -> declare(env, let.name(), new Cell(value(let.value(), env), let.mutable()), let.pos());
            case Ast.Assign assign -> {
                Cell cell = changeable(assign.name(), env, assign.pos());
                Val value = value(assign.value(), env);
                if(size(value) != size(cell.value)) {
                    throw new Fail(assign.pos(), "'" + assign.name() + "' is " + kind(cell.value) + " and can't become " + kind(value));
                }
                cell.value = value;
            }
            case Ast.Out out -> {
                Node node = number(value(out.value(), env), out.pos(), "The output " + out.name());
                outputs.put(out.name(), node);
                if(env.names.get(out.name()) == null) env.names.put(out.name(), new Cell(new Num(node), false));
            }
            case Ast.Fn fn -> declare(env, fn.name(), new Cell(new Fun(fn, env), false), fn.pos());
            case Ast.For loop -> loop(loop, env);
            case Ast.While loop -> loop(loop.pos(), null, null, null, null, loop.condition(), loop.body(), env);
            case Ast.IfStatement branch -> branch(branch, env);
            case Ast.Include include -> include(include, env);
            case Ast.Place place -> {
                if(looping > 0) throw new Fail(place.pos(), "An order can't be inside of a loop of more than " + UNROLL + " rounds, or of a while");
                order(thing(value(place.value(), env), placed, place.pos()), path, place.pos());
            }
            case Ast.Grid grid -> throw new Fail(grid.pos(), "Only a region has grids");
            case Ast.Repeat repeat -> throw new Fail(repeat.pos(), "repeat is for the grids of a region. Here it is for i in 0..6 { ... }");
        }
    }

    /** The thing can depend on conditions: then each possible one is an order with its own. */
    private void order(Node thing, Node condition, Position pos) {
        if(condition.is(0)) return;
        if(thing.isConst()) orders.add(new Order(condition, (int) thing.value));
        else if(thing.op == Op.SELECT) {
            order(thing.in[1], graph.and(condition, thing.in[0]), pos);
            order(thing.in[2], graph.and(condition, graph.not(thing.in[0])), pos);
        } else throw new Fail(pos, "What to place has to be written here by its name");
    }

    private void declare(Env env, String name, Cell cell, Position pos) {
        // Another let with the same name hides the first, as in most languages with let: it is how steps are written.
        env.names.put(name, cell);
    }

    private Cell changeable(String name, Env env, Position pos) {
        boolean outside = false;
        for(Env at = env; at != null; at = at.parent) {
            Cell cell = at.names.get(name);
            if(cell != null) {
                if(!cell.mutable) throw new Fail(pos, "'" + name + "' can't change: declare it with var instead of let");
                if(outside) throw new Fail(pos, "A function can't change '" + name + "', which is outside of it: return the new value");
                return cell;
            }
            outside |= at.function;
        }
        throw new Fail(pos, unknown("variable", name, visible(env)) + ". To make it: var " + name + " = ...;");
    }

    /** Runs both sides on the same variables and keeps, for each one that changed, the value of the side that is taken. */
    private void branch(Ast.IfStatement branch, Env env) {
        Node condition = number(value(branch.condition(), env), branch.condition().pos(), "The condition");
        if(condition.isConst()) {
            Ast.Block taken = condition.value != 0 ? branch.then() : branch.otherwise();
            if(taken != null) block(taken, env);
            return;
        }
        Map<Cell, Val> before = mutable(env), then, otherwise;
        Node outer = path;
        if(orders != null) path = graph.and(outer, condition);
        block(branch.then(), env);
        then = mutable(env);
        before.forEach((cell, value) -> cell.value = value);
        if(orders != null) path = graph.and(outer, graph.not(condition));
        if(branch.otherwise() != null) block(branch.otherwise(), env);
        path = outer;
        otherwise = mutable(env);
        for(Cell cell : before.keySet()) cell.value = select(condition, then.get(cell), otherwise.get(cell), branch.pos());
    }

    private static Map<Cell, Val> mutable(Env env) {
        Map<Cell, Val> out = new IdentityHashMap<>();
        for(Env at = env; at != null; at = at.function ? null : at.parent) {
            for(Cell cell : at.names.values()) if(cell.mutable) out.put(cell, cell.value);
        }
        return out;
    }

    /** The statements of a block with names of its own; its value, when it has one. */
    private Val block(Ast.Block block, Env env) {
        Env inner = new Env(env, false);
        for(Ast.Statement statement : block.statements()) statement(statement, inner);
        return block.result() == null ? null : value(block.result(), inner);
    }

    private void loop(Ast.For loop, Env env) {
        Node from = number(value(loop.from(), env), loop.from().pos(), "The start of the for");
        Node to = number(value(loop.to(), env), loop.to().pos(), "The end of the for");
        Node step = loop.step() == null ? graph.constant(1) : number(value(loop.step(), env), loop.step().pos(), "The step of the for");
        if(!step.isConst() || !(step.value > 0)) throw new Fail(loop.pos(), "The step of a for is a number above 0 that is known beforehand");
        if(from.isConst() && to.isConst()) {
            double times = Math.ceil((to.value - from.value) / step.value);
            int most = Loop.most(looping);
            if(times > most) throw new Fail(loop.pos(), "This for runs " + (long) times + " times. The most is " + most + (looping > 0 ? " inside of another loop" : ""));
            if(times <= UNROLL) {
                for(int i = 0; i < times; i++) {
                    Env inner = new Env(env, false);
                    inner.names.put(loop.name(), new Cell(new Num(graph.constant(from.value + i * step.value)), false));
                    block(loop.body(), inner);
                }
                return;
            }
        }
        loop(loop.pos(), loop.name(), from, to, step, null, loop.body(), env);
    }

    /** A loop that stays a loop. Its variables are the counter and everything of outside that its body changes. */
    private void loop(Position pos, String counter, Node from, Node to, Node step, Ast condition, Ast.Block body, Env env) {
        Set<String> changed = new LinkedHashSet<>();
        assigned(body, new HashSet<>(), changed);
        Loop loop = new Loop(Loop.most(looping));
        List<Node> first = new ArrayList<>();
        if(counter != null) first.add(from);
        Map<Cell, Integer> places = new LinkedHashMap<>();
        for(String name : changed) {
            Cell cell = env.find(name);
            if(cell == null || !cell.mutable) continue; // reported when its assignment is read
            places.put(cell, first.size());
            first.addAll(Arrays.asList(parts(cell.value, pos)));
        }
        loop.vars = new Node[first.size()];
        for(int i = 0; i < loop.vars.length; i++) loop.vars[i] = graph.var(loop, i);
        places.forEach((cell, at) -> cell.value = like(cell.value, loop.vars, at));
        Env inner = new Env(env, false);
        if(counter != null) {
            inner.names.put(counter, new Cell(new Num(loop.vars[0]), false));
            loop.condition = graph.compare(Op.LT, loop.vars[0], to);
        } else loop.condition = number(value(condition, inner), condition.pos(), "The condition");
        looping++;
        try {
            block(body, inner);
        } finally {
            looping--;
        }
        loop.next = new Node[loop.vars.length];
        if(counter != null) loop.next[0] = graph.add(loop.vars[0], step);
        places.forEach((cell, at) -> {
            Node[] parts = parts(cell.value, pos);
            System.arraycopy(parts, 0, loop.next, at, parts.length);
        });
        Node[] results = graph.loop(loop, first.toArray(Node[]::new));
        places.forEach((cell, at) -> cell.value = like(cell.value, results, at));
    }

    /** The names a block changes that are not its own. */
    private static void assigned(Ast.Block block, Set<String> own, Set<String> out) {
        own = new HashSet<>(own);
        for(Ast.Statement statement : block.statements()) {
            switch(statement) {
                case Ast.Let let -> own.add(let.name());
                case Ast.Assign assign -> {
                    if(!own.contains(assign.name())) out.add(assign.name());
                }
                case Ast.For loop -> assigned(loop.body(), own, out);
                case Ast.While loop -> assigned(loop.body(), own, out);
                case Ast.IfStatement branch -> {
                    assigned(branch.then(), own, out);
                    if(branch.otherwise() != null) assigned(branch.otherwise(), own, out);
                }
                default -> {
                }
            }
        }
    }

    private void include(Ast.Include include, Env env) {
        if(!including.add(include.path())) return; // the second time everything is already there
        if(include.path().equals("recipes")) {
            env.names.putAll(Library.RECIPES.names);
            return;
        }
        String text;
        try {
            text = source.include(include.path());
        } catch(Exception e) {
            throw new Fail(include.pos(), "Could not include \"" + include.path() + "\": " + e.getMessage());
        }
        List<ParseError> found = new ArrayList<>();
        Ast.Block file = SyntaxParser.read(text, true, found, warnings);
        if(!found.isEmpty()) throw new Fail(include.pos(), "In \"" + include.path() + "\": " + found.get(0).getMessage().trim());
        try {
            for(Ast.Statement statement : file.statements()) statement(statement, env);
        } catch(Fail fail) {
            throw new Fail(include.pos(), "In \"" + include.path() + "\", line " + fail.pos.getLine() + ": " + fail.getMessage());
        }
    }

    // ------------------------------------------------------------------ values

    private static int size(Val value) {
        return value instanceof Num ? 1 : value instanceof Vec vec ? vec.parts.length : -1;
    }

    private static String kind(Val value) {
        return switch(value) {
            case Num ignored -> "a number";
            case Vec vec -> "a vec" + vec.parts.length;
            case Items ignored -> "a list";
            case Fun ignored -> "a function";
            case Named ignored -> "a function";
            case Thing thing -> "a " + String.join(" or a ", thing.kinds.keySet());
            case Grid ignored -> "a grid";
            case Broken ignored -> "something of another part";
        };
    }

    private static Node number(Val value, Position pos, String what) {
        if(value instanceof Num num) return num.node;
        throw new Fail(pos, what + " has to be a number, and it is " + kind(value) + (value instanceof Vec ? ": take one part of it with .x, or its length()" : ""));
    }

    /** Its number as a thing of this kind. */
    private static Node thing(Val value, String kind, Position pos) {
        Node node = value instanceof Thing thing ? thing.kinds.get(kind) : null;
        if(node == null) throw new Fail(pos, (value instanceof Thing thing && thing.name != null ? "'" + thing.name + "'" : "This") + " has to be a " + kind + ", and it is " + kind(value));
        return node;
    }

    private static Node[] parts(Val value, Position pos) {
        if(value instanceof Num num) return new Node[]{ num.node };
        if(value instanceof Vec vec) return vec.parts;
        throw new Fail(pos, "Expected a number or a vector, found " + kind(value));
    }

    private static Val like(Val value, Node[] from, int at) {
        return value instanceof Vec vec ? new Vec(Arrays.copyOfRange(from, at, at + vec.parts.length)) : new Num(from[at]);
    }

    private static Val of(Node... parts) {
        return parts.length == 1 ? new Num(parts[0]) : new Vec(parts);
    }

    private interface Each {
        Node of(Node[] in);
    }

    /** Vectors part by part, with numbers for every part. */
    private Val each(Position pos, String what, Each each, Val... values) {
        int size = 1;
        for(Val value : values) {
            int own = parts(value, pos).length;
            if(own == 1) continue;
            if(size != 1 && size != own) throw new Fail(pos, "A vec" + size + " and a vec" + own + " don't go together in " + what);
            size = own;
        }
        Node[] out = new Node[size];
        for(int i = 0; i < size; i++) {
            Node[] in = new Node[values.length];
            for(int k = 0; k < in.length; k++) {
                Node[] own = parts(values[k], pos);
                in[k] = own.length == 1 ? own[0] : own[i];
            }
            out[i] = each.of(in);
        }
        return of(out);
    }

    private Val select(Node condition, Val then, Val otherwise, Position pos) {
        if(then == otherwise) return then;
        if(then instanceof Thing a && otherwise instanceof Thing b) {
            Map<String, Node> kinds = new LinkedHashMap<>();
            a.kinds.forEach((kind, node) -> {
                if(b.kinds.containsKey(kind)) kinds.put(kind, graph.select(condition, node, b.kinds.get(kind)));
            });
            if(kinds.isEmpty()) throw new Fail(pos, "The two sides of the if are " + kind(then) + " and " + kind(otherwise) + ": they have to be the same");
            return new Thing(null, kinds);
        }
        if(size(then) < 0 || size(then) != size(otherwise)) {
            throw new Fail(pos, "The two sides of the if are " + kind(then) + " and " + kind(otherwise) + ": they have to be the same");
        }
        return each(pos, "if", in -> graph.select(condition, in[0], in[1]), then, otherwise);
    }

    private Val value(Ast ast, Env env) {
        // What repeats adds nothing to the graph, so its size alone does not stop a function that calls itself twice.
        if(++steps > STEPS) throw new Graph.TooBig();
        return switch(ast) {
            case Ast.Num num -> new Num(graph.constant(num.value()));
            case Ast.Name name -> name(name, env);
            case Ast.Unary unary -> {
                Val value = value(unary.value(), env);
                yield each(unary.pos(), "this", in -> switch(unary.op()) {
                    case "-" -> graph.neg(in[0]);
                    case "!" -> graph.not(in[0]);
                    default -> graph.call(Functions.ALL.get("abs").get(0), in[0]);
                }, value);
            }
            case Ast.Binary binary -> {
                Val left = value(binary.left(), env), right = value(binary.right(), env);
                if(left instanceof Thing || right instanceof Thing) yield same(binary, left, right);
                yield each(binary.pos(), "'" + binary.op() + "'", in -> binary(binary.op(), in[0], in[1]), left, right);
            }
            case Ast.If branch -> {
                Node condition = number(value(branch.condition(), env), branch.condition().pos(), "The condition");
                // A side that is never taken is not read: it is how a function that calls itself ends.
                if(condition.isConst()) yield value(condition.value != 0 ? branch.then() : branch.otherwise(), env);
                yield select(condition, value(branch.then(), env), value(branch.otherwise(), env), branch.pos());
            }
            case Ast.Block block -> block(block, env);
            case Ast.Items items -> {
                List<Node> keys = items.keys() == null ? null : new ArrayList<>();
                if(keys != null) for(Ast key : items.keys()) keys.add(number(value(key, env), key.pos(), "A key"));
                List<Val> values = new ArrayList<>();
                for(Ast value : items.values()) values.add(value(value, env));
                yield new Items(keys, values);
            }
            case Ast.Field field -> field(field, env);
            case Ast.Index index -> index(index, value(index.list(), env), number(value(index.index(), env), index.index().pos(), "The index"));
            case Ast.Call call -> call(call, env);
            case Ast.Text text -> {
                Thing thing = thing(text.text());
                if(thing == null) throw new Fail(text.pos(), words == Words.NONE ? "Expected an expression, found '" + text.text() + "'" : unknown("name", text.text(), words.names()));
                yield thing;
            }
            case Ast.Offset offset -> {
                if(!(offset.grid() instanceof Ast.Name name && env.find(name.name()) instanceof Cell cell && cell.value instanceof Grid grid)) {
                    throw new Fail(offset.pos(), "[1, 0] is for the grids of a region");
                }
                yield new Num(read(grid.index(), distance(offset.dx(), env), distance(offset.dz(), env)));
            }
        };
    }

    private Val same(Ast.Binary binary, Val left, Val right) {
        if(!binary.op().equals("=") && !binary.op().equals("!=")) {
            throw new Fail(binary.pos(), "'" + binary.op() + "' is for numbers, and this is " + kind(left instanceof Thing ? left : right) + ". Names only compare with == and !=");
        }
        if(left instanceof Thing a && right instanceof Thing b) {
            for(String kind : a.kinds.keySet()) {
                if(b.kinds.containsKey(kind)) return new Num(graph.compare(binary.op().equals("=") ? Op.EQ : Op.NE, a.kinds.get(kind), b.kinds.get(kind)));
            }
        }
        throw new Fail(binary.pos(), "This compares " + kind(left) + " with " + kind(right) + ", and they are never the same");
    }

    private Thing thing(String name) {
        Map<String, Integer> found = words.things(name);
        if(found.isEmpty()) return null;
        Map<String, Node> kinds = new LinkedHashMap<>();
        found.forEach((kind, number) -> kinds.put(kind, graph.constant(number)));
        return new Thing(name, kinds);
    }

    /** A name that means two things keeps the one of the expression, and says so. */
    private void hides(String name, Position pos, boolean variable) {
        if(!warned.add(name)) return;
        String hidden = !words.things(name).isEmpty() ? "the " + String.join(" and the ", words.things(name).keySet()) + " with this name"
                                                     : variable && functions.get(name) instanceof ImplicitFunction || words.value(name) != null ? "the one of the world" : null;
        if(hidden == null) return;
        warnings.add(ParseError.warning(pos, "'" + name + "' is a variable here, and hides " + hidden));
    }

    /** The value an argument that is left out has where the function is called. */
    private Node implicit(String function, String name, Env env, Position pos) {
        Node axis = axis(name);
        if(axis != null) return axis;
        if(!arguable && env.find(name) instanceof Cell cell && cell.value instanceof Num num) return num.node;
        throw new Fail(pos, "'" + function + "' needs " + name + ", and there is none here");
    }

    private Node[] complete(String function, ImplicitFunction target, Node[] given, Env env, Position pos) {
        List<String> names = target.implicit();
        if(target.getArgNumber() - names.size() != given.length) return given;
        Node[] all = Arrays.copyOf(given, target.getArgNumber());
        for(int i = 0; i < names.size(); i++) all[given.length + i] = implicit(function, names.get(i), env, pos);
        return all;
    }

    private Val worded(Words.Value value, String name, Env env, Position pos) {
        Node node;
        if(value.function() == null) node = implicit(name, name, env, pos);
        else {
            Node[] in = value.function() instanceof ImplicitFunction implicit ? complete(name, implicit, new Node[0], env, pos) : new Node[0];
            node = graph.dynamic(value.function(), in);
        }
        return value.kind() == null ? new Num(node) : new Thing(null, Map.of(value.kind(), node));
    }

    private Node binary(String op, Node a, Node b) {
        return switch(op) {
            case "+" -> graph.add(a, b);
            case "-" -> graph.sub(a, b);
            case "*" -> graph.mul(a, b);
            case "/" -> graph.div(a, b);
            case "%" -> graph.rem(a, b);
            case "^" -> graph.pow(a, b);
            case "<" -> graph.compare(Op.LT, a, b);
            case "<=" -> graph.compare(Op.LE, a, b);
            case "=" -> graph.compare(Op.EQ, a, b);
            case "!=" -> graph.compare(Op.NE, a, b);
            case ">=" -> graph.compare(Op.GE, a, b);
            case ">" -> graph.compare(Op.GT, a, b);
            case "&&" -> graph.and(a, b);
            case "||" -> graph.or(a, b);
            default -> throw new IllegalArgumentException(op);
        };
    }

    private Node axis(String name) {
        int index = arguable ? arguments.indexOf(name) : -1;
        return index < 0 ? null : graph.arg(index);
    }

    private Val name(Ast.Name name, Env env) {
        String text = name.name();
        Cell cell = env.find(text);
        // The functions of the library come last: a pack can have variables with their names.
        boolean ofLibrary = cell != null && cell.value instanceof Fun fun && fun.closure == Library.ENV;
        if(cell != null && (!ofLibrary || !arguable)) {
            if(cell.value instanceof Broken broken) throw broken.fail;
            if(cell.value instanceof Grid grid) {
                if(reads == null) throw new Fail(name.pos(), "'" + text + "' is a grid of a region");
                return new Num(read(grid.index(), 0, 0));
            }
            if(arguable) hides(text, name.pos(), true);
            return cell.value;
        }
        Words.Value value = words.value(text);
        if(value != null && value.function() == null && arguments.contains(text)) return worded(value, text, env, name.pos());
        int index = arguable ? arguments.indexOf(text) : -1;
        if(index >= 0) return new Num(graph.arg(index));
        Double constant = constants.get(text);
        if(constant != null) {
            if(arguable) hides(text, name.pos(), true);
            return new Num(graph.constant(constant));
        }
        if(functions.get(text) instanceof ImplicitFunction implicit && implicit.implicit().size() == implicit.getArgNumber()) {
            if(arguable) hides(text, name.pos(), false);
            return new Num(graph.dynamic(implicit, complete(text, implicit, new Node[0], env, name.pos())));
        }
        if(value != null) return worded(value, text, env, name.pos());
        if(functions.containsKey(text)) return new Named(text, functions);
        Thing thing = thing(text);
        if(thing != null) return thing;
        String explained = words.explain(text);
        if(explained != null) throw new Fail(name.pos(), explained);
        if(ofLibrary) return cell.value;
        // The place as a vector.
        if(text.equals("xyz") && axis("x") != null && axis("y") != null && axis("z") != null) return of(axis("x"), axis("y"), axis("z"));
        if(text.equals("xz") && axis("x") != null && axis("z") != null) return of(axis("x"), axis("z"));
        if(Functions.ALL.containsKey(text)) return new Named(text, functions);
        Set<String> all = visible(env);
        if(arguable) all.addAll(arguments);
        all.addAll(constants.keySet());
        all.addAll(words.names());
        throw new Fail(name.pos(), unknown(words == Words.NONE ? "variable" : "name", text, all));
    }

    private static Set<String> visible(Env env) {
        Set<String> all = new TreeSet<>();
        for(Env at = env; at != null; at = at.parent) {
            at.names.forEach((name, cell) -> {
                if(!(cell.value instanceof Fun)) all.add(name);
            });
        }
        return all;
    }

    /** biome.ground is one name, unless there is a biome variable with parts. */
    private Val field(Ast.Field field, Env env) {
        if(field.value() instanceof Ast.Name name && env.find(name.name()) == null) {
            Thing thing = thing(name.name() + "." + field.name());
            if(thing != null) return thing;
            String explained = words.explain(name.name() + "." + field.name());
            if(explained != null) throw new Fail(field.pos(), explained);
        }
        return field(field, value(field.value(), env));
    }

    private static Val field(Ast.Field field, Val value) {
        if(!(value instanceof Vec vec)) throw new Fail(field.pos(), "'." + field.name() + "' is for vectors, and this is " + kind(value));
        String letters = vec.parts.length == 2 ? "xz" : "xyz";
        Node[] out = new Node[field.name().length()];
        for(int i = 0; i < out.length; i++) {
            char c = field.name().charAt(i);
            // The second part of a vec2 is z, as on the ground, and y works too.
            int at = vec.parts.length == 2 && c == 'y' ? 1 : letters.indexOf(c);
            if(at < 0 || out.length > 3) throw new Fail(field.pos(), "A vec" + vec.parts.length + " has no '." + field.name() + "'. It has " + String.join(", ", letters.split("")));
            out[i] = vec.parts[at];
        }
        return of(out);
    }

    private Val index(Ast.Index index, Val list, Node at) {
        if(!(list instanceof Items items) || items.keys != null) throw new Fail(index.pos(), "[...] is for lists as [1, 2, 3], and this is " + kind(list));
        return pick(items.values, at, index.pos());
    }

    private Val pick(List<Val> values, Node at, Position pos) {
        if(values.isEmpty()) throw new Fail(pos, "The list is empty");
        if(at.isConst()) return values.get((int) Math.max(0, Math.min(values.size() - 1, at.value)));
        double[] table = numbers(values);
        if(table != null) return new Num(graph.table(Lib.TABLE_LOOKUP, table, at));
        Val out = values.get(values.size() - 1);
        for(int i = values.size() - 2; i >= 0; i--) out = select(graph.compare(Op.LT, at, graph.constant(i + 1)), values.get(i), out, pos);
        return out;
    }

    private static double[] numbers(List<Val> values) {
        double[] out = new double[values.size()];
        for(int i = 0; i < out.length; i++) {
            if(!(values.get(i) instanceof Num num) || !num.node.isConst()) return null;
            out[i] = num.node.value;
        }
        return out;
    }

    // ------------------------------------------------------------------ calls

    private Val call(Ast.Call call, Env env) {
        String name = call.name();
        Cell found = env.find(name);
        if(found == null || !(found.value instanceof Fun)) {
            if(name.equals("nearest") && reads != null) return nearest(call, env);
            if(name.equals("erode") && reads != null) return erode(call, env);
            Words.Naming naming = functions.containsKey(name) ? null : words.naming(name);
            if(naming != null) return naming(call, naming, env);
        }
        // A number and a function can have the same name, as they always could.
        Cell cell = found != null && !(found.value instanceof Fun || found.value instanceof Named) &&
                    (functions.containsKey(name) || SPECIAL.contains(name) || Functions.ALL.containsKey(name) || Library.ENV.names.containsKey(name))
                    ? Library.ENV.names.get(name) : found;
        // What the pack declares goes before what the library has, so an old pack keeps its own clamp().
        if(functions.containsKey(name) && (cell == null || cell.value instanceof Fun fun && fun.closure == Library.ENV)) {
            Function function = functions.get(name);
            List<Val> args = args(call, env);
            // A pack can have a lerp of five numbers and still use the one of three.
            int expected = function.getArgNumber();
            if(expected >= 0 && args.size() != expected && flat(args, call.pos()).length != expected && Library.ENV.names.get(name) instanceof Cell other
               && other.value instanceof Fun fun && fun.fn.parameters().size() == args.size()) return user(call, fun, args);
            return registered(call, function, args, env);
        }
        if(cell != null) {
            if(cell.value instanceof Fun fun) return user(call, fun, args(call, env));
            if(cell.value instanceof Named named) {
                List<Val> args = args(call, env);
                Ast.Call real = new Ast.Call(call.pos(), named.name, call.args());
                Function function = named.functions.get(named.name);
                return function != null ? registered(real, function, args, env) : natives(real, Functions.ALL.get(named.name), args);
            }
            throw new Fail(call.pos(), "'" + name + "' is " + kind(cell.value) + ", not a function. To multiply, write *");
        }
        Val special = special(call, env);
        if(special != null) return special;
        List<Native> natives = Functions.ALL.get(name);
        if(natives != null) return natives(call, natives, args(call, env));
        Set<String> all = new TreeSet<>(functions.keySet());
        all.addAll(Functions.ALL.keySet());
        all.addAll(SPECIAL);
        for(Env at = env; at != null; at = at.parent) at.names.forEach((n, c) -> {
            if(c.value instanceof Fun) all.add(n);
        });
        String explained = words.explain(name);
        throw new Fail(call.pos(), explained != null ? explained : unknown("function", name, all));
    }

    private Val naming(Ast.Call call, Words.Naming naming, Env env) {
        String text = null;
        List<Node> numbers = new ArrayList<>();
        for(int i = 0; i < call.args().size(); i++) {
            Ast arg = call.args().get(i);
            if(i == naming.place()) {
                text = arg instanceof Ast.Name name ? name.name() : arg instanceof Ast.Text quoted ? quoted.text() : null;
                if(text == null) throw new Fail(arg.pos(), "Here " + call.name() + "() takes a name");
            } else {
                Val value = value(arg, env);
                if(value instanceof Thing thing && thing.kinds.size() == 1) numbers.add(thing.kinds.values().iterator().next());
                else numbers.addAll(Arrays.asList(parts(value, arg.pos())));
            }
        }
        if(text == null && naming.place() >= 0) throw new Fail(call.pos(), call.name() + "() needs a name");
        DynamicFunction function;
        try {
            function = naming.with(text, numbers.size());
        } catch(IllegalArgumentException e) {
            throw new Fail(call.pos(), e.getMessage());
        }
        Node[] in = numbers.toArray(Node[]::new);
        if(function instanceof ImplicitFunction implicit) in = complete(call.name(), implicit, in, env, call.pos());
        if(in.length != function.getArgNumber()) throw new Fail(call.pos(), "'" + call.name() + "' does not take " + call.args().size() + " argument(s)");
        return new Num(graph.dynamic(function, in));
    }

    private List<Val> args(Ast.Call call, Env env) {
        List<Val> args = new ArrayList<>();
        for(Ast arg : call.args()) args.add(value(arg, env));
        return args;
    }

    private Val user(Ast.Call call, Fun fun, List<Val> args) {
        List<String> parameters = fun.fn.parameters();
        if(args.size() != parameters.size()) {
            throw new Fail(call.pos(), call.name() + "(" + String.join(", ", parameters) + ") takes " + parameters.size() + " argument(s), not " + args.size());
        }
        Env env = new Env(fun.closure, true);
        for(int i = 0; i < args.size(); i++) env.names.put(parameters.get(i), new Cell(args.get(i), false));
        if(!Library.of(fun)) return deeper(call, () -> value(fun.fn.body(), env));
        // The library uses its own functions, not the ones of the pack that have the same name, and does not see x, y and z.
        Map<String, Function> before = functions;
        boolean arguableBefore = arguable;
        functions = Map.of();
        arguable = false;
        try {
            return deeper(call, () -> value(fun.fn.body(), env));
        } catch(Fail fail) {
            throw new Fail(call.pos(), call.name() + "(" + String.join(", ", parameters) + "): " + fail.getMessage());
        } finally {
            functions = before;
            arguable = arguableBefore;
        }
    }

    private Val deeper(Ast.Call call, java.util.function.Supplier<Val> run) {
        if(++depth > DEPTH) throw new Fail(call.pos(), call.name() + " calls itself without an end. It needs an if with a condition that is known without x, y and z");
        try {
            return run.get();
        } finally {
            depth--;
        }
    }

    /** noise(p) is noise(p.x, p.z): a vector can go where its numbers would. */
    private static Node[] flat(List<Val> args, Position pos) {
        List<Node> out = new ArrayList<>();
        for(Val arg : args) out.addAll(Arrays.asList(parts(arg, pos)));
        return out.toArray(Node[]::new);
    }

    private Val registered(Ast.Call call, Function function, List<Val> args, Env env) {
        int expected = function.getArgNumber();
        Node[] flat = flat(args, call.pos());
        if(function instanceof ImplicitFunction implicit && flat.length != expected) flat = complete(call.name(), implicit, flat, env, call.pos());
        if(expected >= 0 && flat.length != expected) {
            throw new Fail(call.pos(), "'" + call.name() + "' takes " + expected + " argument(s), not " + flat.length);
        }
        if(function instanceof Definition.Source source) return inline(call, source.definition(), flat);
        if(function instanceof DynamicFunction dynamic) return new Num(graph.dynamic(dynamic, flat));
        if(function instanceof NativeFunction target) {
            try {
                Method method = target.getMethod();
                return new Num(graph.call(methods.computeIfAbsent(method, m -> new Native(m, false, 25)), flat));
            } catch(NoSuchMethodException e) {
                throw new Fail(call.pos(), "The method of '" + call.name() + "' does not exist: " + e.getMessage());
            }
        }
        throw new Fail(call.pos(), "'" + call.name() + "' is a " + function.getClass().getName() + ", which can't be called here");
    }

    private Val inline(Ast.Call call, Definition definition, Node[] args) {
        Map<String, Function> before = functions;
        boolean arguableBefore = arguable;
        functions = definition.functions();
        arguable = false; // x inside of it is not the x of here
        try {
            Env env = new Env(Library.ENV, true);
            definition.constants().forEach((name, value) -> env.names.put(name, new Cell(new Num(graph.constant(value)), false)));
            for(int i = 0; i < args.length; i++) env.names.put(definition.parameters().get(i), new Cell(new Num(args[i]), false));
            return deeper(call, () -> {
                try {
                    return value(definition.body(), env);
                } catch(Fail fail) {
                    throw new Fail(call.pos(), "In the function " + call.name() + ", line " + fail.pos.getLine() + ", column " + fail.pos.getPos() + ": " + fail.getMessage());
                }
            });
        } finally {
            functions = before;
            arguable = arguableBefore;
        }
    }

    private Val natives(Ast.Call call, List<Native> natives, List<Val> args) {
        String name = call.name();
        if(!Functions.SEEDED.contains(name) && !name.equals("hash")) {
            Native target = natives.get(0);
            int expected = target.method().getParameterCount();
            // min(a, b, c, ...)
            if((name.equals("min") || name.equals("max")) && args.size() > 2) {
                Val out = args.get(0);
                for(int i = 1; i < args.size(); i++) out = each(call.pos(), name + "()", in -> graph.call(target, in), out, args.get(i));
                return out;
            }
            if(args.size() != expected) {
                Node[] flat = flat(args, call.pos());
                if(flat.length == expected) return new Num(graph.call(target, flat));
                throw new Fail(call.pos(), "'" + name + "' takes " + expected + " argument(s), not " + args.size());
            }
            return each(call.pos(), name + "()", in -> graph.call(target, in), args.toArray(Val[]::new));
        }
        Node[] flat = flat(args, call.pos());
        for(Native target : natives) if(target.method().getParameterCount() - (target.seeded() ? 1 : 0) == flat.length) return new Num(graph.call(target, flat));
        throw new Fail(call.pos(), "'" + name + "' takes " + String.join(" or ", natives.stream().map(n -> "" + (n.method().getParameterCount() - (n.seeded() ? 1 : 0))).toList()) +
                                   " numbers, not " + flat.length);
    }

    // ------------------------------------------------------------------ what is not a function of numbers

    static final List<String> SPECIAL = List.of("if", "vec2", "vec3", "sum", "curve", "spline", "steps", "pick", "len", "at", "warp", "grad", "slope", "lowres");

    private Val special(Ast.Call call, Env env) {
        Position pos = call.pos();
        List<Ast> args = call.args();
        switch(call.name()) {
            case "if" -> {
                need(call, 3, "if(condition, value, value)");
                return value(new Ast.If(call.pos(), args.get(0), args.get(1), args.get(2)), env);
            }
            case "vec2", "vec3" -> {
                int size = call.name().charAt(3) - '0';
                Node[] flat = flat(args(call, env), pos);
                if(flat.length == 1) {
                    Node[] same = new Node[size];
                    Arrays.fill(same, flat[0]);
                    return of(same);
                }
                if(flat.length != size) throw new Fail(pos, call.name() + " takes " + size + " numbers, not " + flat.length);
                return of(flat);
            }
            case "sum" -> {
                Node out = graph.constant(0);
                for(Val value : args(call, env)) {
                    if(value instanceof Items items) for(Val item : items.values) out = graph.add(out, number(item, pos, "An item"));
                    else for(Node part : parts(value, pos)) out = graph.add(out, part);
                }
                return new Num(out);
            }
            case "len" -> {
                if(args.size() == 1 && value(args.get(0), env) instanceof Items items) return new Num(graph.constant(items.values.size()));
                throw new Fail(pos, "len(list) takes a list");
            }
            case "pick" -> {
                need(call, 2, "pick(number, [a, b, c])");
                if(!(value(args.get(1), env) instanceof Items items)) throw new Fail(args.get(1).pos(), "pick(number, [a, b, c]) takes a list");
                return pick(items.values, number(value(args.get(0), env), pos, "The number"), pos);
            }
            case "curve", "spline", "steps" -> {
                need(call, 2, call.name() + "(number, [0: 10, 0.5: 40, 1: 100])");
                return curve(call, number(value(args.get(0), env), args.get(0).pos(), "The place in the curve"), value(args.get(1), env));
            }
            case "at" -> {
                if(args.size() < 2) throw new Fail(pos, "at(expression, x, z) or at(expression, x, y, z)");
                List<Val> where = new ArrayList<>();
                for(Ast arg : args.subList(1, args.size())) where.add(value(arg, env));
                return moved(value(args.get(0), env), flat(where, pos), pos);
            }
            case "warp" -> {
                if(args.size() < 2) throw new Fail(pos, "warp(expression, dx, dz) or warp(expression, dx, dy, dz)");
                List<Val> by = new ArrayList<>();
                for(Ast arg : args.subList(1, args.size())) by.add(value(arg, env));
                Node[] offset = flat(by, pos);
                if(offset.length == 1) throw new Fail(pos, "warp needs how much to move on each side: dx, dz or dx, dy, dz");
                Node[] place = place(offset.length, pos);
                for(int i = 0; i < offset.length; i++) offset[i] = graph.add(place[i], offset[i]);
                return moved(value(args.get(0), env), offset, pos);
            }
            case "grad", "slope" -> {
                if(args.isEmpty() || args.size() > 2) throw new Fail(pos, call.name() + "(expression) or " + call.name() + "(expression, distance)");
                Node node = number(value(args.get(0), env), args.get(0).pos(), "The expression");
                Node distance = args.size() == 2 ? number(value(args.get(1), env), args.get(1).pos(), "The distance") : graph.constant(1);
                Node[] place = place(2, pos);
                Node[] out = new Node[2];
                for(int i = 0; i < 2; i++) {
                    Node[] plus = place.clone(), minus = place.clone();
                    plus[i] = graph.add(place[i], distance);
                    minus[i] = graph.sub(place[i], distance);
                    out[i] = graph.div(graph.sub(moved(node, plus, pos), moved(node, minus, pos)), graph.mul(distance, graph.constant(2)));
                }
                if(call.name().equals("grad")) return of(out);
                return new Num(graph.call(Functions.SQRT, graph.add(graph.mul(out[0], out[0]), graph.mul(out[1], out[1]))));
            }
            case "lowres" -> {
                if(args.size() < 2 || args.size() > 3) throw new Fail(pos, "lowres(expression, blocks) or lowres(expression, blocks, blocks up)");
                Node node = number(value(args.get(0), env), args.get(0).pos(), "The expression");
                Node step = number(value(args.get(1), env), args.get(1).pos(), "The size");
                Node up = args.size() == 3 ? number(value(args.get(2), env), args.get(2).pos(), "The size") : step;
                if(!step.isConst() || !up.isConst() || step.value < 1 || up.value < 1) throw new Fail(pos, "The size of lowres is a number of blocks from 1 on, known beforehand");
                if(!node.loops.isEmpty()) throw new Fail(pos, "lowres can't use the variables of a loop around it");
                if(node.isConst()) return new Num(node);
                Node[] place = place(axis("y") == null ? 2 : 3, pos);
                Node y = place.length == 3 ? place[1] : graph.constant(0), z = place[place.length - 1];
                long axes = place[0].args | y.args | z.args;
                if((node.args & ~axes) != 0) throw new Fail(pos, "lowres only works for what depends on x, y and z");
                boolean flat = (node.args & y.args) == 0;
                LowRes data = grids.computeIfAbsent(List.of(node, step.value, up.value), k ->
                    new LowRes(node, step.value, up.value, flat, arguments.size(), new int[]{ place[0].index, place.length == 3 ? y.index : -1, z.index }));
                return new Num(graph.lowRes(data, place[0], flat ? graph.constant(0) : y, z));
            }
            default -> {
                return null;
            }
        }
    }

    private static void need(Ast.Call call, int count, String form) {
        if(call.args().size() != count) throw new Fail(call.pos(), "It is " + form);
    }

    private Node[] place(int size, Position pos) {
        Node[] out = size == 2 ? new Node[]{ axis("x"), axis("z") } : new Node[]{ axis("x"), axis("y"), axis("z") };
        if(size < 2 || size > 3 || Arrays.stream(out).anyMatch(Objects::isNull)) throw new Fail(pos, "There is no x, " + (size == 3 ? "y, " : "") + "z here to move");
        return out;
    }

    private Val moved(Val value, Node[] to, Position pos) {
        place(to.length, pos);
        Node[] parts = parts(value, pos), out = new Node[parts.length];
        for(int i = 0; i < out.length; i++) out[i] = moved(parts[i], to, pos);
        return of(out);
    }

    private static final String STAYS = "What a grid has can't be read somewhere else like this: write the cell, as h[1, 0]";

    private Node moved(Node node, Node[] to, Position pos) {
        if(reads != null && node.args >>> arguments.size() != 0) throw new Fail(pos, STAYS);
        Map<Integer, Node> args = new HashMap<>();
        args.put(axis("x").index, to[0]);
        if(to.length == 3) args.put(axis("y").index, to[1]);
        args.put(axis("z").index, to[to.length - 1]);
        return graph.substitute(node, args);
    }

    private Val curve(Ast.Call call, Node t, Val value) {
        Position pos = call.pos();
        if(!(value instanceof Items items) || items.keys == null || items.keys.isEmpty()) {
            throw new Fail(call.args().get(1).pos(), call.name() + " takes a list of places and values, as [0: 10, 0.5: 40, 1: 100]");
        }
        double[] at = new double[items.keys.size()];
        for(int i = 0; i < at.length; i++) {
            if(!items.keys.get(i).isConst()) throw new Fail(call.args().get(1).pos(), "The places of a curve are numbers known beforehand (the values can be anything)");
            at[i] = items.keys.get(i).value;
            if(i > 0 && !(at[i] > at[i - 1])) throw new Fail(call.args().get(1).pos(), "The places of a curve go up: " + at[i] + " comes after " + at[i - 1]);
        }
        double[] values = numbers(items.values);
        if(values != null) {
            int mode = call.name().equals("curve") ? Lib.TABLE_CURVE : call.name().equals("spline") ? Lib.TABLE_SPLINE : Lib.TABLE_STEPS;
            return new Num(graph.table(mode, Lib.curve(at, values, mode == Lib.TABLE_SPLINE), t));
        }
        // With values that are calculated: only the two around the place are.
        Val out = items.values.get(at.length - 1);
        for(int i = at.length - 2; i >= 0; i--) {
            Node s = graph.div(graph.sub(t, graph.constant(at[i])), graph.constant(at[i + 1] - at[i]));
            Val segment;
            if(call.name().equals("steps")) segment = items.values.get(i);
            else {
                Node way = call.name().equals("curve") ? s : graph.mul(graph.mul(s, s), graph.sub(graph.constant(3), graph.mul(graph.constant(2), s)));
                segment = each(pos, call.name() + "()", in -> graph.add(in[0], graph.mul(graph.sub(in[1], in[0]), way)), items.values.get(i), items.values.get(i + 1));
            }
            out = select(graph.compare(Op.LT, t, graph.constant(at[i + 1])), segment, out, pos);
        }
        return select(graph.compare(Op.LT, t, graph.constant(at[0])), items.values.get(0), out, pos);
    }

    // ------------------------------------------------------------------ help

    static String unknown(String what, String name, Collection<String> known) {
        String best = null;
        int distance = Math.max(1, name.length() / 3) + 1;
        for(String candidate : known) {
            int d = candidate.equalsIgnoreCase(name) ? 0 : distance(candidate, name);
            if(d < distance) {
                distance = d;
                best = candidate;
            }
        }
        return "Unknown " + what + ": '" + name + "'" + (best == null ? "" : ". Did you mean '" + best + "'?");
    }

    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for(int j = 0; j < row.length; j++) row[j] = j;
        for(int i = 1; i <= a.length(); i++) {
            int corner = row[0];
            row[0] = i;
            for(int j = 1; j <= b.length(); j++) {
                int above = row[j];
                row[j] = Math.min(Math.min(above, row[j - 1]) + 1, corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                corner = above;
            }
        }
        return row[b.length()];
    }

    /** Reads the files of include. */
    interface Source {
        String include(String path) throws Exception;
    }


    /** The functions written in the language, read once. */
    static final class Library {
        private static final Set<String> NAMES = new HashSet<>();
        /** Its functions see each other. Nothing in it changes, so every expression uses the same. */
        private static final Env ENV = new Env(null, false);
        /** What include "recipes" gives. */
        private static final Env RECIPES = new Env(ENV, false);
        
        static {
            read("library.math", ENV);
            NAMES.addAll(ENV.names.keySet());
            read("recipes.math", RECIPES);
        }
        
        private static void read(String file, Env env) {
            List<ParseError> errors = new ArrayList<>();
            Ast.Block block;
            try(var in = Lowering.class.getResourceAsStream("/com/dfsek/paralithic/" + file)) {
                block = SyntaxParser.read(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), true, errors, new ArrayList<>());
            } catch(java.io.IOException e) {
                throw new ExceptionInInitializerError(e);
            }
            if(!errors.isEmpty()) throw new IllegalStateException(file + ": " + errors);
            for(Ast.Statement statement : block.statements()) {
                Ast.Fn fn = (Ast.Fn) statement;
                env.names.put(fn.name(), new Cell(new Fun(fn, env), false));
            }
        }
        
        /** Whether a function comes with the language, and not with who uses it. */
        private static boolean of(Fun fun) {
            return fun.closure == ENV || fun.closure == RECIPES;
        }

        static boolean has(String name) {
            return NAMES.contains(name);
        }

        static Set<String> names() {
            return NAMES;
        }
    }
}
