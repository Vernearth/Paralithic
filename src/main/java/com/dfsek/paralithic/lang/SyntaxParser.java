package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.parser.Mode;
import com.dfsek.paralithic.eval.tokenizer.ParseError;
import com.dfsek.paralithic.lang.Lexer.Kind;
import com.dfsek.paralithic.lang.Lexer.Token;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;


/**
 * Reads tokens into an {@link Ast}.
 * <pre>
 * program   : statement* expression
 * statement : let NAME = e; | var NAME = e; | NAME = e; (also += -= *= /=) | out NAME = e;
 *           | fn NAME(a, b) = e; | fn NAME(a, b) { ... } | for NAME in a..b [step s] { ... } | while e { ... }
 *           | if e { ... } [else { ... }] | include "path";
 * expression: c ? a : b, then || and &amp;&amp;, comparisons, + -, * / %, ^, -x !x |x|, calls, v.xy, list[i], { block }
 * </pre>
 * The operators keep what they had before: || and &amp;&amp; have the same priority, ^ goes from left to right, and a minus
 * binds tighter than ^. The new words are words only where a statement can start, so a sampler can still be called out.
 */
final class SyntaxParser {
    private final List<Token> tokens;
    private final List<ParseError> errors, warnings;
    private int at = 0;
    /** In a block where a value is an order, and not the result. */
    private boolean placing = false;
    /** Before the { of an if or a loop: there a name and a { are not a block with a mode. */
    private boolean heading = false;

    private SyntaxParser(List<Token> tokens, List<ParseError> errors, List<ParseError> warnings) {
        this.tokens = tokens;
        this.errors = errors;
        this.warnings = warnings;
    }

    /** @param library a file of functions: there does not have to be a value at the end */
    static Ast.Block read(String source, boolean library, List<ParseError> errors, List<ParseError> warnings) {
        List<Token> tokens = Lexer.read(source, errors);
        SyntaxParser parser = new SyntaxParser(tokens, errors, warnings);
        try {
            Ast.Block program = parser.block("", library);
            if(parser.now().kind() != Kind.END) {
                throw parser.fail(parser.now(), "Unexpected " + parser.now().shown() + ". Expected an operator or the end of the expression");
            }
            return program;
        } catch(Stop stop) {
            return new Ast.Block(new Pos(1, 1, 0), List.of(), new Ast.Num(new Pos(1, 1, 0), Double.NaN));
        }
    }

    // ------------------------------------------------------------------ files with parts

    static WorldFile world(String source, List<ParseError> errors, List<ParseError> warnings) {
        SyntaxParser parser = new SyntaxParser(Lexer.read(source, errors), errors, warnings);
        List<WorldFile.Part> parts = new ObjectArrayList<>();
        List<WorldFile.Shared> shared = new ObjectArrayList<>();
        try {
            while(true) {
                while(parser.accept(";")) {
                }
                if(parser.now().kind() == Kind.END) break;
                WorldFile.Part part = parser.part(shared);
                if(part != null) {
                    for(WorldFile.Part other : parts) {
                        if(!(part instanceof WorldFile.Section) && !(other instanceof WorldFile.Section) && other.name().equals(part.name())) {
                            throw parser.fail(part.raw().pos(), "'" + part.name() + "' is written twice");
                        }
                    }
                    parts.add(part);
                    continue;
                }
                Token first = parser.now();
                Ast.Statement statement = parser.statement();
                if(!(statement instanceof Ast.Let let && !let.mutable()) && !(statement instanceof Ast.Param) && !(statement instanceof Ast.Fn) && !(statement instanceof Ast.Include)) {
                    throw parser.fail(first.pos(), "Outside of the parts there can be map, region, rivers, sites, biome, ground, plants, let, param, fn and include, and this is " + first.shown());
                }
                shared.add(new WorldFile.Shared(statement));
            }
        } catch(Stop stop) {
            // already in the errors
        }
        return new WorldFile(parts, shared);
    }

