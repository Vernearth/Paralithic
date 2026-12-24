package com.dfsek.paralithic.lang;

import com.dfsek.paralithic.eval.tokenizer.ParseError;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;


/**
 * Splits an expression into tokens. Everything the old tokenizer accepted reads the same, the signed numbers included:
 * {@code x-2} is {@code x} and the number {@code -2}.
 */
final class Lexer {
    /** Longest first. */
    private static final String[] SYMBOLS = {
        "&&", "||", "**", "<=", ">=", "!=", "==", ":=", "+=", "-=", "*=", "/=", "..", "->",
        "+", "-", "*", "/", "%", "^", "<", ">", "=", "!", "?", ":", ";", ",", ".", "(", ")", "[", "]", "{", "}", "|"
    };

    private final String text;
    private final List<ParseError> errors;
    private final List<Token> tokens = new ObjectArrayList<>();
    private int at = 0, line = 1, lineStart = 0;

    private Lexer(String text, List<ParseError> errors) {
        this.text = text;
        this.errors = errors;
    }

    static List<Token> read(String text, List<ParseError> errors) {
        return new Lexer(text, errors).run();
    }

    private char peek(int ahead) {
        return at + ahead < text.length() ? text.charAt(at + ahead) : '\0';
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private Pos here() {
        return new Pos(line, at - lineStart + 1, at);
    }

    private List<Token> run() {
        while(true) {
            skip();
            Pos pos = here();
            if(at >= text.length()) {
                tokens.add(new Token(Kind.END, "", 0, pos));
                return tokens;
            }
            char c = peek(0);
            if(digit(c) || c == '.' && digit(peek(1)) || c == '-' && (digit(peek(1)) || peek(1) == '.' && digit(peek(2)))) {
                number(pos);
            } else if(Character.isLetter(c) || c == '_') {
                int start = at;
                while(Character.isLetterOrDigit(peek(0)) || peek(0) == '_') at++;
                tokens.add(new Token(Kind.NAME, text.substring(start, at), 0, pos));
            } else if(c == '"' || c == '\'') {
                int start = ++at;
                while(at < text.length() && peek(0) != c && peek(0) != '\n') at++;
                tokens.add(new Token(Kind.TEXT, text.substring(start, at), 0, pos));
                if(peek(0) == c) at++;
                else errors.add(ParseError.error(pos, "This text has no closing " + c));
            } else {
                String found = null;
                for(String symbol : SYMBOLS) {
                    if(text.startsWith(symbol, at)) {
                        found = symbol;
                        break;
                    }
                }
                if(found == null) {
                    errors.add(ParseError.error(pos, "Unexpected character: '" + c + "'"));
                    at++;
                    continue;
                }
                at += found.length();
                tokens.add(new Token(Kind.SYMBOL, found, 0, pos));
            }
        }
    }

    private void skip() {
        while(at < text.length()) {
            char c = peek(0);
            if(c == '\n') {
                at++;
                line++;
                lineStart = at;
            } else if(Character.isWhitespace(c)) at++;
            else if(c == '/' && peek(1) == '/' || c == '#') {
                while(at < text.length() && peek(0) != '\n') at++;
            } else if(c == '/' && peek(1) == '*') {
                at += 2;
                while(at < text.length() && !(peek(0) == '*' && peek(1) == '/')) {
                    if(peek(0) == '\n') {
                        line++;
                        lineStart = at + 1;
                    }
                    at++;
                }
                at = Math.min(text.length(), at + 2);
            } else return;
        }
    }

    private void number(Pos pos) {
        StringBuilder out = new StringBuilder();
        if(peek(0) == '-') {
            out.append('-');
            at++;
        }
        boolean decimal = false, exponent = false;
        while(at < text.length()) {
            char c = peek(0);
            if(digit(c)) out.append(c);
            else if(c == '_' && digit(peek(1))) {
                at++;
                continue;
            } else if(c == '.' && !decimal && !exponent && peek(1) != '.') { // 0..5 is a range
                decimal = true;
                out.append(c);
            } else if((c == 'e' || c == 'E') && !exponent && (digit(peek(1)) || (peek(1) == '+' || peek(1) == '-') && digit(peek(2)))) {
                exponent = true;
                out.append(c).append(peek(1));
                at++;
            } else break;
            at++;
        }
        tokens.add(new Token(Kind.NUMBER, out.toString(), Double.parseDouble(out.toString()), pos));
    }

    enum Kind {
        NUMBER, NAME, TEXT, SYMBOL, END
    }


    record Token(Kind kind, String text, double value, Pos pos) {
        boolean is(String symbol) {
            return kind == Kind.SYMBOL && text.equals(symbol);
        }

        boolean word(String name) {
            return kind == Kind.NAME && text.equals(name);
        }

        String shown() {
            return kind == Kind.END ? "the end" : "'" + text + "'";
        }
    }
}
