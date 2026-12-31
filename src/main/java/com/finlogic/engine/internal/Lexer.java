package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import java.util.ArrayList;
import java.util.List;

import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;
import static com.finlogic.engine.api.TypedResult.ErrorCode.SYNTAX_ERROR;

final class Lexer {
    enum Kind { DECIMAL, TRUE, FALSE, STRING, IDENTIFIER, COMMA, PLUS, MINUS, STAR, SLASH, EQ, NE, LT, LE, GT, GE, NOT, AND, OR, LEFT, RIGHT, END }
    record Token(Kind kind, String text, SourceSpan span) {}

    private final String source;
    private final Parser.Mode mode;
    private int offset;

    Lexer(String source) { this(source, Parser.Mode.LEGACY); }

    Lexer(String source, Parser.Mode mode) {
        this.source = source;
        this.mode = mode;
    }

    static void requireFunctionId(String id) {
        if (id.isEmpty() || !word(id.charAt(0)) || id.equals("TRUE") || id.equals("FALSE")) {
            throw new IllegalArgumentException("Invalid function ID");
        }
        for (int i = 1; i < id.length(); i++) {
            char ch = id.charAt(i);
            if (!word(ch) && !digit(ch)) throw new IllegalArgumentException("Invalid function ID");
        }
    }

    List<Token> scan() {
        var tokens = new ArrayList<Token>();
        while (offset < source.length()) {
            int start = offset;
            char ch = source.charAt(offset++);
            switch (ch) {
                case ' ', '\t', '\r', '\n' -> { }
                case ',' -> tokens.add(token(Kind.COMMA, start));
                case '+' -> tokens.add(token(Kind.PLUS, start));
                case '-' -> tokens.add(token(Kind.MINUS, start));
                case '*' -> tokens.add(token(Kind.STAR, start));
                case '/' -> {
                    if (!mode.allowsDivision()) throw syntax(start, "Unexpected character");
                    tokens.add(token(Kind.SLASH, start));
                }
                case '=', '!', '<', '>' -> tokens.add(comparisonOrNot(ch, start));
                case '&', '|' -> tokens.add(logicalPair(ch, start));
                case '(' -> tokens.add(token(Kind.LEFT, start));
                case ')' -> tokens.add(token(Kind.RIGHT, start));
                case '"' -> tokens.add(string(start));
                default -> {
                    if (digit(ch)) {
                        tokens.add(decimal(start));
                    } else if (word(ch)) {
                        tokens.add(identifier(start));
                    } else {
                        throw syntax(start, "Unexpected character");
                    }
                }
            }
        }
        tokens.add(token(Kind.END, offset));
        return List.copyOf(tokens);
    }

    private Token logicalPair(char ch, int start) {
        if (!mode.hasSchema() || peek() != ch) throw syntax(start, "Unexpected character");
        offset++;
        return token(ch == '&' ? Kind.AND : Kind.OR, start);
    }

    private Token comparisonOrNot(char ch, int start) {
        boolean paired = peek() == '=';
        if (!mode.hasSchema() || (!paired && ch == '=')) {
            throw syntax(start, "Unexpected character");
        }
        if (paired) offset++;
        Kind kind = switch (ch) {
            case '=' -> Kind.EQ;
            case '!' -> paired ? Kind.NE : Kind.NOT;
            case '<' -> paired ? Kind.LE : Kind.LT;
            case '>' -> paired ? Kind.GE : Kind.GT;
            default -> throw new IllegalStateException("Invalid comparison character");
        };
        return token(kind, start);
    }

    private Token decimal(int start) {
        while (digit(peek())) offset++;
        if (peek() == '.') {
            offset++;
            if (!digit(peek())) throw syntax(start, "Expected fractional digits");
            while (digit(peek())) offset++;
        }
        return token(Kind.DECIMAL, start);
    }

    private Token identifier(int start) {
        while (word(peek()) || digit(peek())) offset++;
        int length = offset - start;
        if (length == 4 && source.startsWith("TRUE", start)) return token(Kind.TRUE, start);
        if (length == 5 && source.startsWith("FALSE", start)) return token(Kind.FALSE, start);
        int next = offset;
        while (next < source.length() && " \t\r\n".indexOf(source.charAt(next)) >= 0) next++;
        if (next == source.length() || source.charAt(next) != '(') {
            if (!mode.hasSchema()) throw syntax(start, "Unsupported identifier");
            if (length > StructureLimits.NAME_LENGTH) {
                throw new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "Variable name limit exceeded");
            }
        }
        return token(Kind.IDENTIFIER, start);
    }

    private Token string(int start) {
        var value = new StringBuilder();
        while (offset < source.length()) {
            int position = offset;
            char ch = source.charAt(offset++);
            if (ch == '"') return new Token(Kind.STRING, value.toString(), new SourceSpan(start, offset));
            if (ch == '\n' || ch == '\r') throw syntax(position, "Line break in string is unsupported");
            if (ch == '\\') {
                if (offset == source.length()) throw syntax(start, "Unterminated string");
                ch = source.charAt(offset++);
                if (ch != '"' && ch != '\\') throw syntax(position, "Unsupported string escape");
            }
            value.append(ch);
        }
        throw syntax(start, "Unterminated string");
    }

    private Token token(Kind kind, int start) {
        return new Token(kind, source.substring(start, offset), new SourceSpan(start, offset));
    }

    private char peek() { return offset < source.length() ? source.charAt(offset) : '\0'; }
    private static boolean digit(char ch) { return ch >= '0' && ch <= '9'; }
    private static boolean word(char ch) {
        return ch >= 'A' && ch <= 'Z' || ch >= 'a' && ch <= 'z' || ch == '_';
    }

    private ExpressionFailure syntax(int start, String message) {
        return new ExpressionFailure(SYNTAX_ERROR, new SourceSpan(start, offset), message);
    }
}
