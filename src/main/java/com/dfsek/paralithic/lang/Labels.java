package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;
import com.dfsek.paralithic.lang.Graph.Place;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.Map;


/** What the generated classes and their methods are called, for who looks at them in a profiler. Nothing else depends on it. */
final class Labels {
    static final String PLAIN = "Expression";
    private static final int LONGEST = 60;

    private final String type;
    private final Map<Node, String> names;

    Labels(String type) {
        this(clean(type), new Reference2ObjectOpenHashMap<>());
    }

    private Labels(String type, Map<Node, String> names) {
        this.type = type;
        this.names = names;
    }

    /** The same names, in a class that is only a piece of this one. */
    Labels piece(String what) {
        return new Labels(clean(type + "_" + what), names);
    }

    String type() {
        return type;
    }

    /** The first name stays: another let with the same value is only a copy. */
    void name(Node node, String name) {
        if(node.op != Op.CONST && node.op != Op.ARG && node.op != Op.VAR) names.putIfAbsent(node, name);
    }

    /** The let it is the value of, or else where it is written. */
    String method(Node node, int number) {
        String name = names.get(node);
        if(name != null) return clean(name) + "_" + number;
        Place place = node.place;
        if(place == null) return "part_" + number;
        String file = place.file() == null ? "" : place.file().substring(place.file().lastIndexOf('/') + 1).replaceFirst("[.][^.]*$", "") + "_";
        return clean(file + "line" + place.line()) + "_" + number;
    }

    /** Only what can be in the name of a class. */
    static String clean(String name) {
        StringBuilder out = new StringBuilder();
        for(int i = 0; i < name.length() && out.length() < LONGEST; i++) {
            char c = name.charAt(i);
            out.append(c < 128 && Character.isLetterOrDigit(c) ? c : '_');
        }
        if(out.isEmpty()) return PLAIN;
        return Character.isDigit(out.charAt(0)) ? "_" + out : out.toString();
    }
}
