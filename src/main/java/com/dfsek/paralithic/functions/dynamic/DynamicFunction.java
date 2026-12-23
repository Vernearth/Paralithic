package com.dfsek.paralithic.functions.dynamic;

import com.dfsek.paralithic.functions.Function;
import org.jetbrains.annotations.Nullable;

public interface DynamicFunction extends Function {
    double eval(double... args);

    default double eval(@Nullable Context context, double... args) {
        return eval(args);
    }

    /*
     * The same without an array for the arguments. Compiled expressions call these: a function that is called often, as a
     * noise, is faster when it has the one with its number of arguments.
     */
    
    default double eval(@Nullable Context context, double a) {
        return eval(context, new double[]{ a });
    }
    
    default double eval(@Nullable Context context, double a, double b) {
        return eval(context, new double[]{ a, b });
    }
    
    default double eval(@Nullable Context context, double a, double b, double c) {
        return eval(context, new double[]{ a, b, c });
    }
    
    default double eval(@Nullable Context context, double a, double b, double c, double d) {
        return eval(context, new double[]{ a, b, c, d });
    }
}