    /** Null when no part starts here. */
    private WorldFile.Part part(List<WorldFile.Shared> shared) {
        Token first = now(), second = ahead(1), third = ahead(2);
        if(first.kind() != Kind.NAME) return null;
        Pos pos = first.pos();
        List<WorldFile.Shared> before = List.copyOf(shared);
        switch(first.text()) {
            case "map" -> {
                if(second.kind() != Kind.NAME) return null;
                take();
                String name = place(take());
                int every = 1;
                if(now().word("every")) {
                    take();
                    every = whole("how many blocks, as map " + name + " every 8 = ...");
                    if(every < 1 || every > 256) throw fail(tokens.get(at - 1), "A map is calculated every 1 to 256 blocks");
                }
                expect("=", "after map " + name);
                Ast value = expression();
                semicolon("after the value of " + name);
                return new WorldFile.Map(new WorldFile.Raw(before, pos, new Ast.Block(pos, List.of(), value)), name, every);
            }
            case "sites" -> {
                if(second.kind() != Kind.NAME) return null;
                take();
                String name = place(take());
                Token number = now();
                int cell = whole("the blocks between two sites, as sites " + name + " 900 wide 60 = height"), steep = 12;
                if(cell < 64 || cell > 8192) throw fail(number, "There are 64 to 8192 blocks between two sites");
                if(!now().word("wide")) throw fail(now(), "Here goes how many blocks the flat ground has from side to side, as wide 60");
                take();
                Token side = now();
                int wide = whole("how many blocks the flat ground has from side to side, as wide 60");
                if(wide < 4 || wide > 256) throw fail(side, "The flat ground is 4 to 256 blocks wide");
                if(wide * 2 > cell) throw fail(side, "With " + cell + " blocks between two sites, each one is at most " + cell / 2 + " wide");
                if(now().word("steep")) {
                    take();
                    steep = whole("the largest difference of height the land may have there, as steep 12");
                }
                expect("=", "after sites " + name);
                Ast value = expression();
                WorldFile.Raw when = null;
                if(now().word("when")) {
                    Pos where = take().pos();
                    Ast condition = new Ast.If(where, expression(), new Ast.Num(where, 1), new Ast.Num(where, 0));
                    when = new WorldFile.Raw(before, where, new Ast.Block(where, List.of(), condition));
                }
                semicolon("after the value of " + name);
                return new WorldFile.Sites(new WorldFile.Raw(before, pos, new Ast.Block(pos, List.of(), value)), name, cell, wide, steep, when);
            }
            case "rivers" -> {
                if(second.kind() != Kind.NAME) return null;
                take();
                String name = place(take());
                Token number = now();
                int cell = whole("the blocks between two springs, as rivers " + name + " 180 = height"), from = 4;
                if(cell < 32 || cell > 1024) throw fail(number, "There are 32 to 1024 blocks between two springs");
                double wide = 1.5, forks = 0.3, caves = 0;
                if(now().word("from")) {
                    take();
                    from = whole("how many springs make a river, as from 4");
                    if(from < 1) throw fail(tokens.get(at - 1), "A river is made of 1 spring or more");
                }
                if(now().word("wide")) {
                    take();
                    Token half = now();
                    if(half.kind() != Kind.NUMBER) throw fail(half, "Here goes a number, as wide 1.5");
                    wide = Double.parseDouble(take().text());
                    if(!(wide > 0) || wide > 16) throw fail(half, "wide goes from above 0 to 16");
                }
                if(now().word("forks")) {
                    take();
                    Token often = now();
                    if(often.kind() != Kind.NUMBER) throw fail(often, "Here goes a number, as forks 0.3");
                    forks = Double.parseDouble(take().text());
                    if(!(forks >= 0) || forks > 1) throw fail(often, "forks goes from 0 to 1");
                }
                if(now().word("caves")) {
                    take();
                    Token often = now();
                    if(often.kind() != Kind.NUMBER) throw fail(often, "Here goes a number, as caves 0.5");
                    caves = Double.parseDouble(take().text());
                    if(!(caves >= 0) || caves > 1) throw fail(often, "caves goes from 0 to 1");
                }
                expect("=", "after rivers " + name);
                Ast value = expression();
                WorldFile.Raw into = null;
                if(now().word("into")) {
                    Pos water = take().pos();
                    into = new WorldFile.Raw(before, water, new Ast.Block(water, List.of(), expression()));
                }
                semicolon("after the value of " + name);
                return new WorldFile.Rivers(new WorldFile.Raw(before, pos, new Ast.Block(pos, List.of(), value)), name, cell, from, wide, forks, caves, into);
            }
            case "region" -> {
                if(second.kind() != Kind.NAME) return null;
                take();
                String name = place(take());
                Token number = now();
                int size = whole("the size in blocks, as region " + name + " 512 { ... }"), step = 4;
                if(now().word("step")) {
                    take();
                    step = whole("the blocks between two cells, as step 4");
                }
                if(step < 1 || size % step != 0) throw fail(number, "The step of a region is a number that divides its size");
                if(size % 16 != 0) throw fail(number, "The size of a region is a multiple of 16");
                if(size < 64 || size > 2048) throw fail(number, "The size of a region goes from 64 to 2048");
                expect("{", "after the size of the region");
                List<Ast.Statement> steps = steps();
                if(now().is("}")) throw fail(now(), "There is no value at the end: write the result of the region last");
                Ast value = expression();
                semicolon("after the value of " + name);
                expect("}", "at the end of the region");
                return new WorldFile.Region(new WorldFile.Raw(before, pos, new Ast.Block(pos, steps, value)), name, size, step);
            }
            case "biome", "ground", "plants" -> {
                String argument = null;
                boolean word = !first.text().equals("biome") && third.is("{") && (second.kind() == Kind.NAME || second.kind() == Kind.NUMBER);
                if(!word && !second.is("{")) return null;
                take();
                if(word) argument = take().text();
                placing = first.text().equals("plants");
                Ast.Block body = braces("", placing);
                placing = false;
                return new WorldFile.Section(new WorldFile.Raw(before, pos, body), first.text(), argument);
            }
            default -> {
                return null;
            }
        }
    }

