package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.tokenizer.ParseError;
import com.dfsek.paralithic.eval.tokenizer.ParseException;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;


/**
 * A file that describes a world in parts: {@code map name = ...}, {@code region name 512 { ... }}, and the sections biome,
 * ground and plants. What is around them (let, fn, include) is for every part after it. Read it with
 * {@link com.dfsek.paralithic.eval.parser.Parser#world} and compile the parts one by one, each with what it can know.
 */
public final class WorldFile {
    /** A let, fn or include outside of the parts. One that uses something a part does not have is only an error where it is used. */
    static final class Shared {
        final Ast.Statement statement;
        volatile boolean worked = false;
        volatile ParseError failure = null;

        Shared(Ast.Statement statement) {
            this.statement = statement;
        }
    }


    /** What the reader finds. */
    record Raw(List<Shared> shared, Pos pos, Ast.Block body) {
    }


    /** One part of the file. */
    public abstract static sealed class Part {
        private final Raw raw;
        private final String name;

        private Part(Raw raw, String name) {
            this.raw = raw;
            this.name = name;
        }

        /** The name of a map or region, or the word that starts a section. */
        public String name() {
            return name;
        }

        public int line() {
            return raw.pos().line();
        }

        /** What its class is called: map_height, ground_caves, region_soft. */
        String label() {
            String kind = getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
            return this instanceof Section section ? section.argument() == null ? name : name + "_" + section.argument() : kind + "_" + name;
        }

        Raw raw() {
            return raw;
        }
    }


    public static final class Map extends Part {
        private final int every;

        Map(Raw raw, String name, int every) {
            super(raw, name);
            this.every = every;
        }

        /** How many blocks there are between the places where it is calculated. */
        public int every() {
            return every;
        }
    }


    public static final class Section extends Part {
        private final String argument;

        Section(Raw raw, String name, String argument) {
            super(raw, name);
            this.argument = argument;
        }

        /** What is written after its name: a number, a word, or null. */
        public String argument() {
            return argument;
        }
    }


    public static final class Region extends Part {
        private final int size, step;

        Region(Raw raw, String name, int size, int step) {
            super(raw, name);
            this.size = size;
            this.step = step;
        }

        /** Blocks to a side. */
        public int size() {
            return size;
        }

        /** Blocks between two cells. */
        public int step() {
            return step;
        }
    }

    /** {@code rivers name 180 from 4 wide 1.5 = height}: water that runs down that height to the sea. */
    public static final class Rivers extends Part {
        private final int cell, from;
        private final double wide, forks, caves;
        private final Map into;

        Rivers(Raw raw, String name, int cell, int from, double wide, double forks, double caves, Raw into) {
            super(raw, name);
            this.cell = cell;
            this.from = from;
            this.wide = wide;
            this.forks = forks;
            this.caves = caves;
            this.into = into == null ? null : new Map(into, name, 1);
        }

        /** The height of water that is already there, where the rivers end, or null when that is only the sea. */
        public Map into() {
            return into;
        }

        /** Blocks between two springs. */
        public int cell() {
            return cell;
        }

        /** How many springs have to come together before there is water to see. */
        public int from() {
            return from;
        }

        /** Half of the width of the water of one spring, in blocks. */
        public double wide() {
            return wide;
        }

        /** How often a part of the water leaves the river and comes back further down, from 0 to 1. */
        public double forks() {
            return forks;
        }

        /** Which part of the rivers begins inside of the mountain behind their spring, from 0 to 1. */
        public double caves() {
            return caves;
        }
    }

    /** {@code sites castle 900 wide 60 steep 12 = height when condition}: places where the land gets ready for something to be built. */
    public static final class Sites extends Part {
        private final int cell, wide, steep;
        private final Map when;

        Sites(Raw raw, String name, int cell, int wide, int steep, Raw when) {
            super(raw, name);
            this.cell = cell;
            this.wide = wide;
            this.steep = steep;
            this.when = when == null ? null : new Map(when, name, 1);
        }

        /** Above 0 where a site can be, or null when it can be everywhere. */
        public Map when() {
            return when;
        }

        /** In each square with this many blocks to a side there is one site, or none. */
        public int cell() {
            return cell;
        }

        /** How many blocks the flat ground has from one side to the other. */
        public int wide() {
            return wide;
        }

        /** The largest difference of height the land may have there before it is made flat. */
        public int steep() {
            return steep;
        }
    }

    private final List<Part> parts;
    private final List<Shared> shared;

    WorldFile(List<Part> parts, List<Shared> shared) {
        this.parts = List.copyOf(parts);
        this.shared = List.copyOf(shared);
    }

    /** In the order they are written. */
    public List<Part> parts() {
        return parts;
    }

    /** After compiling the parts: what is wrong in what they share and no part got to say, because none uses it. */
    public void check() throws ParseException {
        List<ParseError> errors = new ObjectArrayList<>();
        for(Shared one : shared) if(!one.worked && one.failure != null) errors.add(one.failure);
        if(!errors.isEmpty()) throw ParseException.create(errors);
    }
}
