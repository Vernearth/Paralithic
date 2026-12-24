package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.functions.dynamic.Context;
import com.dfsek.paralithic.functions.dynamic.DynamicFunction;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.*;


/**
 * The calculation of a region: grids that are filled and changed whole, one after the other. It is made with a margin as wide
 * as everything it looks at, so two regions side by side get the same numbers where they meet.
 */
public final class RegionProgram {
    /** The cell of a grid at some distance. */
    record Read(int grid, int dx, int dz) {
    }


    /**
     * One grid calculated from the others.
     *
     * @param rounds   above 0, the value is a height and what is kept is what is left after water ran over it that many times
     * @param strength how much each one takes
     * @param nearest when it is above 0, what is kept is not the value: it is the distance to the nearest cell where it is not 0, up to this
     */
    record Pass(int target, CompiledExpression value, List<Read> reads, double nearest, int rounds, double strength) {
        int reach(int step) {
            int reach = 0;
            for(Read read : reads) reach = Math.max(reach, Math.max(Math.abs(read.dx), Math.abs(read.dz)));
            return reach + (int) Math.ceil(nearest / step) + rounds * 2;
        }
    }

    private final int size, step, grids, reach;
    private final List<Pass> passes;
    private final List<String> warnings;

    /** The last pass is the value of the region. */
    RegionProgram(int size, int step, int grids, List<Pass> passes, List<String> warnings) {
        this.size = size;
        this.step = step;
        this.grids = grids;
        this.passes = passes;
        this.warnings = warnings;
        long reach = 0;
        for(Pass pass : passes) reach += pass.reach(step);
        this.reach = (int) Math.min(reach, 1 << 20);
    }

    /** Cells to a side in what {@link #run} gives: the last one is the first of the next region. */
    public int side() {
        return size / step + 1;
    }

    /** How many cells away it looks, with everything added. */
    public int reach() {
        return reach;
    }

    public List<String> warnings() {
        return warnings;
    }

    public Set<DynamicFunction> dynamics() {
        Set<DynamicFunction> out = new ReferenceOpenHashSet<>();
        passes.forEach(pass -> out.addAll(pass.value.dynamics()));
        return out;
    }

    /** @return the value of every cell, z changing first, from the corner with the smallest x and z */
    public double[] run(Context context, double x0, double z0) {
        int side = side(), wide = side + reach * 2;
        double[][] grid = new double[grids][];
        double[] last = null;
        for(Pass pass : passes) {
            double[] out = new double[wide * wide];
            int reads = pass.reads.size();
            double[] args = new double[2 + reads];
            for(int i = 0; i < wide; i++) {
                args[0] = x0 + (i - reach) * (double) step;
                for(int j = 0; j < wide; j++) {
                    args[1] = z0 + (j - reach) * (double) step;
                    for(int r = 0; r < reads; r++) {
                        Read read = pass.reads.get(r);
                        // What is outside is wrong and stays outside: the margin is as wide as all the reads together.
                        int a = Math.max(0, Math.min(wide - 1, i + read.dx)), b = Math.max(0, Math.min(wide - 1, j + read.dz));
                        args[2 + r] = grid[read.grid][a * wide + b];
                    }
                    out[i * wide + j] = pass.value.evaluate(context, args);
                }
            }
            if(pass.nearest > 0) out = distances(out, wide, pass.nearest);
            if(pass.rounds > 0) out = eroded(out, wide, pass.rounds, pass.strength);
            grid[pass.target] = last = out;
        }
        double[] result = new double[side * side];
        for(int i = 0; i < side; i++) System.arraycopy(last, (i + reach) * wide + reach, result, i * side, side);
        return result;
    }

    /**
     * Water runs from every cell to the lowest one around it, takes ground with it where there is much of it and it is steep, and leaves
     * it where the land gets flat. A round only looks two cells away, so regions side by side agree.
     */
    private double[] eroded(double[] height, int wide, int rounds, double strength) {
        int cells = wide * wide;
        int[] around = { -wide, -1, 1, wide, -wide - 1, -wide + 1, wide - 1, wide + 1 }, down = new int[cells];
        double[] water = new double[cells], next = new double[cells], cut = new double[cells], slope = new double[cells], left = new double[cells];
        java.util.Arrays.fill(water, 1);
        for(int round = 0; round < rounds; round++) {
            for(int i = 1; i < wide - 1; i++) for(int at = i * wide + 1, end = i * wide + wide - 1; at < end; at++) {
                double here = height[at], best = 0;
                int lowest = -1;
                for(int k = 0; k < 8; k++) {
                    double fall = (here - height[at + around[k]]) / (k < 4 ? step : step * Math.sqrt(2));
                    if(fall > best) {
                        best = fall;
                        lowest = at + around[k];
                    }
                }
                down[at] = lowest;
                slope[at] = best;
                cut[at] = lowest < 0 ? 0 : Math.min((here - height[lowest]) * 0.3, 0.05 * strength * Math.sqrt(water[at]) * best);
            }
            java.util.Arrays.fill(next, 1);
            for(int i = 1; i < wide - 1; i++) for(int at = i * wide + 1, end = i * wide + wide - 1; at < end; at++) {
                double comes = 0, brought = 0;
                for(int offset : around) {
                    int from = at + offset;
                    if(down[from] == at && cut[from] >= 0 && slope[from] > 0) {
                        comes += water[from];
                        brought += cut[from];
                    }
                }
                next[at] = 1 + comes;
                left[at] = brought * 0.5 * Math.exp(-slope[at] / 0.15) - cut[at];
            }
            for(int at = 0; at < cells; at++) height[at] += left[at];
            double[] old = water;
            water = next;
            next = old;
        }
        return height;
    }

    private double[] distances(double[] hits, int wide, double most) {
        int cells = (int) Math.ceil(most / step);
        // First along z, then across x with what is known of every line.
        int[] line = new int[wide * wide];
        for(int i = 0; i < wide; i++) {
            int since = cells + 1;
            for(int j = 0; j < wide; j++) line[i * wide + j] = since = hits[i * wide + j] != 0 ? 0 : Math.min(cells + 1, since + 1);
            since = cells + 1;
            for(int j = wide - 1; j >= 0; j--) {
                since = hits[i * wide + j] != 0 ? 0 : Math.min(cells + 1, since + 1);
                line[i * wide + j] = Math.min(line[i * wide + j], since);
            }
        }
        double[] out = new double[wide * wide];
        for(int i = 0; i < wide; i++) {
            for(int j = 0; j < wide; j++) {
                long best = Long.MAX_VALUE;
                for(int d = 0; d <= cells && (long) d * d < best; d++) {
                    for(int side = -1; side <= 1; side += 2) {
                        int at = i + d * side;
                        if(at < 0 || at >= wide) continue;
                        long along = line[at * wide + j];
                        if(along <= cells) best = Math.min(best, (long) d * d + along * along);
                    }
                }
                out[i * wide + j] = best == Long.MAX_VALUE ? most : Math.min(most, Math.sqrt(best) * step);
            }
        }
        return out;
    }
}
