package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.eval.tokenizer.ParseError;
import com.dfsek.paralithic.functions.Function;
import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.lang.Graph.Node;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectRBTreeSet;
import java.util.*;


/** From text to an expression. {@link com.dfsek.paralithic.eval.parser.Parser} is how it is used from outside. */
public final class Language {
    private Language() {
    }

    /** Reads the files of include. */
    public interface Files {
        String read(String path) throws Exception;
    }

    /**
     * @param name      what its class is called, for a profiler, or null
     * @param arguments the names of the arguments, in the order they are given
     * @param inner     the argument that changes fastest, or -1
     * @param errors    where the errors go
     *
     * @return null when there are errors
     */
    public static CompiledExpression compile(String name, String text, List<String> arguments, Map<String, Double> constants, Map<String, Function> functions, Words words, Mode mode, Params params,
                                             Files files, int inner, List<ParseError> errors) {
        List<ParseError> warnings = new ObjectArrayList<>();
        Lowering lowering = new Lowering(name == null ? Labels.PLAIN : name, mode, params, files::read, arguments, constants, functions, words, errors, warnings);
        Node root = lower(text, lowering, errors, warnings);
        if(root == null) return null;
        return made(root, lowering, arguments.size(), inner, warnings);
    }

    static CompiledExpression made(Node root, Lowering lowering, int arguments, int inner, List<ParseError> warnings) {
        // Longer than the arguments for who gives more than it uses, as before; never shorter than the ones it reads.
        CompiledExpression expression = Codegen.compile(root, arguments, inner, lowering.labels);
        expression.program(new CompiledExpression.Program(root, lowering.names, lowering.outputs, arguments, inner, lowering.graph.size(),
            warnings.stream().map(w -> w.getMessage().trim()).toList(), lowering.labels));
        return expression;
    }

    /** The parts of a file, without looking at what is in them. */
    public static WorldFile world(String text, List<ParseError> errors) {
        return SyntaxParser.world(text, errors, new ObjectArrayList<>());
    }

    /** @param kind what its value has to be, or null for a number */
    public static CompiledExpression compile(WorldFile.Part part, List<String> arguments, Map<String, Double> constants, Map<String, Function> functions, Words words, Mode mode, Params params,
                                             Files files, String kind, List<ParseError> errors) {
        List<ParseError> warnings = new ObjectArrayList<>();
        Lowering lowering = new Lowering(part.label(), mode, params, files::read, arguments, constants, functions, words, errors, warnings);
        Node root = lowering.run(part.raw(), kind);
        return root == null || !errors.isEmpty() ? null : made(root, lowering, arguments.size(), arguments.indexOf("y"), warnings);
    }

    /** A section where names are orders, all of one kind. */
    public static Placements places(WorldFile.Part part, List<String> arguments, Map<String, Double> constants, Map<String, Function> functions, Words words, Mode mode, Params params,
                                    Files files, String kind, List<ParseError> errors) {
        List<ParseError> warnings = new ObjectArrayList<>();
        Lowering lowering = new Lowering(part.label(), mode, params, files::read, arguments, constants, functions, words, errors, warnings);
        List<Lowering.Order> orders = lowering.places(part.raw(), kind);
        if(orders == null || !errors.isEmpty()) return null;
        List<CompiledExpression> sets = new ObjectArrayList<>();
        for(int from = 0; from < orders.size(); from += Placements.EACH) {
            Node set = lowering.graph.constant(0);
            for(int i = from; i < Math.min(orders.size(), from + Placements.EACH); i++) {
                Node bit = lowering.graph.constant(1L << i - from);
                set = lowering.graph.add(set, lowering.graph.select(orders.get(i).condition(), bit, lowering.graph.constant(0)));
            }
            sets.add(made(set, lowering, arguments.size(), -1, warnings));
        }
        return new Placements(sets, orders.stream().mapToInt(Lowering.Order::thing).toArray());
    }

    /** The arguments are x and z. */
    public static RegionProgram region(WorldFile.Region region, Map<String, Double> constants, Map<String, Function> functions, Words words, Mode mode, Params params, Files files,
                                       List<ParseError> errors) {
        Lowering lowering = new Lowering(region.label(), mode, params, files::read, List.of("x", "z"), constants, functions, words, errors, new ObjectArrayList<>());
        RegionProgram program = lowering.region(region);
        if(program == null || !errors.isEmpty()) return null;
        long blocks = program.reach() * (long) region.step();
        if(blocks > region.size()) {
            errors.add(ParseError.error(region.raw().pos(), "The region " + region.name() + " looks " + blocks +
                                                            " blocks around it with everything it does, and that can't be more than its size, " + region.size()));
            return null;
        }
        return program;
    }

    private static Node lower(String text, Lowering lowering, List<ParseError> errors, List<ParseError> warnings) {
        Ast.Block program = SyntaxParser.read(text, false, errors, warnings);
        if(!errors.isEmpty()) return null;
        Lint.unused(program, warnings);
        Node root = lowering.run(program);
        return errors.isEmpty() ? root : null;
    }

    /** The value at one place, without compiling. Null when there are errors. */
    public static Double evaluate(String text, List<String> arguments, Map<String, Double> constants, Map<String, Function> functions, Words words, Mode mode, Params params, Files files, double[] args,
                                  List<ParseError> errors) {
        Node root = lower(text, new Lowering(Labels.PLAIN, mode, params, files::read, arguments, constants, functions, words, errors, new ObjectArrayList<>()), errors, new ObjectArrayList<>());
        return root == null ? null : new Interpreter(new Context() {
        }, args).value(root);
    }

    /** A function to register in others. It is read, and checked with numbers as arguments, but not compiled. */
    public static Definition define(String text, List<String> parameters, Map<String, Double> constants, Map<String, Function> functions, Words words, Files files,
                                    List<ParseError> errors) {
        Ast.Block body = SyntaxParser.read(text, false, errors, new ObjectArrayList<>());
        if(!errors.isEmpty()) return null;
        new Lowering(Labels.PLAIN, Mode.NORMAL, null, files::read, parameters, constants, functions, words, errors, new ObjectArrayList<>()).run(body);
        if(!errors.isEmpty()) return null;
        return new Definition(List.copyOf(parameters), body, functions, Map.copyOf(constants));
    }

    /**
     * Keeps the classes of expressions in a folder, for the next start to be faster. For all expressions of this program, and off until this is called.
     *
     * @param folder one only for this, that nobody else can write to, since what is there runs; or null to stop
     */
    public static void store(java.nio.file.Path folder) throws java.io.IOException {
        Store.use(folder);
    }

    /** The names of everything that can be called, for the documentation and to suggest. */
    public static Set<String> functions() {
        Set<String> all = new ObjectRBTreeSet<>(Functions.ALL.keySet());
        all.addAll(Lowering.SPECIAL);
        all.addAll(Lowering.Library.names());
        return all;
    }
}
