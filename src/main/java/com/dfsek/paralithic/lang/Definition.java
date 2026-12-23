package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.Function;

import java.util.List;
import java.util.Map;


/**
 * A function written in the language, with what it can use. A call of it is written into the expression that calls it, so
 * it costs nothing by itself and what it shares with the rest is calculated once.
 *
 * @param parameters the names of its arguments
 * @param functions  the functions it can call besides the ones everybody has
 */
public record Definition(List<String> parameters, Ast.Block body, Map<String, Function> functions, Map<String, Double> constants) {
    /** A {@link Function} that has one. */
    public interface Source extends Function {
        Definition definition();
    }
}
