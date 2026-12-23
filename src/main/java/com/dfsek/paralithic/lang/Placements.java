package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;

import java.util.*;


/** A section whose names are orders: every one that is reached counts, in the order they are written. */
public final class Placements {
    /** The orders of one expression: its value is a number with a bit for each one that is reached. */
    static final int EACH = 50;

    private final List<CompiledExpression> sets;
    private final int[] things;

    Placements(List<CompiledExpression> sets, int[] things) {
        this.sets = List.copyOf(sets);
        this.things = things;
    }

    /** The numbers of the things to place here. */
    public List<Integer> at(Context context, double... args) {
        List<Integer> out = List.of();
        for(int i = 0; i < sets.size(); i++) {
            long set = (long) sets.get(i).evaluate(context, args);
            if(set == 0) continue;
            if(out.isEmpty()) out = new ArrayList<>();
            for(; set != 0; set &= set - 1) out.add(things[i * EACH + Long.numberOfTrailingZeros(set)]);
        }
        return out;
    }

    /** Every thing it can place. */
    public Set<Integer> possible() {
        Set<Integer> out = new LinkedHashSet<>();
        for(int thing : things) out.add(thing);
        return out;
    }

    public Set<DynamicFunction> dynamics() {
        Set<DynamicFunction> out = Collections.newSetFromMap(new IdentityHashMap<>());
        sets.forEach(set -> out.addAll(set.dynamics()));
        return out;
    }

    public List<String> warnings() {
        return sets.isEmpty() ? List.of() : sets.get(0).warnings();
    }
}
