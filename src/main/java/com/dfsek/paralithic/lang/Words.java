package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.DynamicFunction;

import java.util.Collection;
import java.util.List;
import java.util.Map;


/**
 * The names an expression can use that are not numbers of the language: things of who uses it, as biomes or blocks. Each
 * thing is a number in a table that only the owner knows; here they can be chosen and compared, and nothing else.
 */
public interface Words {
    Words NONE = new Words() {
    };

    /**
     * @param function what calculates it. Null when it is the argument with this name
     * @param kind     what kind of thing it is, or null for an ordinary number
     */
    record Value(DynamicFunction function, String kind) {
    }


    /** A function that takes the name of something, as {@code biomeDistance(OCEAN)}. */
    interface Naming {
        /** Which argument is the name, from 0, or -1 when none is and it only wants to know of each call. */
        int place();

        /**
         * @param numbers how many other arguments there are
         *
         * @throws IllegalArgumentException with what is wrong
         */
        DynamicFunction with(String name, int numbers);
    }

    /** The number of what has this name, for every kind of thing that has it. The keys are how a person calls the kind: "biome". */
    default Map<String, Integer> things(String name) {
        return Map.of();
    }

    /** A value of the place, by name. Null when there is none. */
    default Value value(String name) {
        return null;
    }

    default Naming naming(String name) {
        return null;
    }

    /** For a name that exists but not here: why. Null when there is nothing to say. */
    default String explain(String name) {
        return null;
    }

    /** Every name, to suggest the nearest one. */
    default Collection<String> names() {
        return List.of();
    }
}
