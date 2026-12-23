package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.tokenizer.Position;


/** Where something is in the source: line and column from 1, offset from 0. */
public record Pos(int line, int column, int offset) implements Position {
    @Override
    public int getLine() {
        return line;
    }

    @Override
    public int getPos() {
        return column;
    }
}
