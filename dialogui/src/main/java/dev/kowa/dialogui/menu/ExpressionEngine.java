package dev.kowa.dialogui.menu;

import dev.kowa.dialogui.api.LangRegistry;

import java.util.*;

/**
 * Safe, zero-dependency recursive-descent math & logic expression evaluator for DialogUI {@code {= ... }} blocks.
 * <p>
 * Supports arithmetic ({@code + - * / %}), comparisons ({@code == != < <= > >=}), boolean logic
 * ({@code && || !}), parentheses, string/number/boolean literals, state variable references
 * ({@code key}, {@code player.key}, {@code global.key}, {@code {key}}), and built-in functions:
 * {@code min}, {@code max}, {@code clamp}, {@code round}, {@code floor}, {@code ceil}, {@code abs},
 * {@code if(cond, thenVal, elseVal)}, and {@code format(num, decimals)}.
 */
public final class ExpressionEngine {

    public static final int MAX_EXPR_LENGTH = 512;
    public static final int MAX_TOKENS = 192;
    public static final int MAX_DEPTH = 24;

    private ExpressionEngine() {}

    /** Evaluates an expression string against {@code state}, returning Double, Boolean, or String. */
    public static Object eval(String expr, Map<String, Object> state) {
        if (expr == null || expr.isBlank()) return "";
        if (expr.length() > MAX_EXPR_LENGTH) {
            throw new IllegalArgumentException("Expression exceeds max length " + MAX_EXPR_LENGTH);
        }
        List<Token> tokens = tokenize(expr);
        if (tokens.isEmpty()) return "";
        Parser p = new Parser(tokens, state == null ? Map.of() : state);
        Object result = p.parseOr(0);
        if (!p.atEnd()) {
            throw new IllegalArgumentException("Unexpected trailing token '" + p.peek().text() + "' in expression: " + expr);
        }
        return result;
    }

    /** Evaluates an expression and formats the result as a clean display string. */
    public static String evalToString(String expr, Map<String, Object> state) {
        try {
            return formatValue(eval(expr, state));
        } catch (Exception ex) {
            return "";
        }
    }

