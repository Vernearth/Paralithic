package com.dfsek.paralithic;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;


/** Paralithic 0.8.1 as it was published, in a class loader of its own: what this fork has to agree with. */
final class Legacy {
    private final Class<?> parser, scope;
    private final Object options;
    private final Object f2;
    
    Legacy(List<Path> jars) throws Exception {
        URL[] urls = new URL[jars.size()];
        for(int i = 0; i < urls.length; i++) urls[i] = jars.get(i).toUri().toURL();
        ClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());
        parser = loader.loadClass("com.dfsek.paralithic.eval.parser.Parser");
        scope = loader.loadClass("com.dfsek.paralithic.eval.parser.Scope");
        options = loader.loadClass("com.dfsek.paralithic.eval.parser.Parser$ParseOptions").getConstructor(boolean.class).newInstance(true);
        Class<?> dynamic = loader.loadClass("com.dfsek.paralithic.functions.dynamic.DynamicFunction");
        Class<?> stateful = loader.loadClass("com.dfsek.paralithic.node.Statefulness");
        f2 = Proxy.newProxyInstance(loader, new Class<?>[]{ dynamic }, (proxy, method, args) -> switch(method.getName()) {
            case "getArgNumber" -> 2;
            case "statefulness" -> stateful.getField("CONTEXTUAL").get(null);
            case "eval" -> {
                double[] in = (double[]) args[args.length - 1];
                yield noise(in[0], in[1]);
            }
            default -> null;
        });
    }
    
    /** Something that is not cheap to guess, for both sides. */
    static double noise(double a, double b) {
        return Math.sin(a * 12.9898 + b * 78.233) * 0.75 + a * 0.001;
    }
    
    /** @return null when it does not take the expression */
    Eval parse(String text) throws Exception {
        Object p = parser.getConstructor(options.getClass()).newInstance(options), s = scope.getConstructor().newInstance();
        for(String name : List.of("x", "y", "z")) scope.getMethod("addInvocationVariable", String.class).invoke(s, name);
        scope.getMethod("create", String.class, double.class).invoke(s, "c", 2.5);
        for(Method method : parser.getMethods()) if(method.getName().equals("registerFunction")) method.invoke(p, "f", f2);
        Object expression;
        try {
            expression = parser.getMethod("parse", String.class, scope).invoke(p, text, s);
        } catch(java.lang.reflect.InvocationTargetException e) {
            return null;
        }
        Method evaluate = null;
        for(Method method : parser.getClassLoader().loadClass("com.dfsek.paralithic.Expression").getMethods()) {
            if(method.getName().equals("evaluate") && method.getParameterCount() == 2) evaluate = method;
        }
        Method found = evaluate;
        return args -> (double) found.invoke(expression, null, args);
    }
    
    interface Eval {
        double at(double... args) throws Exception;
    }
}
