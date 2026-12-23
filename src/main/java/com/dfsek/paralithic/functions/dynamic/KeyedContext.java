package com.dfsek.paralithic.functions.dynamic;

/**
 * A context that is only a number, as the seed of a world. Two contexts with the same key must give the same results: with
 * it an expression can keep what it calculated for a column, and has a seed for its own noises.
 */
public interface KeyedContext extends Context {
    long key();
}
