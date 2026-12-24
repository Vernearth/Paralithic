package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import java.util.List;
import java.util.Set;


/** A section whose names are orders: every one that is reached counts, in the order they are written. */
public final class Placements {
    /** The orders of one expression: its value is a number with a bit for each one that is reached. */
    static final int EACH = 50;

    private final CompiledExpression[] sets;
    private final int[] things;

    Placements(List<CompiledExpression> sets, int[] things) {
        this.sets = sets.toArray(CompiledExpression[]::new);
        this.things = things;
    }

    /** The numbers of the things to place here. */
    public IntList at(Context context, double... args) {
        IntArrayList out = null;
        for(int i = 0; i < sets.length; i++) {
            long set = (long) sets[i].evaluate(context, args);
            if(set == 0) continue;
            if(out == null) out = new IntArrayList(4);
            for(; set != 0; set &= set - 1) out.add(things[i * EACH + Long.numberOfTrailingZeros(set)]);
        }
        return out == null ? IntLists.EMPTY_LIST : out;
    }

    /** Every thing it can place. */
    public IntSet possible() {
        return new IntLinkedOpenHashSet(things);
    }

    public Set<DynamicFunction> dynamics() {
        Set<DynamicFunction> out = new ReferenceOpenHashSet<>();
        for(CompiledExpression set : sets) out.addAll(set.dynamics());
        return out;
    }

    public List<String> warnings() {
        return sets.length == 0 ? List.of() : sets[0].warnings();
    }
}
