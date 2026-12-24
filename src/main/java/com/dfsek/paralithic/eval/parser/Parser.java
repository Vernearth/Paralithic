/*
 * Made with all the love in the world
 * by scireum in Remshalden, Germany
 *
 * Copyright by scireum GmbH
 * http://www.scireum.de - info@scireum.de
 *
 * Paralithic by Polyhedral Development; this fork by Vernearth.
 */

package com.dfsek.paralithic.eval.parser;

import com.dfsek.paralithic.Expression;
import com.dfsek.paralithic.eval.tokenizer.ParseError;
import com.dfsek.paralithic.eval.tokenizer.ParseException;
import com.dfsek.paralithic.functions.Function;
import com.dfsek.paralithic.lang.*;

import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.io.IOException;
import java.io.Reader;
import java.util.*;


/**
 * Parses an expression into Java bytecode.
 * <pre>
 * Scope scope = new Scope();
 * scope.addInvocationVariable("x");
 * Expression expr = new Parser().parse("let a = x * 2; a * a + 1", scope);
 * expr.evaluate(3); // 37
 * </pre>
 * Everything Paralithic 0.8.1 accepts gives the same result here. The language is in README.md.
 */
public class Parser {
    private final Map<String, Function> functions = new Object2ObjectRBTreeMap<>();
    private final ParseOptions options;
    private final List<ParseError> errors = new ObjectArrayList<>();
    private Includes includes = path -> {
        throw new IOException("There is nowhere to read files from here");
    };
    private String inner = null, name = null;
    private Words words = Words.NONE;
    private Mode mode = Mode.NORMAL;
    private Params params = null;
    
    public Parser() {
        this(new ParseOptions());
    }
    
    public Parser(ParseOptions options) {
        this.options = options;
    }
    
    /**
     * Registers a new function which can be referenced from within an expression. It has to be registered before the
     * expression is parsed, and replaces the one with the same name.
     */
    public void registerFunction(String name, Function function) {
        functions.put(name, function);
    }
    
    /** Where the files of {@code include "path";} come from. */
    public Parser includes(Includes includes) {
        this.includes = includes;
        return this;
    }
    
    /**
     * The variable that changes fastest from one evaluation to the next, as y in a terrain. What does not depend on it is
     * kept from one evaluation to the next, when the context is a {@link com.dfsek.paralithic.functions.dynamic.KeyedContext}.
     */
    public Parser inner(String name) {
        this.inner = name;
        return this;
    }
    
    /** What the classes of its expressions are called from now on, to find them in a profiler. The parts of a file have names already. */
    public Parser name(String name) {
        this.name = name;
        return this;
    }
    
    /** What it may give up to be faster. What {@link #define} makes takes the mode of the expression that calls it. */
    public Parser mode(Mode mode) {
        this.mode = java.util.Objects.requireNonNull(mode);
        return this;
    }
    
    /** Lets who has it change the values of {@code param}. Without it they are constants, which is faster. */
    public Parser params(Params params) {
        this.params = params;
        return this;
    }
    
    /** The names it can use for things that are not numbers. */
    public Parser words(Words words) {
        this.words = words;
        return this;
    }

    public Expression parse(String input) throws ParseException {
        return parse(input, new Scope());
    }
    
    public Expression parse(Reader input) throws ParseException {
        return parse(input, new Scope());
    }
    
    public Expression parse(Reader input, Scope scope) throws ParseException {
        return parse(read(input), scope);
    }
    
    /**
     * @param scope the scope used to resolve variables
     *
     * @throws ParseException if the expression contains one or more errors
     */
    public Expression parse(String input, Scope scope) throws ParseException {
        return compile(input, scope);
    }
    
    /** As parse, with what the tools need: the outputs, the variables, the cost. */
    public CompiledExpression compile(String input, Scope scope) throws ParseException {
        errors.clear();
        List<String> arguments = scope.invocationVariables();
        CompiledExpression expression = Language.compile(name, input, arguments, constants(scope), new Object2ObjectOpenHashMap<>(functions), words, mode, params, includes::read,
            inner == null ? -1 : arguments.indexOf(inner), errors);
        if(expression == null) throw ParseException.create(List.copyOf(errors));
        return expression;
    }
    