    private String place(Token name) {
        if(List.of("x", "y", "z").contains(name.text())) throw fail(name, "'" + name.text() + "' is the place: give it another name");
        return name.text();
    }

    private int whole(String what) {
        Token token = now();
        if(token.kind() != Kind.NUMBER || token.value() != Math.rint(token.value()) || Math.abs(token.value()) > 1e6) {
            throw fail(token, "Expected " + what + ", found " + token.shown());
        }
        take();
        return (int) token.value();
    }

    /** The steps of a region, up to its value or the end. */
    private List<Ast.Statement> steps() {
        List<Ast.Statement> steps = new ObjectArrayList<>();
        while(true) {
            while(accept(";")) {
            }
            Token first = now(), second = ahead(1);
            Pos pos = first.pos();
            if(first.word("grid") && second.kind() == Kind.NAME && ahead(2).is("=")) {
                take();
                String name = place(take());
                take();
                Ast value = expression();
                semicolon("after the value of " + name);
                steps.add(new Ast.Grid(pos, name, value));
            } else if(first.word("repeat") && blockFollows()) {
                take();
                Ast times = heading();
                expect("{", "after how many times to repeat");
                List<Ast.Statement> body = steps();
                expect("}", "at the end of the repeat. Inside there are only steps, as h = ...");
                steps.add(new Ast.Repeat(pos, times, body));
            } else if(first.kind() == Kind.NAME && second.is("=")) {
                String name = take().text();
                take();
                Ast value = expression();
                semicolon("after the new value of " + name);
                steps.add(new Ast.Assign(pos, name, value));
            } else if((first.word("let") || first.word("var")) && second.kind() == Kind.NAME) {
                throw fail(first, "Between the steps of a region there are only grids: write grid " + second.text() + " = ..., or put the let before the region");
            } else return steps;
        }
    }

    private Stop fail(Pos pos, String message) {
        errors.add(ParseError.error(pos, message));
        throw new Stop();
    }

    // ------------------------------------------------------------------ tokens

