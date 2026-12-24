package com.dfsek.paralithic.lang;


/**
 * Hands the objects of an expression (samplers, tables) to its class while that class starts, so they are constants of
 * it: the JVM then writes the code of a sampler into the expression that uses it. A class starts in the thread that asks
 * for it. Public because generated classes use it.
 */
public final class Bridge {
    private static final ThreadLocal<Object[]> WAITING = new ThreadLocal<>();

    private Bridge() {
    }

    static void leave(Object[] objects) {
        WAITING.set(objects);
    }

    public static Object[] take() {
        Object[] objects = WAITING.get();
        WAITING.remove();
        return objects;
    }
}
