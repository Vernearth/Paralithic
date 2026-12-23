package com.dfsek.paralithic.functions.dynamic;

import java.util.List;


/**
 * A function whose last arguments can be left out: they are the variables with these names where it is called. One that
 * leaves out all of them is written without parentheses, as a variable: {@code height} for {@code height(x, z)}.
 */
public interface ImplicitFunction extends DynamicFunction {
    /** The names of its last arguments, in order. */
    List<String> implicit();
}
