package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.tokenizer.ParseError;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.List;
import java.util.Set;


/** Finds what is written and never used. A name that starts with _ is left alone. */
final class Lint {
    private final List<ParseError> warnings;

    private Lint(List<ParseError> warnings) {
        this.warnings = warnings;
    }

    static void unused(Ast.Block program, List<ParseError> warnings) {
        new Lint(warnings).read(program, new ObjectOpenHashSet<>());
    }

    /** Adds every name that is read to used. */
    private void read(Ast ast, Set<String> used) {
        switch(ast) {
            case null -> {
            }
            case Ast.Num ignored -> {
            }
            case Ast.Text ignored -> {
            }
            case Ast.Name name -> used.add(name.name());
            case Ast.Binary binary -> {
                read(binary.left(), used);
                read(binary.right(), used);
            }
            case Ast.Unary unary -> read(unary.value(), used);
            case Ast.Call call -> {
                used.add(call.name());
                for(Ast arg : call.args()) read(arg, used);
            }
            case Ast.Field field -> read(field.value(), used);
            case Ast.Index index -> {
                read(index.list(), used);
                read(index.index(), used);
            }
            case Ast.Offset offset -> {
                read(offset.grid(), used);
                read(offset.dx(), used);
                read(offset.dz(), used);
            }
            case Ast.Items items -> {
                if(items.keys() != null) for(Ast key : items.keys()) read(key, used);
                for(Ast value : items.values()) read(value, used);
            }
            case Ast.If branch -> {
                read(branch.condition(), used);
                read(branch.then(), used);
                read(branch.otherwise(), used);
            }
            case Ast.InMode in -> read(in.body(), used);
            case Ast.Block block -> {
                // From the end: what is used is used after it is made.
                read(block.result(), used);
                for(Ast.Statement statement : block.statements().reversed()) statement(statement, used);
            }
        }
    }

    private void statement(Ast.Statement statement, Set<String> used) {
        switch(statement) {
            case Ast.Let let -> {
                if(!used.contains(let.name()) && !let.name().startsWith("_")) warnings.add(ParseError.warning(let.pos(), "'" + let.name() + "' is never used"));
                read(let.value(), used);
            }
            case Ast.Assign assign -> read(assign.value(), used);
            case Ast.Out out -> {
                used.add(out.name());
                read(out.value(), used);
            }
            case Ast.Fn fn -> read(fn.body(), used);
            case Ast.For loop -> {
                read(loop.body(), used);
                read(loop.from(), used);
                read(loop.to(), used);
                read(loop.step(), used);
            }
            case Ast.While loop -> {
                read(loop.body(), used);
                read(loop.condition(), used);
            }
            case Ast.IfStatement branch -> {
                read(branch.then(), used);
                read(branch.otherwise(), used);
                read(branch.condition(), used);
            }
            case Ast.Place place -> read(place.value(), used);
            case Ast.Grid grid -> read(grid.value(), used);
            case Ast.Repeat repeat -> {
                read(repeat.times(), used);
                for(Ast.Statement inner : repeat.body().reversed()) statement(inner, used);
            }
            case Ast.Param ignored -> {
            }
            case Ast.Include ignored -> {
            }
        }
    }
}