    /** Evaluates an expression and converts the result to a boolean truth value. */
    public static boolean evalToBoolean(String expr, Map<String, Object> state) {
        try {
            return isTruthy(eval(expr, state));
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Resolves a template string containing standard {@code {key}} placeholders and inline
     * {@code {= expr }} expressions (supporting nested {@code {key}} inside {@code {= ... }}).
     */
    public static String resolveTemplate(String template, Map<String, Object> state) {
        if (template == null || template.isEmpty()) return "";
        if (template.indexOf('{') < 0) return template;
        Map<String, Object> st = state == null ? Map.of() : state;
        int len = template.length();
        StringBuilder out = new StringBuilder(len + 16);
        int i = 0;
        while (i < len) {
            int open = template.indexOf('{', i);
            if (open < 0) {
                out.append(template, i, len);
                break;
            }
            out.append(template, i, open);
            if (open + 1 < len && template.charAt(open + 1) == '=') {
                int close = findMatchingBrace(template, open);
                if (close < 0) {
                    out.append(template, open, len);
                    break;
                }
                String inner = template.substring(open + 2, close).trim();
                out.append(evalToString(inner, st));
                i = close + 1;
            } else {
                int close = template.indexOf('}', open + 1);
                if (close < 0) {
                    out.append(template, open, len);
                    break;
                }
                String key = template.substring(open + 1, close);
                Object v = lookupStateOrLang(st, key);
                if (v != null) out.append(v);
                i = close + 1;
            }
        }
        return out.toString();
    }

    /** Finds the closing {@code }} matching {@code template.charAt(open) == '{'}, respecting nested braces and quotes. */
    public static int findMatchingBrace(String s, int open) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < s.length()) { i++; continue; }
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    public static String formatValue(Object v) {
        if (v == null) return "";
        if (v instanceof Boolean b) return b ? "true" : "false";
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (!Double.isFinite(d)) return "0";
            if (Math.abs(d - Math.rint(d)) < 1e-9 && Math.abs(d) < 9.0e15) {
                return String.valueOf((long) Math.rint(d));
            }
            String s = String.format(Locale.ROOT, "%.4f", d);
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '0') end--;
            if (end > 0 && s.charAt(end - 1) == '.') end--;
            return s.substring(0, end);
        }
        return String.valueOf(v);
    }

    public static boolean isTruthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) && d != 0.0d;
        }
        String s = String.valueOf(v).trim();
        return !s.isEmpty() && !s.equalsIgnoreCase("false") && !s.equals("0");
    }

    private static double toNumber(Object v) {
        if (v == null) return 0.0d;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : 0.0d;
        }
        if (v instanceof Boolean b) return b ? 1.0d : 0.0d;
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : 0.0d;
        } catch (NumberFormatException ex) {
            return 0.0d;
        }
    }

    private static Double tryNumber(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        if (v instanceof Boolean) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try {
            double d = Double.parseDouble(s);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean valuesEqual(Object a, Object b) {
        Double da = tryNumber(a), db = tryNumber(b);
        if (da != null && db != null) return Math.abs(da - db) < 1e-9;
        if (a instanceof Boolean ba && b instanceof Boolean bb) return ba.booleanValue() == bb.booleanValue();
        return formatValue(a).equalsIgnoreCase(formatValue(b));
    }

    private enum TokType {
        NUM, STR, IDENT, BRACE,
        PLUS, MINUS, STAR, SLASH, MOD,
        EQ, NEQ, LT, LTE, GT, GTE,
        AND, OR, NOT,
        LPAREN, RPAREN, COMMA
    }

    private record Token(TokType type, String text, Object value) {}

    private static List<Token> tokenize(String expr) {
        List<Token> out = new ArrayList<>();
        int len = expr.length();
        int i = 0;
        while (i < len) {
            char c = expr.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            Token tok;
            if (c == '(') { tok = new Token(TokType.LPAREN, "(", null); i++; }
            else if (c == ')') { tok = new Token(TokType.RPAREN, ")", null); i++; }
            else if (c == ',') { tok = new Token(TokType.COMMA, ",", null); i++; }
            else if (c == '+') { tok = new Token(TokType.PLUS, "+", null); i++; }
            else if (c == '-') { tok = new Token(TokType.MINUS, "-", null); i++; }
            else if (c == '*') { tok = new Token(TokType.STAR, "*", null); i++; }
            else if (c == '/') { tok = new Token(TokType.SLASH, "/", null); i++; }
            else if (c == '%') { tok = new Token(TokType.MOD, "%", null); i++; }
            else if (c == '=' && i + 1 < len && expr.charAt(i + 1) == '=') { tok = new Token(TokType.EQ, "==", null); i += 2; }
            else if (c == '!' && i + 1 < len && expr.charAt(i + 1) == '=') { tok = new Token(TokType.NEQ, "!=", null); i += 2; }
            else if (c == '!') { tok = new Token(TokType.NOT, "!", null); i++; }
            else if (c == '<') {
                if (i + 1 < len && expr.charAt(i + 1) == '=') { tok = new Token(TokType.LTE, "<=", null); i += 2; }
                else { tok = new Token(TokType.LT, "<", null); i++; }
            } else if (c == '>') {
                if (i + 1 < len && expr.charAt(i + 1) == '=') { tok = new Token(TokType.GTE, ">=", null); i += 2; }
                else { tok = new Token(TokType.GT, ">", null); i++; }
            } else if (c == '&' && i + 1 < len && expr.charAt(i + 1) == '&') {
                tok = new Token(TokType.AND, "&&", null); i += 2;
            } else if (c == '|' && i + 1 < len && expr.charAt(i + 1) == '|') {
                tok = new Token(TokType.OR, "||", null); i += 2;
            } else if (c == '\'' || c == '"') {
                char q = c; i++;
                StringBuilder sb = new StringBuilder();
                boolean closed = false;
                while (i < len) {
                    char ch = expr.charAt(i++);
                    if (ch == '\\' && i < len) sb.append(expr.charAt(i++));
                    else if (ch == q) { closed = true; break; }
                    else sb.append(ch);
                }
                if (!closed) throw new IllegalArgumentException("Unterminated string literal in expression");
                tok = new Token(TokType.STR, sb.toString(), sb.toString());
            } else if (c == '{') {
                int close = expr.indexOf('}', i + 1);
                if (close < 0) throw new IllegalArgumentException("Unterminated '{' in expression");
                String key = expr.substring(i + 1, close).trim();
                tok = new Token(TokType.BRACE, "{" + key + "}", key);
                i = close + 1;
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < len && Character.isDigit(expr.charAt(i + 1)))) {
                int start = i;
                while (i < len && Character.isDigit(expr.charAt(i))) i++;
                if (i < len && expr.charAt(i) == '.') {
                    i++;
                    while (i < len && Character.isDigit(expr.charAt(i))) i++;
                }
                String raw = expr.substring(start, i);
                tok = new Token(TokType.NUM, raw, Double.parseDouble(raw));
            } else if (Character.isLetter(c) || c == '_') {
                int start = i++;
                while (i < len) {
                    char ch = expr.charAt(i);
                    if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == ':') i++;
                    else break;
                }
                String raw = expr.substring(start, i);
                tok = new Token(TokType.IDENT, raw, raw);
            } else {
                throw new IllegalArgumentException("Unexpected char '" + c + "' in expression: " + expr);
            }
            if (out.size() >= MAX_TOKENS) throw new IllegalArgumentException("Expression exceeds max tokens " + MAX_TOKENS);
            out.add(tok);
        }
        return out;
    }

    private static final class Parser {
        private final List<Token> tokens;
        private final Map<String, Object> state;
        private int pos;

        Parser(List<Token> tokens, Map<String, Object> state) {
            this.tokens = tokens;
            this.state = state;
        }

        boolean atEnd() { return pos >= tokens.size(); }
        Token peek() { return atEnd() ? null : tokens.get(pos); }
        Token advance() { return tokens.get(pos++); }
        boolean match(TokType t) { if (!atEnd() && tokens.get(pos).type() == t) { pos++; return true; } return false; }

        private void checkDepth(int d) {
            if (d > MAX_DEPTH) throw new IllegalArgumentException("Expression exceeds max nesting depth");
        }

        Object parseOr(int d) {
            checkDepth(d);
            Object left = parseAnd(d);
            while (match(TokType.OR)) {
                Object right = parseAnd(d);
                left = isTruthy(left) || isTruthy(right);
            }
            return left;
        }

        Object parseAnd(int d) {
            checkDepth(d);
            Object left = parseCompare(d);
            while (match(TokType.AND)) {
                Object right = parseCompare(d);
                left = isTruthy(left) && isTruthy(right);
            }
            return left;
        }

        Object parseCompare(int d) {
            checkDepth(d);
            Object left = parseAdd(d);
            while (!atEnd()) {
                TokType t = peek().type();
                if (t == TokType.EQ || t == TokType.NEQ || t == TokType.LT || t == TokType.LTE || t == TokType.GT || t == TokType.GTE) {
                    advance();
                    Object right = parseAdd(d);
                    left = switch (t) {
                        case EQ -> valuesEqual(left, right);
                        case NEQ -> !valuesEqual(left, right);
                        case LT -> toNumber(left) < toNumber(right);
                        case LTE -> toNumber(left) <= toNumber(right);
                        case GT -> toNumber(left) > toNumber(right);
                        case GTE -> toNumber(left) >= toNumber(right);
                        default -> false;
                    };
                } else {
                    break;
                }
            }
            return left;
        }

        Object parseAdd(int d) {
            checkDepth(d);
            Object left = parseMul(d);
            while (!atEnd()) {
                TokType t = peek().type();
                if (t == TokType.PLUS) {
                    advance();
                    Object right = parseMul(d);
                    if (left instanceof String || right instanceof String) {
                        Double dl = tryNumber(left), dr = tryNumber(right);
                        if (dl != null && dr != null) left = dl + dr;
                        else left = formatValue(left) + formatValue(right);
                    } else {
                        left = toNumber(left) + toNumber(right);
                    }
                } else if (t == TokType.MINUS) {
                    advance();
                    Object right = parseMul(d);
                    left = toNumber(left) - toNumber(right);
                } else {
                    break;
                }
            }
            return left;
        }

        Object parseMul(int d) {
            checkDepth(d);
            Object left = parseUnary(d);
            while (!atEnd()) {
                TokType t = peek().type();
                if (t == TokType.STAR) {
                    advance();
                    left = toNumber(left) * toNumber(parseUnary(d));
                } else if (t == TokType.SLASH) {
                    advance();
                    double denom = toNumber(parseUnary(d));
                    left = denom == 0.0d ? 0.0d : (toNumber(left) / denom);
                } else if (t == TokType.MOD) {
                    advance();
                    double denom = toNumber(parseUnary(d));
                    left = denom == 0.0d ? 0.0d : (toNumber(left) % denom);
                } else {
                    break;
                }
            }
            return left;
        }

        Object parseUnary(int d) {
            checkDepth(d);
            if (match(TokType.NOT)) return !isTruthy(parseUnary(d + 1));
            if (match(TokType.MINUS)) return -toNumber(parseUnary(d + 1));
            if (match(TokType.PLUS)) return toNumber(parseUnary(d + 1));
            return parsePrimary(d);
        }

        Object parsePrimary(int d) {
            checkDepth(d);
            Token t = peek();
            if (t == null) throw new IllegalArgumentException("Unexpected end of expression");
            if (match(TokType.LPAREN)) {
                Object inner = parseOr(d + 1);
                if (!match(TokType.RPAREN)) throw new IllegalArgumentException("Missing closing ')'");
                return inner;
            }
            advance();
            return switch (t.type()) {
                case NUM -> t.value();
                case STR -> t.value();
                case BRACE -> {
                    Object v = lookupStateOrLang(state, String.valueOf(t.value()));
                    yield v == null ? 0.0d : v;
                }
                case IDENT -> {
                    String name = t.text();
                    if (match(TokType.LPAREN)) {
                        List<Object> args = new ArrayList<>();
                        if (!atEnd() && peek().type() != TokType.RPAREN) {
                            args.add(parseOr(d + 1));
                            while (match(TokType.COMMA)) {
                                args.add(parseOr(d + 1));
                            }
                        }
                        if (!match(TokType.RPAREN)) throw new IllegalArgumentException("Missing ')' after function " + name);
                        yield invokeFunction(name.toLowerCase(Locale.ROOT), args);
                    }
                    if ("true".equalsIgnoreCase(name)) yield Boolean.TRUE;
                    if ("false".equalsIgnoreCase(name)) yield Boolean.FALSE;
                    Object v = lookupStateOrLang(state, name);
                    yield v == null ? 0.0d : v;
                }
                default -> throw new IllegalArgumentException("Unexpected token '" + t.text() + "' in expression");
            };
        }

        private static Object invokeFunction(String fn, List<Object> args) {
            return switch (fn) {
                case "min" -> {
                    if (args.isEmpty()) yield 0.0d;
                    double m = toNumber(args.get(0));
                    for (int i = 1; i < args.size(); i++) m = Math.min(m, toNumber(args.get(i)));
                    yield m;
                }
                case "max" -> {
                    if (args.isEmpty()) yield 0.0d;
                    double m = toNumber(args.get(0));
                    for (int i = 1; i < args.size(); i++) m = Math.max(m, toNumber(args.get(i)));
                    yield m;
                }
                case "clamp" -> {
                    if (args.size() < 3) yield args.isEmpty() ? 0.0d : toNumber(args.get(0));
                    double x = toNumber(args.get(0));
                    double lo = toNumber(args.get(1));
                    double hi = toNumber(args.get(2));
                    if (lo > hi) { double tmp = lo; lo = hi; hi = tmp; }
                    yield Math.max(lo, Math.min(hi, x));
                }
                case "round" -> args.isEmpty() ? 0.0d : (double) Math.round(toNumber(args.get(0)));
                case "floor" -> args.isEmpty() ? 0.0d : Math.floor(toNumber(args.get(0)));
                case "ceil" -> args.isEmpty() ? 0.0d : Math.ceil(toNumber(args.get(0)));
                case "abs" -> args.isEmpty() ? 0.0d : Math.abs(toNumber(args.get(0)));
                case "if" -> {
                    if (args.size() < 2) yield "";
                    boolean cond = isTruthy(args.get(0));
                    yield cond ? args.get(1) : (args.size() >= 3 ? args.get(2) : "");
                }
                case "format" -> {
                    if (args.isEmpty()) yield "0";
                    double num = toNumber(args.get(0));
                    int dec = args.size() >= 2 ? Math.clamp((int) Math.round(toNumber(args.get(1))), 0, 6) : 2;
                    yield String.format(Locale.ROOT, "%." + dec + "f", num);
                }
                default -> throw new IllegalArgumentException("Unknown expression function: " + fn);
            };
        }
        private static Object lookupStateOrLang(Map<String, Object> st, String key) {
            if (st == null || key == null) return null;
            Object v = st.get(key);
            if (v != null) return v;
            if (key.startsWith("lang.")) return LangRegistry.resolveFromState(st, key);
            return null;
        }
    }

    private static Object lookupStateOrLang(Map<String, Object> st, String key) {
        if (st == null || key == null) return null;
        Object v = st.get(key);
        if (v != null) return v;
        if (key.startsWith("lang.")) return LangRegistry.resolveFromState(st, key);
        return null;
    }
}
