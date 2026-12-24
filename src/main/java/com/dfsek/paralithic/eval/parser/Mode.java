package com.dfsek.paralithic.eval.parser;

/** How much an expression may change to be faster. Each one does what the one before does. */
public enum Mode {
    /** The same bits as the text says, step by step. Only what gives the same is simplified. */
    NORMAL,
    /**
     * The same up to rounding, about 11 digits: constants are joined across operations, whole and half powers are multiplications and roots, and sine and
     * cosine are shorter. Numbers that are not finite, and a zero that divides, may become something else.
     */
    FAST,
    /**
     * About 6 digits: every function that is slow is an approximation, every division by a constant is a multiplication, and what is common is taken out
     * of sums. A floor right at the edge of a cell can fall to the other side, and what is divided by itself at 0 is no longer NaN.
     */
    ULTRA
}