    private static final class Stop extends RuntimeException {
        private Stop() {
            super(null, null, false, false);
        }
    }

    private Token now() {
        return tokens.get(at);
    }

    private Token ahead(int n) {
        return tokens.get(Math.min(at + n, tokens.size() - 1));
    }

    private Token take() {
        Token token = now();
        if(at < tokens.size() - 1) at++;
        return token;
    }

    private boolean accept(String symbol) {
        if(!now().is(symbol)) return false;
        take();
        return true;
    }

    /** One error stops the reading: what comes after a syntax error is only noise. */
    private Stop fail(Token token, String message) {
        errors.add(ParseError.error(token.pos(), message));
        throw new Stop();
    }

    private Token expect(String symbol, String after) {
        if(now().is(symbol)) return take();
        throw fail(now(), "Expected '" + symbol + "' " + after + ", found " + now().shown());
    }

    private String name(String what) {
        if(now().kind() == Kind.NAME) return take().text();
        throw fail(now(), "Expected " + what + ", found " + now().shown());
    }

    // ------------------------------------------------------------------ statements

    private Ast.Block braces(String after, boolean maybeEmpty) {
        expect("{", after);
        Ast.Block block = block("}", maybeEmpty);
        expect("}", "at the end of the block");
        return block;
    }

    private boolean ends(String end) {
        return now().kind() == Kind.END || !end.isEmpty() && now().is(end);
    }

    private Ast.Block block(String end, boolean maybeEmpty) {
        Pos pos = now().pos();
        List<Ast.Statement> statements = new ObjectArrayList<>();
        while(true) {
            while(accept(";")) {
            }
            if(ends(end)) {
                if(!maybeEmpty) throw fail(now(), statements.isEmpty() ? "Expected an expression, found " + now().shown()
                                                                       : "There is no value at the end: write the result last");
                return new Ast.Block(pos, statements, null);
            }
            Ast.Statement statement = statement();
            if(statement != null) {
                statements.add(statement);
                continue;
            }
            Ast result = expression();
            if(placing) {
                statements.add(new Ast.Place(result.pos(), result));
                semicolon("after an order");
                continue;
            }
            // A value with ; after it is the result only when nothing follows.
            if(accept(";") && !ends(end)) throw fail(now(), "The expression before ';' does nothing. Give it a name: let name = ...;");
            return new Ast.Block(pos, statements, result);
        }
    }

    private void semicolon(String after) {
        // Not needed before a } or at the end, nor at the end of a line when what follows does not go on with it.
        if(now().is("}") || now().kind() == Kind.END || !now().is(";") && now().pos().line() > tokens.get(at - 1).pos().line()) return;
        expect(";", after);
    }

