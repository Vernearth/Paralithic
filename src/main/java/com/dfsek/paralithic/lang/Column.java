package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.KeyedContext;


/**
 * What an expression already calculated for a column. A terrain asks for the same x and z with one y after the other, and
 * most of its noise does not depend on y: this keeps it, for each thread. Public because generated classes use it.
 */
public final class Column {
    /** The most arguments, without the one that changes fastest, that an expression keeps columns for. */
    static final int MOST = 3;
    
    /** A bit for each value that is here. */
    public long mask;
    public final double[] values;
    // Fields and not an array: this runs for every block, and is most of what a simple terrain costs.
    private double a, b, c;
    private long key;
    private int changes;
    
    private Column(int values) {
        this.values = new double[values];
    }
    
    static ThreadLocal<Column> each(int values) {
        return ThreadLocal.withInitial(() -> new Column(values));
    }
    
    public static Column open(ThreadLocal<Column> columns, Context context, double a, double b, double c) {
        Column column = columns.get();
        // Without a key there is no way to know that this context is as the last one.
        if(!(context instanceof KeyedContext keyed)) {
            column.mask = 0;
            return column;
        }
        long key = keyed.key();
        if(column.a != a || column.b != b || column.c != c || column.key != key || column.changes != Params.changes) {
            column.mask = 0;
            column.a = a;
            column.b = b;
            column.c = c;
            column.key = key;
            column.changes = Params.changes;
        }
        return column;
    }
    
    public static double put(double value, Column column, int index) {
        column.values[index] = value;
        column.mask |= 1L << index;
        return value;
    }
}