    /** The parts of a file that describes a world. What is in each one is only checked when it is compiled. */
    public WorldFile world(String input) throws ParseException {
        errors.clear();
        WorldFile file = Language.world(input, errors);
        if(!errors.isEmpty()) throw ParseException.create(List.copyOf(errors));
        return file;
    }

    /** @param kind what its value has to be, as {@link Words#things} calls it, or null for a number */
    public CompiledExpression compile(WorldFile.Part part, Scope scope, String kind) throws ParseException {
        errors.clear();
        return known(Language.compile(part, scope.invocationVariables(), constants(scope), new Object2ObjectOpenHashMap<>(functions), words, mode, params, includes::read, kind, errors));
    }

    /** A section where every name is an order. */
    public Placements places(WorldFile.Part part, Scope scope, String kind) throws ParseException {
        errors.clear();
        return known(Language.places(part, scope.invocationVariables(), constants(scope), new Object2ObjectOpenHashMap<>(functions), words, mode, params, includes::read, kind, errors));
    }

    /** Its variables are x and z, whatever the scope has. */
    public RegionProgram region(WorldFile.Region region, Scope scope) throws ParseException {
        errors.clear();
        return known(Language.region(region, constants(scope), new Object2ObjectOpenHashMap<>(functions), words, mode, params, includes::read, errors));
    }

    private <T> T known(T made) throws ParseException {
        if(made == null) throw ParseException.create(List.copyOf(errors));
        return made;
    }

    /**
     * A function written in the language, for {@link #registerFunction} of another parser. The functions registered in this
     * one are the ones it can use. Calls of it are written into the expression that calls it.
     */
    public Definition define(String input, List<String> parameters) throws ParseException {
        return define(input, parameters, new Scope());
    }
    
    /** @param scope the constants it can use besides its parameters */
    public Definition define(String input, List<String> parameters, Scope scope) throws ParseException {
        errors.clear();
        Definition definition = Language.define(input, parameters, constants(scope), new Object2ObjectOpenHashMap<>(functions), words, includes::read, errors);
        if(definition == null) throw ParseException.create(List.copyOf(errors));
        return definition;
    }
    
    public double eval(String expression) throws ParseException {
        return eval(expression, new double[0]);
    }
    
    public double eval(String expression, double... args) throws ParseException {
        return eval(expression, new Scope(), args);
    }
    
    /** Calculates it once, without making a class of it. */
    public double eval(String expression, Scope scope, double... args) throws ParseException {
        errors.clear();
        Double value = Language.evaluate(expression, scope.invocationVariables(), constants(scope), new Object2ObjectOpenHashMap<>(functions), words, mode, params, includes::read, args, errors);
        if(value == null) throw ParseException.create(List.copyOf(errors));
        return value;
    }
    
    /** The errors of the last expression. */
    public List<ParseError> getErrors() {
        return errors;
    }
    
    public ParseOptions options() {
        return options;
    }
    
    private static Map<String, Double> constants(Scope scope) {
        Map<String, Double> constants = new Object2DoubleOpenHashMap<>();
        for(String name : scope.getNames()) constants.put(name, scope.find(name).getValue());
        return constants;
    }
    
    private static String read(Reader input) {
        StringBuilder out = new StringBuilder();
        char[] buffer = new char[4096];
        try {
            for(int n; (n = input.read(buffer)) >= 0; ) out.append(buffer, 0, n);
        } catch(IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out.toString();
    }
    
    @FunctionalInterface
    public interface Includes {
        String read(String path) throws IOException;
    }
    
    
    /** @param useLetExpressions let always works now: this is only here for who still asks for it */
    public record ParseOptions(boolean useLetExpressions) {
        public ParseOptions() {
            this(false);
        }
    }
}