    /** Null when an expression starts here. */
    private Ast.Statement statement() {
        Token first = now();
        if(first.kind() != Kind.NAME) return null;
        Token second = ahead(1), third = ahead(2);
        Pos pos = first.pos();
        switch(first.text()) {
            case "let", "var" -> {
                if(second.kind() != Kind.NAME) return null;
                if(third.is(":=")) return null; // let a := 1 in ... is an expression
                if(!third.is("=")) throw fail(third, "Expected '=' after " + first.text() + " " + second.text() + ", found " + third.shown());
                take();
                String name = take().text();
                take();
                Ast value = expression();
                semicolon("after the value of " + name);
                return new Ast.Let(pos, name, value, first.text().equals("var"));
            }
            case "param" -> {
                if(second.kind() != Kind.NAME || !third.is("=")) return null;
                take();
                String name = place(take());
                take();
                Ast value = expression(), low = null, high = null;
                if(now().word("in")) {
                    take();
                    low = expression();
                    expect("..", "between the least and the most " + name + " can be");
                    high = expression();
                }
                semicolon("after the value of " + name);
                return new Ast.Param(pos, name, value, low, high);
            }
            case "out" -> {
                if(second.kind() != Kind.NAME || !third.is("=")) return null;
                take();
                String name = take().text();
                take();
                Ast value = expression();
                semicolon("after the value of " + name);
                return new Ast.Out(pos, name, value);
            }
            case "fn" -> {
                if(second.kind() != Kind.NAME || !third.is("(")) return null;
                take();
                String name = take().text();
                take();
                List<String> parameters = new ObjectArrayList<>();
                while(!now().is(")")) {
                    if(!parameters.isEmpty()) expect(",", "between the parameters of " + name);
                    parameters.add(name("the name of a parameter"));
                }
                take();
                Ast body;
                if(now().is("{")) {
                    boolean before = placing;
                    placing = false;
                    body = braces("", false);
                    placing = before;
                } else {
                    expect("=", "or '{' after " + name + "(...)");
                    body = expression();
                    semicolon("after the function " + name);
                }
                return new Ast.Fn(pos, name, parameters, body);
            }
            case "for" -> {
                if(second.kind() != Kind.NAME || !third.word("in")) return null;
                take();
                String name = take().text();
                take();
                Ast from = heading();
                expect("..", "in for " + name + " in a..b");
                Ast to = heading();
                Ast step = null;
                if(now().word("step")) {
                    take();
                    step = heading();
                }
                return new Ast.For(pos, name, from, to, step, braces("after the range of the for", true));
            }
            case "while" -> {
                if(!blockFollows()) return null;
                take();
                Ast condition = heading();
                return new Ast.While(pos, condition, braces("after the condition of the while", true));
            }
            case "if" -> {
                if(!isIfBlock()) return null;
                int start = at;
                Ast.IfStatement statement = ifStatement();
                // With a value in it, it is an expression: let that one read it again.
                if(hasValue(statement)) {
                    at = start;
                    return null;
                }
                return statement;
            }
            case "include" -> {
                if(second.kind() != Kind.TEXT) return null;
                take();
                String path = take().text();
                semicolon("after include");
                return new Ast.Include(pos, path);
            }
            default -> {
                if(second.is("=") && endsInSemicolon()) {
                    take();
                    take();
                    Ast value = expression();
                    semicolon("after the new value of " + first.text());
                    return new Ast.Assign(pos, first.text(), value);
                }
                if(second.is("+=") || second.is("-=") || second.is("*=") || second.is("/=")) {
                    take();
                    String op = take().text().substring(0, 1);
                    Ast value = expression();
                    semicolon("after the new value of " + first.text());
                    return new Ast.Assign(pos, first.text(), new Ast.Binary(second.pos(), op, new Ast.Name(pos, first.text()), value));
                }
                return null;
            }
        }
    }

    /** a = 3; changes a, but a = 3 at the end asks whether they are equal, as it always did. */
    private boolean endsInSemicolon() {
        int depth = 0;
        for(int i = at; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if(token.is("(") || token.is("[") || token.is("{")) depth++;
            else if(token.is(")") || token.is("]") || token.is("}")) {
                if(--depth < 0) return false;
            } else if(token.is(";") && depth == 0) return true;
        }
        return false;
    }

    /** if(a, b, c) is the function; if a { } and if(a) { } are the block. */
    private boolean isIfBlock() {
        if(!ahead(1).is("(")) return true;
        int depth = 0;
        for(int i = at + 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if(token.is("(") || token.is("[") || token.is("{")) depth++;
            else if(token.is(")") || token.is("]") || token.is("}")) {
                if(--depth == 0) return true;
            } else if(token.is(",") && depth == 1) return false;
        }
        return true;
    }

    /** Whether a { comes after the condition that starts here, before anything ends it. */
    private boolean blockFollows() {
        int depth = 0;
        for(int i = at + 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if(token.is("{") && depth == 0) return i > at + 1;
            if(token.is("(") || token.is("[")) depth++;
            else if(token.is(")") || token.is("]")) {
                if(--depth < 0) return false;
            } else if((token.is(";") || token.is(",")) && depth == 0) return false;
        }
        return false;
    }

    private static boolean hasValue(Ast.IfStatement statement) {
        if(statement.then().result() != null) return true;
        Ast.Block otherwise = statement.otherwise();
        if(otherwise == null) return false;
        if(otherwise.result() != null) return true;
        return otherwise.statements().size() == 1 && otherwise.statements().get(0) instanceof Ast.IfStatement next && hasValue(next);
    }

