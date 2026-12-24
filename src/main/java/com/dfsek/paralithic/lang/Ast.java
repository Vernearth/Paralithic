package com.dfsek.paralithic.lang;

import java.util.List;


/** What the parser reads. Nothing is resolved here: names get their meaning in {@link Lowering}. */
sealed interface Ast {
    Pos pos();

    record Num(Pos pos, double value) implements Ast {
    }


    record Name(Pos pos, String name) implements Ast {
    }


    /** A name between quotes. */
    record Text(Pos pos, String text) implements Ast {
    }


    record Binary(Pos pos, String op, Ast left, Ast right) implements Ast {
    }


    /** op: -, !, | (absolute value). */
    record Unary(Pos pos, String op, Ast value) implements Ast {
    }


    record Call(Pos pos, String name, List<Ast> args) implements Ast {
    }


    /** v.x, v.xz */
    record Field(Pos pos, Ast value, String name) implements Ast {
    }


    record Index(Pos pos, Ast list, Ast index) implements Ast {
    }


    /** h[1, 0]: another cell of a grid. */
    record Offset(Pos pos, Ast grid, Ast dx, Ast dz) implements Ast {
    }


    /** [1, 2, 3], or [0: 10, 0.5: 40] where keys is not null. */
    record Items(Pos pos, List<Ast> keys, List<Ast> values) implements Ast {
    }


    record If(Pos pos, Ast condition, Ast then, Ast otherwise) implements Ast {
    }


    /** fast { ... }: this part with another mode. */
    record InMode(Pos pos, com.dfsek.paralithic.eval.parser.Mode mode, Block body) implements Ast {
    }


    /** Statements and the value at the end; result is null in the body of an if or a for that only assigns. */
    record Block(Pos pos, List<Statement> statements, Ast result) implements Ast {
    }


    sealed interface Statement {
        Pos pos();
    }


    /** let name = value; or var name = value; */
    record Let(Pos pos, String name, Ast value, boolean mutable) implements Statement {
    }


    /** param name = 40 in 0..100; low and high are null without a range. */
    record Param(Pos pos, String name, Ast value, Ast low, Ast high) implements Statement {
    }


    record Assign(Pos pos, String name, Ast value) implements Statement {
    }


    record Out(Pos pos, String name, Ast value) implements Statement {
    }


    record Fn(Pos pos, String name, List<String> parameters, Ast body) implements Statement {
    }


    record For(Pos pos, String name, Ast from, Ast to, Ast step, Block body) implements Statement {
    }


    record While(Pos pos, Ast condition, Block body) implements Statement {
    }


    record IfStatement(Pos pos, Ast condition, Block then, Block otherwise) implements Statement {
    }


    record Include(Pos pos, String path) implements Statement {
    }


    /** A name alone in a line, where names are orders. */
    record Place(Pos pos, Ast value) implements Statement {
    }


    /** grid name = value; */
    record Grid(Pos pos, String name, Ast value) implements Statement {
    }


    /** repeat 6 { ... } */
    record Repeat(Pos pos, Ast times, List<Statement> body) implements Statement {
    }
}
