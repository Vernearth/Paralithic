package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.lang.Graph.Native;
import com.dfsek.paralithic.lang.Graph.Node;
import com.dfsek.paralithic.lang.Graph.Op;
import com.dfsek.paralithic.lang.Graph.Place;

import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


/** What each line of a text costs, by what the graph of it has, and what could be done about it. */
final class Report {
    /** About how many blocks of a column share what does not depend on y, and how often a loop goes around. */
    private static final double COLUMN = 64, ROUNDS = 16;

    private final CompiledExpression.Program program;
    private final Object2DoubleOpenHashMap<Place> costs = new Object2DoubleOpenHashMap<>();
    private final Map<Place, Set<String>> advice = new Object2ObjectOpenHashMap<>();
    private final Set<Node> seen = new ReferenceOpenHashSet<>();
    private double all = 0;

    private Report(CompiledExpression.Program program) {
        this.program = program;
    }

    static List<CompiledExpression.Line> of(CompiledExpression.Program program) {
        Report report = new Report(program);
        report.add(program.result(), 1, false);
        List<CompiledExpression.Line> out = new ObjectArrayList<>();
        report.costs.object2DoubleEntrySet().forEach(entry -> {
            Place place = entry.getKey();
            double share = entry.getDoubleValue() / report.all;
            out.add(new CompiledExpression.Line(place.file(), place.line(), share, share < 0.1 ? List.of() : List.copyOf(report.advice.getOrDefault(place, Set.of()))));
        });
        out.sort((a, b) -> a.share() != b.share() ? Double.compare(b.share(), a.share()) : Integer.compare(a.line(), b.line()));
        return out;
    }

    private void add(Node root, double weight, boolean low) {
        List<Node> stack = new ObjectArrayList<>(List.of(root));
        while(!stack.isEmpty()) {
            Node node = stack.removeLast();
            if(!seen.add(node)) continue;
            stack.addAll(List.of(Codegen.needs(node)));
            double cost = Node.own(node.op, node.data) * weight;
            boolean column = program.inner() >= 0 && (node.args >> Math.min(program.inner(), 63) & 1) == 0 && !node.stateful;
            if(!node.loops.isEmpty()) cost *= Math.pow(ROUNDS, node.loops.size());
            if(column) cost /= COLUMN;
            if(node.data instanceof LowRes grid) add(grid.node, weight / (grid.step * grid.step * (grid.flat ? 1 : grid.up)), true);
            if(cost == 0 || node.place == null) continue;
            all += cost;
            costs.addTo(node.place, cost);
            if(!low && node.op == Op.CALL) advise(node, (Native) node.data);
        }
    }

    private void advise(Node node, Native target) {
        if(target.method().getDeclaringClass() != Lib.class) return;
        String name = target.method().getName();
        boolean noise = name.equals("noise");
        if(!noise && !Set.of("fbm", "ridged", "billow", "erosion").contains(name)) return;
        double octaves = noise ? 1 : node.in[node.in.length - 1].isConst() ? Lib.octaves(node.in[node.in.length - 1].value) : 0, size = Double.POSITIVE_INFINITY;
        if(octaves == 0) return;
        // The size of a hill is one over how fast its places go by.
        for(int axis = 0; axis < (noise ? node.in.length : name.equals("erosion") ? 2 : node.in.length - 1); axis++) for(int arg = 0; arg < program.arguments(); arg++) {
            double speed = speed(node.in[axis], arg);
            if(Double.isNaN(speed)) return;
            if(speed != 0) size = Math.min(size, 1 / Math.abs(speed));
        }
        double smallest = size / Math.pow(2, octaves - 1);
        Set<String> here = advice.computeIfAbsent(node.place, p -> new ObjectLinkedOpenHashSet<>());
        if(!noise && smallest < 2 && size > 2) {
            int enough = Math.max(1, 1 + (int) Math.floor(Math.log(size / 2) / Math.log(2)));
            here.add("The last octaves of this " + name + " are smaller than 2 blocks: " + enough + (enough == 1 ? " octave shows" : " octaves show") + " the same.");
        } else if(smallest >= 24 && smallest < 1e6 && node.cost >= 45) {
            here.add("This " + name + " is smooth, with nothing smaller than " + Math.round(smallest) + " blocks: lowres(..., " + (smallest >= 64 ? 8 : 4) + ") is much faster and looks the same.");
        }
    }

    /** How much it changes for each block when it is only the place, moved and with another size. Not a number for anything else. */
    private static double speed(Node node, int arg) {
        return switch(node.op) {
            case CONST -> 0;
            case ARG -> node.index == arg ? 1 : 0;
            case ADD -> speed(node.in[0], arg) + speed(node.in[1], arg);
            case SUB -> speed(node.in[0], arg) - speed(node.in[1], arg);
            case NEG -> -speed(node.in[0], arg);
            case MUL -> node.in[0].isConst() ? node.in[0].value * speed(node.in[1], arg) : node.in[1].isConst() ? speed(node.in[0], arg) * node.in[1].value : Double.NaN;
            case DIV -> node.in[1].isConst() ? speed(node.in[0], arg) / node.in[1].value : Double.NaN;
            default -> Double.NaN;
        };
    }
}