    private Ast.IfStatement ifStatement() {
        Pos pos = take().pos();
        Ast condition = heading();
        Ast.Block then = braces("after the condition of the if", true);
        Ast.Block otherwise = null;
        if(now().word("else")) {
            take();
            if(now().word("if")) {
                Ast.IfStatement next = ifStatement();
                otherwise = new Ast.Block(next.pos(), List.of(next), null);
            } else otherwise = braces("after else", true);
        }
        return new Ast.IfStatement(pos, condition, then, otherwise);
    }

    private Ast ifValue() {
        Pos pos = take().pos();
        Ast condition = heading();
        Ast.Block then = braces("after the condition of the if", false);
        if(!now().word("else")) throw fail(now(), "This if gives a value, so it needs an else");
        take();
        return new Ast.If(pos, condition, then, now().word("if") ? ifValue() : braces("after else", false));
    }

    // ------------------------------------------------------------------ expressions

    private Ast heading() {
        heading = true;
        Ast value = expression();
        heading = false;
        return value;
    }

    private Ast expression() {
        if(!placing) return choice();
        placing = false; // the blocks in it give a value
        Ast value = choice();
        placing = true;
        return value;
    }

    private Ast choice() {
        Ast value = binary(0);
        if(now().is("?")) {
            Pos pos = take().pos();
            Ast then = expression();
            expect(":", "between the two values of ? :");
            return new Ast.If(pos, value, then, expression());
        }
        return value;
    }

    private static final String[][] LEVELS = {
        { "&&", "||" }, { "<", "<=", "=", "==", ">=", ">", "!=" }, { "+", "-" }, { "*", "/", "%" }, { "^", "**" }
    };

    private Ast binary(int level) {
        if(level == LEVELS.length) return unary();
        Ast left = binary(level + 1);
        while(true) {
            Token token = now();
            String op = null;
            if(token.kind() == Kind.SYMBOL) for(String candidate : LEVELS[level]) if(token.text().equals(candidate)) op = candidate;
            if(op != null) {
                take();
                left = new Ast.Binary(token.pos(), op.equals("==") ? "=" : op.equals("**") ? "^" : op, left, binary(level + 1));
            } else if(level == 2 && token.kind() == Kind.NUMBER && token.text().startsWith("-")) {
                // x-2: the tokens are x and -2.
                if(ahead(1).is("^") || ahead(1).is("**")) {
                    warnings.add(ParseError.warning(token.pos(), "'" + token.text() + "^' takes the power of the negative number, as (" + token.text() +
                                                                 ")^. Write a space after the minus to subtract the power"));
                }
                left = new Ast.Binary(token.pos(), "+", left, binary(level + 1));
            } else return left;
        }
    }

    private Ast unary() {
        Token token = now();
        if(token.is("-") || token.is("!")) {
            take();
            return new Ast.Unary(token.pos(), token.text(), unary());
        }
        if(token.is("+")) {
            take();
            return unary();
        }
        return postfix(atom());
    }

    private Ast postfix(Ast value) {
        while(true) {
            Token token = now();
            if(token.is(".") && ahead(1).kind() == Kind.NAME) {
                take();
                value = new Ast.Field(token.pos(), value, take().text());
            } else if(token.is("[")) {
                take();
                Ast index = expression();
                if(accept(",")) {
                    Ast dz = expression();
                    expect("]", "after the two distances");
                    value = new Ast.Offset(token.pos(), value, index, dz);
                    continue;
                }
                expect("]", "after the index");
                value = new Ast.Index(token.pos(), value, index);
            } else return value;
        }
    }

    private Ast atom() {
        boolean before = heading;
        heading = false;
        Ast value = atom(before);
        heading = before;
        return value;
    }

