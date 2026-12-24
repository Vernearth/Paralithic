package com.dfsek.paralithic.functions.dynamic;

import com.dfsek.paralithic.lang.Bounds;


/** A function that knows between what it stays, for {@link com.dfsek.paralithic.lang.CompiledExpression#bounds}. Without it, it can be anything. */
public interface BoundedFunction extends DynamicFunction {
    /**
     * @param low  the least each argument is
     * @param high the most each argument is
     */
    Bounds bounds(Context context, double[] low, double[] high);
}
