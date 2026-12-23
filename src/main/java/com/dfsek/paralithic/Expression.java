package com.dfsek.paralithic;

import com.dfsek.paralithic.functions.dynamic.Context;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public interface Expression {
    Context DEFAULT_CONTEXT = new Context() {};
    default double evaluate(double... args) {
        return evaluate(DEFAULT_CONTEXT, args);
    }

    @Contract(pure = true)
    double evaluate(@Nullable Context context, double... args);
    
    /*
     * The same without an array for the arguments: compiled expressions have the one with their number of arguments.
     */
    
    default double evaluate(@Nullable Context context, double a) {
        return evaluate(context, new double[]{ a });
    }
    
    default double evaluate(@Nullable Context context, double a, double b) {
        return evaluate(context, new double[]{ a, b });
    }
    
    default double evaluate(@Nullable Context context, double a, double b, double c) {
        return evaluate(context, new double[]{ a, b, c });
    }
    
    default double evaluate(@Nullable Context context, double a, double b, double c, double d) {
        return evaluate(context, new double[]{ a, b, c, d });
    }
}
