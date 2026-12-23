package com.dfsek.paralithic.lang;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;


/**
 * Hands the objects of an expression (samplers, tables) to its class while that class starts, so they are constants of
 * it: the JVM then writes the code of a sampler into the expression that uses it. Public because generated classes use it.
 */
public final class Bridge {
    private static final ConcurrentHashMap<Long, Object[]> WAITING = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong();

    private Bridge() {
    }

    static long leave(Object[] objects) {
        long id = NEXT.incrementAndGet();
        WAITING.put(id, objects);
        return id;
    }

    static long reserve() {
        return NEXT.incrementAndGet();
    }

    static void leave(long id, Object[] objects) {
        WAITING.put(id, objects);
    }

    public static Object[] take(long id) {
        return WAITING.remove(id);
    }
}