    private Ast atom(boolean heading) {
        Token token = now();
        if(token.is("(")) {
            take();
            Ast value = expression();
            expect(")", "to close the '(' of line " + token.pos().line() + ", column " + token.pos().column());
            return value;
        }
        if(token.is("|")) {
            take();
            Ast value = expression();
            expect("|", "to close the '|' of line " + token.pos().line() + ", column " + token.pos().column());
            return new Ast.Unary(token.pos(), "|", value);
        }
        if(token.is("{")) return braces("", false);
        if(token.is("[")) return items();
        if(token.kind() == Kind.NUMBER) {
            take();
            return new Ast.Num(token.pos(), suffixed(token.value()));
        }
        if(token.kind() == Kind.NAME) {
            if(token.text().equals("let") && ahead(1).kind() == Kind.NAME && ahead(2).is(":=")) return letIn();
            if(token.text().equals("if") && isIfBlock()) return ifValue();
            take();
            if(!heading && now().is("{")) for(Mode mode : Mode.values()) {
                if(token.text().equals(mode.name().toLowerCase(java.util.Locale.ROOT))) return new Ast.InMode(token.pos(), mode, braces("", false));
            }
            if(!now().is("(")) return new Ast.Name(token.pos(), token.text());
            take();
            List<Ast> args = new ObjectArrayList<>();
            while(!now().is(")")) {
                if(!args.isEmpty()) expect(",", "or ')' in the call of " + token.text());
                args.add(expression());
            }
            take();
            return new Ast.Call(token.pos(), token.text(), args);
        }
        if(token.kind() == Kind.TEXT) {
            take();
            return new Ast.Text(token.pos(), token.text());
        }
        throw fail(token, "Expected an expression, found " + token.shown());
    }

    /** 2k, 5m: divided or multiplied exactly as before, so the last digit is the same. */
    private double suffixed(double value) {
        if(now().kind() != Kind.NAME || now().pos().line() > tokens.get(at - 1).pos().line()) return value;
        double result;
        switch(now().text()) {
            case "n" -> result = value / 1000000000.0d;
            case "u" -> result = value / 1000000.0d;
            case "m" -> result = value / 1000.0d;
            case "K", "k" -> result = value * 1000.0d;
            case "M" -> result = value * 1000000.0d;
            case "G" -> result = value * 1000000000.0d;
            // After a number these belong to what is around it: for i in 0..4 step 2.
            case "step", "in", "else" -> {
                return value;
            }
            default -> throw fail(now(), "Unexpected " + now().shown() + " after a number. To multiply, write *. The suffixes are n, u, m, k, M and G");
        }
        take();
        return result;
    }

    /** The form it had before: let a := 1, b := a + 1 in a * b. Each name sees the ones before it. */
    private Ast letIn() {
        Pos pos = take().pos();
        List<Ast.Statement> statements = new ObjectArrayList<>();
        while(true) {
            Pos start = now().pos();
            String name = name("a name");
            expect(":=", "after " + name);
            for(Ast.Statement other : statements) {
                if(((Ast.Let) other).name().equals(name)) errors.add(ParseError.error(start, "'" + name + "' already has a value in this let"));
            }
            statements.add(new Ast.Let(start, name, expression(), false));
            if(accept(",") && !now().word("in")) continue;
            break;
        }
        if(!now().word("in")) throw fail(now(), "Expected ',' or 'in', found " + now().shown());
        take();
        return new Ast.Block(pos, statements, expression());
    }

    private Ast items() {
        Pos pos = take().pos();
        List<Ast> keys = new ObjectArrayList<>(), values = new ObjectArrayList<>();
        while(!now().is("]")) {
            if(!values.isEmpty()) {
                expect(",", "or ']' in the list");
                if(now().is("]")) break;
            }
            // Not expression(): its ? : would take the colon.
            Ast first = binary(0);
            if(accept(":")) {
                if(keys.size() != values.size()) throw fail(now(), "Every item of this list needs a key, as [0: 10, 1: 20]");
                keys.add(first);
                values.add(expression());
            } else {
                if(!keys.isEmpty()) throw fail(now(), "Every item of this list needs a key, as [0: 10, 1: 20]");
                values.add(first);
            }
        }
        take();
        return new Ast.Items(pos, keys.isEmpty() ? null : keys, values);
    }
}
