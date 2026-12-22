package dev.kowa.dialogui.menu;

import dev.kowa.dialogui.animation.DialogAnimations;
import dev.kowa.dialogui.animation.DialogAnimations.LoopMode;
import dev.kowa.dialogui.api.CustomItemBridge;
import dev.kowa.dialogui.api.DataSourceProvider;
import dev.kowa.dialogui.api.DialogTheme;
import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.api.LangRegistry;
import dev.kowa.dialogui.api.PlaceholderApiBridge;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.api.dialog.DialogAfterAction;
import dev.kowa.dialogui.api.dialog.DialogButtonSpec;
import dev.kowa.dialogui.api.dialog.DialogInputSpec;
import dev.kowa.dialogui.api.dialog.DialogTypeSpec;
import dev.kowa.dialogui.api.dialog.ItemBodySpec;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.RichText;
import dev.kowa.dialogui.canvas.ShaderEffect;
import dev.kowa.dialogui.menu.layout.ButtonWidget;
import dev.kowa.dialogui.menu.layout.DividerWidget;
import dev.kowa.dialogui.menu.layout.LayoutCompiler;
import dev.kowa.dialogui.menu.layout.PartialExpander;
import dev.kowa.dialogui.menu.layout.ThemedBoxWidget;
import dev.kowa.dialogui.menu.widget.*;
import dev.kowa.dialogui.pack.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Pre-compiled declarative YAML menu loaded from {@code plugins/DialogUI/menus/*.yml} (zero parsing on render). */
public final class YamlMenu {

    public static final int MAX_REPEAT_ITEMS = 128;
    private static final int MAX_REPEAT_DEPTH = 4;

    /**
     * Pre-compiled immutable {@code when:} condition AST. Parsing (lexer + recursive-descent parser)
     * runs once at YAML load time; evaluation is regex-free and allocation-light.
     */
    public static final class Condition {
        public static final int MAX_EXPR_LENGTH = 512;
        public static final int MAX_TOKENS = 128;
        public static final int MAX_AST_DEPTH = 16;

        private sealed interface Node permits OrNode, AndNode, NotNode, CompareNode, TruthyNode, ExprNode {
            boolean eval(Map<String, Object> state, Player player);
        }
        private record ExprNode(String expr) implements Node {
            @Override public boolean eval(Map<String, Object> state, Player player) {
                String resolved = expr.indexOf('%') >= 0 ? PlaceholderApiBridge.resolve(player, expr) : expr;
                return ExpressionEngine.evalToBoolean(resolved, state);
            }
            @Override public String toString() { return "{= " + expr + " }"; }
        }
        private sealed interface Operand permits StateOperand, LiteralOperand, PapiOperand, ExprOperand {
            Object resolve(Map<String, Object> state, Player player);
        }
        private record ExprOperand(String expr) implements Operand {
            @Override public Object resolve(Map<String, Object> state, Player player) {
                String resolved = expr.indexOf('%') >= 0 ? PlaceholderApiBridge.resolve(player, expr) : expr;
                try { return ExpressionEngine.eval(resolved, state); }
                catch (Exception ex) { return ""; }
            }
        }
        private record StateOperand(String key, boolean brace) implements Operand {
            @Override public Object resolve(Map<String, Object> state, Player player) {
                Object v = lookupStateOrLang(state, key);
                if (v == null && brace) return "";
                return v;
            }
        }
        private record LiteralOperand(Object value) implements Operand {
            @Override public Object resolve(Map<String, Object> state, Player player) {
                if (value instanceof String s) return PlaceholderApiBridge.resolve(player, s);
                return value;
            }
        }
        private record PapiOperand(String raw) implements Operand {
            @Override public Object resolve(Map<String, Object> state, Player player) {
                return PlaceholderApiBridge.resolve(player, raw);
            }
        }
        private record OrNode(List<Node> terms) implements Node {
            OrNode { terms = List.copyOf(terms); }
            @Override public boolean eval(Map<String, Object> state, Player player) {
                for (Node n : terms) if (n.eval(state, player)) return true;
                return false;
            }
            @Override public String toString() {
                StringBuilder sb = new StringBuilder("(");
                for (int i = 0; i < terms.size(); i++) { if (i > 0) sb.append(" || "); sb.append(terms.get(i)); }
                return sb.append(')').toString();
            }
        }
        private record AndNode(List<Node> terms) implements Node {
            AndNode { terms = List.copyOf(terms); }
            @Override public boolean eval(Map<String, Object> state, Player player) {
                for (Node n : terms) if (!n.eval(state, player)) return false;
                return true;
            }
            @Override public String toString() {
                StringBuilder sb = new StringBuilder("(");
                for (int i = 0; i < terms.size(); i++) { if (i > 0) sb.append(" && "); sb.append(terms.get(i)); }
                return sb.append(')').toString();
            }
        }
        private record NotNode(Node inner) implements Node {
            @Override public boolean eval(Map<String, Object> state, Player player) { return !inner.eval(state, player); }
            @Override public String toString() { return "!" + inner; }
        }
        private enum CompareOp {
            EQ, NEQ, LT, LTE, GT, GTE;
            static CompareOp fromToken(String token) {
                return switch (token) {
                    case "==" -> EQ;
                    case "!=" -> NEQ;
                    case "<" -> LT;
                    case "<=" -> LTE;
                    case ">" -> GT;
                    case ">=" -> GTE;
                    default -> throw new IllegalArgumentException("Unknown comparison operator: " + token);
                };
            }
        }
        private record CompareNode(Operand lhs, CompareOp op, Operand rhs) implements Node {
            @Override public boolean eval(Map<String, Object> state, Player player) {
                Object left = lhs.resolve(state, player);
                Object right = rhs.resolve(state, player);
                return switch (op) {
                    case EQ -> valuesEqual(left, right);
                    case NEQ -> !valuesEqual(left, right);
                    case LT, LTE, GT, GTE -> {
                        Double a = toFiniteDouble(left), b = toFiniteDouble(right);
                        if (a == null || b == null) yield false;
                        yield switch (op) {
                            case LT -> a < b;
                            case LTE -> a <= b;
                            case GT -> a > b;
                            case GTE -> a >= b;
                            default -> false;
                        };
                    }
                };
            }
            @Override public String toString() {
                return operandString(lhs) + " " + switch (op) {
                    case EQ -> "=="; case NEQ -> "!="; case LT -> "<"; case LTE -> "<="; case GT -> ">"; case GTE -> ">=";
                } + " " + operandString(rhs);
            }
        }
        private record TruthyNode(Operand operand) implements Node {
            @Override public boolean eval(Map<String, Object> state, Player player) {
                return truthy(operand.resolve(state, player));
            }
            @Override public String toString() { return operandString(operand); }
        }

        private record Legacy(String key, boolean eq, String expected) {}

        private final Node root;
        private final String key;
        private final boolean eq;
        private final String expected;

        public Condition(String key, boolean eq, String expected) {
            String literal = expected == null ? "" : expected;
            this.root = new CompareNode(new StateOperand(key, false), eq ? CompareOp.EQ : CompareOp.NEQ, new LiteralOperand(literal));
            this.key = key;
            this.eq = eq;
            this.expected = expected;
        }

        private Condition(Node root, Legacy legacy) {
            this.root = root;
            this.key = legacy.key();
            this.eq = legacy.eq();
            this.expected = legacy.expected();
        }

        public String key() { return key; }
        public boolean eq() { return eq; }
        public String expected() { return expected; }

        public boolean test(Map<String, Object> st) { return test(st, null); }

        public boolean test(Map<String, Object> st, Player player) { return root.eval(st, player); }

        public static Condition parse(String expr) {
            if (expr == null || expr.isBlank()) return null;
            if (expr.length() > MAX_EXPR_LENGTH) {
                throw new IllegalArgumentException("Condition expression exceeds max length " + MAX_EXPR_LENGTH + ": " + expr.length());
            }
            String trimmed = expr.trim();
            if (trimmed.startsWith("{=") && ExpressionEngine.findMatchingBrace(trimmed, 0) == trimmed.length() - 1) {
                String inner = trimmed.substring(2, trimmed.length() - 1).trim();
                return new Condition(new ExprNode(inner), new Legacy(null, false, null));
            }
            List<Token> tokens = tokenize(expr);
            if (tokens.isEmpty()) return null;
            Parser parser = new Parser(tokens);
            Node root = parser.parseOr(0);
            if (!parser.atEnd()) {
                throw new IllegalArgumentException("Unexpected trailing token '" + parser.peek().text + "' in condition: " + expr);
            }
            return new Condition(root, deriveLegacy(root));
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Condition other)) return false;
            return Objects.equals(root, other.root);
        }
        @Override public int hashCode() { return Objects.hashCode(root); }
        @Override public String toString() { return root == null ? "true" : root.toString(); }

        private static Legacy deriveLegacy(Node root) {
            if (root instanceof CompareNode c && (c.op == CompareOp.EQ || c.op == CompareOp.NEQ)
                && c.lhs instanceof StateOperand so && c.rhs instanceof LiteralOperand lo) {
                String k = so.brace() ? "{" + so.key() + "}" : so.key();
                return new Legacy(k, c.op == CompareOp.EQ, literalDisplay(lo.value()));
            }
            if (root instanceof TruthyNode t && t.operand instanceof StateOperand so) {
                String k = so.brace() ? "{" + so.key() + "}" : so.key();
                return new Legacy(k, true, "true");
            }
            return new Legacy(null, false, null);
        }

        private static String literalDisplay(Object value) {
            if (value == null) return "";
            if (value instanceof Double d && Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) < 9.0e15) {
                return String.valueOf(d.longValue());
            }
            return String.valueOf(value);
        }

        private static String operandString(Operand op) {
            if (op instanceof StateOperand so) return so.brace() ? "{" + so.key() + "}" : so.key();
            if (op instanceof LiteralOperand lo) {
                Object v = lo.value();
                if (v instanceof Double d) return literalDisplay(d);
                if (v instanceof String s) return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
                return String.valueOf(v);
            }
            if (op instanceof PapiOperand po) return po.raw();
            return String.valueOf(op);
        }

        private static boolean truthy(Object v) {
            if (v == null) return false;
            if (v instanceof Boolean b) return b;
            if (v instanceof Number n) {
                double d = n.doubleValue();
                return Double.isFinite(d) && d != 0.0d;
            }
            if (v instanceof Collection<?> c) return !c.isEmpty();
            if (v instanceof Map<?, ?> m) return !m.isEmpty();
            String s = String.valueOf(v).trim();
            if (s.isEmpty()) return false;
            if (s.equalsIgnoreCase("false") || s.equals("0")) return false;
            return true;
        }

        private static boolean looksNumeric(String s) {
            int len = s.length();
            if (len == 0) return false;
            int i = 0;
            while (i < len && s.charAt(i) <= ' ') i++;
            if (i >= len) return false;
            char c = s.charAt(i);
            return (c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.';
        }

        private static Double toFiniteDouble(Object v) {
            if (v == null) return null;
            if (v instanceof Number n) {
                double d = n.doubleValue();
                return Double.isFinite(d) ? d : null;
            }
            String s = v instanceof String str ? str : String.valueOf(v);
            if (!looksNumeric(s)) return null;
            String trimmed = s.trim();
            if (trimmed.isEmpty()) return null;
            try {
                double d = Double.parseDouble(trimmed);
                return Double.isFinite(d) ? d : null;
            } catch (NumberFormatException ex) {
                return null;
            }
        }

        private static String valueToString(Object v) {
            if (v == null) return "";
            if (v instanceof String s) return s;
            if (v instanceof Double d) return literalDisplay(d);
            return String.valueOf(v);
        }

        private static boolean valuesEqual(Object lhs, Object rhs) {
            if (lhs instanceof String ls && rhs instanceof String rs) {
                if (!looksNumeric(ls) || !looksNumeric(rs)) return ls.equalsIgnoreCase(rs);
            }
            if (lhs instanceof Number ln && rhs instanceof Number rn) {
                double a = ln.doubleValue(), b = rn.doubleValue();
                if (Double.isFinite(a) && Double.isFinite(b)) return Double.compare(a, b) == 0;
            }
            if (lhs instanceof Boolean b) {
                String rs;
                if (rhs instanceof Boolean rb) return b.booleanValue() == rb.booleanValue();
                else if (rhs instanceof String s) rs = s;
                else if (rhs == null) rs = "";
                else rs = String.valueOf(rhs);
                if (rs.equalsIgnoreCase("true")) return b.booleanValue();
                if (rs.equalsIgnoreCase("false")) return !b.booleanValue();
                return false;
            }
            Double ld = toFiniteDouble(lhs);
            if (ld != null) {
                Double rd = toFiniteDouble(rhs);
                if (rd != null) return Double.compare(ld, rd) == 0;
            }
            return valueToString(lhs).equalsIgnoreCase(valueToString(rhs));
        }

        private enum TokenType { LPAREN, RPAREN, OR, AND, NOT, OP, IDENT, STRING, NUMBER, BRACE, PAPI }
        private record Token(TokenType type, String text, Object value) {}

        private static List<Token> tokenize(String expr) {
            List<Token> tokens = new ArrayList<>();
            int len = expr.length();
            int i = 0;
            while (i < len) {
                char c = expr.charAt(i);
                if (Character.isWhitespace(c)) { i++; continue; }
                Token token;
                if (c == '(') { token = new Token(TokenType.LPAREN, "(", null); i++; }
                else if (c == ')') { token = new Token(TokenType.RPAREN, ")", null); i++; }
                else if (c == '|') {
                    if (i + 1 < len && expr.charAt(i + 1) == '|') { token = new Token(TokenType.OR, "||", null); i += 2; }
                    else throw new IllegalArgumentException("Unexpected character '|' in condition: " + expr);
                } else if (c == '&') {
                    if (i + 1 < len && expr.charAt(i + 1) == '&') { token = new Token(TokenType.AND, "&&", null); i += 2; }
                    else throw new IllegalArgumentException("Unexpected character '&' in condition: " + expr);
                } else if (c == '=') {
                    if (i + 1 < len && expr.charAt(i + 1) == '=') { token = new Token(TokenType.OP, "==", null); i += 2; }
                    else throw new IllegalArgumentException("Unexpected character '=' in condition: " + expr);
                } else if (c == '!' && i + 1 < len && expr.charAt(i + 1) == '=') {
                    token = new Token(TokenType.OP, "!=", null); i += 2;
                } else if (c == '!') {
                    token = new Token(TokenType.NOT, "!", null); i++;
                } else if (c == '<' || c == '>') {
                    if (i + 1 < len && expr.charAt(i + 1) == '=') {
                        token = new Token(TokenType.OP, c + "=", null); i += 2;
                    } else {
                        token = new Token(TokenType.OP, String.valueOf(c), null); i++;
                    }
                } else if (c == '\'' || c == '"') {
                    char quote = c;
                    i++;
                    StringBuilder sb = new StringBuilder();
                    boolean closed = false;
                    while (i < len) {
                        char ch = expr.charAt(i++);
                        if (ch == '\\') {
                            if (i >= len) throw new IllegalArgumentException("Unterminated string literal in condition: " + expr);
                            char esc = expr.charAt(i++);
                            switch (esc) {
                                case '\\' -> sb.append('\\');
                                case '\'' -> sb.append('\'');
                                case '"' -> sb.append('"');
                                default -> sb.append(esc);
                            }
                        } else if (ch == quote) {
                            closed = true;
                            break;
                        } else {
                            sb.append(ch);
                        }
                    }
                    if (!closed) throw new IllegalArgumentException("Unterminated string literal in condition: " + expr);
                    token = new Token(TokenType.STRING, sb.toString(), sb.toString());
                } else if (c == '{') {
                    if (i + 1 < len && expr.charAt(i + 1) == '=') {
                        int close = ExpressionEngine.findMatchingBrace(expr, i);
                        if (close < 0) throw new IllegalArgumentException("Unterminated expression '{=' in condition: " + expr);
                        String inner = expr.substring(i + 2, close).trim();
                        token = new Token(TokenType.BRACE, expr.substring(i, close + 1), "=" + inner);
                        i = close + 1;
                    } else {
                        int close = expr.indexOf('}', i + 1);
                        if (close < 0) throw new IllegalArgumentException("Unterminated placeholder '{' in condition: " + expr);
                        String key = expr.substring(i + 1, close);
                        token = new Token(TokenType.BRACE, "{" + key + "}", key);
                        i = close + 1;
                    }
                } else if (c == '%') {
                    int close = expr.indexOf('%', i + 1);
                    if (close < 0) {
                        token = new Token(TokenType.PAPI, expr.substring(i), expr.substring(i));
                        i = len;
                    } else {
                        String raw = expr.substring(i, close + 1);
                        token = new Token(TokenType.PAPI, raw, raw);
                        i = close + 1;
                    }
                } else if (Character.isDigit(c) || ((c == '-' || c == '+') && i + 1 < len && Character.isDigit(expr.charAt(i + 1)))) {
                    int start = i;
                    if (c == '-' || c == '+') i++;
                    while (i < len && Character.isDigit(expr.charAt(i))) i++;
                    if (i < len && expr.charAt(i) == '.') {
                        i++;
                        while (i < len && Character.isDigit(expr.charAt(i))) i++;
                    }
                    String raw = expr.substring(start, i);
                    double value;
                    try { value = Double.parseDouble(raw); }
                    catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid number '" + raw + "' in condition: " + expr); }
                    if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite number '" + raw + "' in condition: " + expr);
                    token = new Token(TokenType.NUMBER, raw, value);
                } else if (Character.isLetter(c) || c == '_') {
                    int start = i;
                    i++;
                    while (i < len) {
                        char ch = expr.charAt(i);
                        if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == '-' || ch == ':') i++;
                        else break;
                    }
                    String raw = expr.substring(start, i);
                    token = new Token(TokenType.IDENT, raw, raw);
                } else {
                    throw new IllegalArgumentException("Unexpected character '" + c + "' in condition: " + expr);
                }
                if (tokens.size() >= MAX_TOKENS) {
                    throw new IllegalArgumentException("Condition expression exceeds max token count " + MAX_TOKENS);
                }
                tokens.add(token);
            }
            return tokens;
        }

        private static final class Parser {
            private final List<Token> tokens;
            private int index;

            Parser(List<Token> tokens) { this.tokens = tokens; }

            boolean atEnd() { return index >= tokens.size(); }
            Token peek() { return atEnd() ? null : tokens.get(index); }
            Token advance() { return tokens.get(index++); }
            boolean match(TokenType type) {
                if (!atEnd() && tokens.get(index).type() == type) { index++; return true; }
                return false;
            }
            void checkDepth(int depth) {
                if (depth > MAX_AST_DEPTH) throw new IllegalArgumentException("Condition expression exceeds max nesting depth " + MAX_AST_DEPTH);
            }
            Node parseOr(int depth) {
                checkDepth(depth);
                List<Node> terms = new ArrayList<>();
                terms.add(parseAnd(depth));
                while (match(TokenType.OR)) terms.add(parseAnd(depth));
                return terms.size() == 1 ? terms.get(0) : new OrNode(terms);
            }
            Node parseAnd(int depth) {
                checkDepth(depth);
                List<Node> terms = new ArrayList<>();
                terms.add(parseUnary(depth));
                while (match(TokenType.AND)) terms.add(parseUnary(depth));
                return terms.size() == 1 ? terms.get(0) : new AndNode(terms);
            }
            Node parseUnary(int depth) {
                checkDepth(depth);
                if (match(TokenType.NOT)) return new NotNode(parseUnary(depth + 1));
                return parsePrimary(depth);
            }
            Node parsePrimary(int depth) {
                checkDepth(depth);
                Token t = peek();
                if (t == null) throw new IllegalArgumentException("Unexpected end of condition expression");
                if (t.type == TokenType.LPAREN) {
                    advance();
                    if (peek() != null && peek().type == TokenType.RPAREN) {
                        throw new IllegalArgumentException("Empty parentheses in condition expression");
                    }
                    Node inner = parseOr(depth + 1);
                    if (!match(TokenType.RPAREN)) {
                        throw new IllegalArgumentException("Unbalanced parentheses in condition expression");
                    }
                    return inner;
                }
                if (!isOperandStart(t)) {
                    throw new IllegalArgumentException("Unexpected token '" + t.text + "' in condition expression");
                }
                Operand first = parseOperand(false);
                Token next = peek();
                if (next != null && next.type == TokenType.OP) {
                    advance();
                    CompareOp op = CompareOp.fromToken(next.text);
                    Token rhsTok = peek();
                    if (rhsTok == null || !isOperandStart(rhsTok)) {
                        throw new IllegalArgumentException("Expected right operand after '" + next.text + "' in condition expression");
                    }
                    Operand second = parseOperand(true);
                    return new CompareNode(first, op, second);
                }
                return new TruthyNode(first);
            }
            boolean isOperandStart(Token t) {
                return t != null && switch (t.type) {
                    case IDENT, STRING, NUMBER, BRACE, PAPI -> true;
                    default -> false;
                };
            }
            Operand parseOperand(boolean rhs) {
                Token t = advance();
                return switch (t.type) {
                    case IDENT -> {
                        String raw = t.text;
                        if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("false")) {
                            yield new LiteralOperand(raw.toLowerCase(Locale.ROOT));
                        }
                        yield rhs ? new LiteralOperand(raw) : new StateOperand(raw, false);
                    }
                    case STRING -> new LiteralOperand(t.value);
                    case NUMBER -> new LiteralOperand(t.value);
                    case BRACE -> {
                        String rawKey = String.valueOf(t.value);
                        if (rawKey.startsWith("=")) yield new ExprOperand(rawKey.substring(1).trim());
                        yield new StateOperand(rawKey, true);
                    }
                    case PAPI -> new PapiOperand(String.valueOf(t.value));
                    default -> throw new IllegalArgumentException("Expected operand but found '" + t.text + "' in condition expression");
                };
            }
        }
    }

    /** Pre-parsed static/dynamic value binding eliminating runtime String/regex parsing on hot renders. */
    public static final class Val {
        private final String raw;
        private final String key;
        private final boolean dyn;
        private final int intVal;
        private final boolean boolVal;
        private final boolean hasPapi;
        private final String[] literals;
        private final String[] keys;
        private final String themeToken;

        public Val(String raw, String key, boolean dyn, int intVal, boolean boolVal) {
            this(raw, key, dyn, intVal, boolVal, null);
        }

        private Val(String raw, String key, boolean dyn, int intVal, boolean boolVal, String themeToken) {
            this.raw = raw;
            this.key = key;
            this.dyn = dyn;
            this.intVal = intVal;
            this.boolVal = boolVal;
            this.hasPapi = raw != null && raw.indexOf('%') >= 0;
            this.themeToken = themeToken;
            if (dyn && key == null && raw != null && raw.indexOf('{') >= 0) {
                int len = raw.length();
                ArrayList<String> lits = new ArrayList<>(4);
                ArrayList<String> ks = new ArrayList<>(3);
                StringBuilder lit = new StringBuilder(len);
                int i = 0;
                while (i < len) {
                    if (raw.charAt(i) == '{') {
                        int close = raw.indexOf('}', i + 1);
                        if (close < 0) {
                            lit.append(raw, i, len);
                            i = len;
                            break;
                        }
                        lits.add(lit.toString());
                        lit.setLength(0);
                        ks.add(raw.substring(i + 1, close));
                        i = close + 1;
                    } else {
                        int next = raw.indexOf('{', i);
                        if (next < 0) {
                            lit.append(raw, i, len);
                            i = len;
                        } else {
                            lit.append(raw, i, next);
                            i = next;
                        }
                    }
                }
                lits.add(lit.toString());
                this.literals = lits.toArray(new String[0]);
                this.keys = ks.toArray(new String[0]);
            } else {
                this.literals = null;
                this.keys = null;
            }
        }

        static Val of(String raw, int kind, int defInt, boolean defBool) {
            String k = (raw != null && raw.length() > 2 && raw.charAt(0) == '{' && raw.indexOf('}', 1) == raw.length() - 1 && raw.indexOf('{', 1) < 0)
                ? raw.substring(1, raw.length() - 1) : null;
            boolean d = k != null || (raw != null && raw.indexOf('{') >= 0);
            if (d || kind == 0) return new Val(raw == null ? "" : raw, k, d, defInt, defBool);
            if (kind == 1) { try { return new Val(raw, null, false, Integer.parseInt(raw.trim()), false); } catch (Exception e) { return new Val(raw, null, false, defInt, false); } }
            if (kind == 2) {
                if (ThemePalette.isTokenRef(raw)) {
                    return new Val(raw, null, false, defInt & 0xFFFFFF, false, raw.trim());
                }
                return new Val(raw, null, false, parseColor(raw, defInt, false), false);
            }
            return new Val(raw, null, false, 0, raw == null || raw.isBlank() ? defBool : Boolean.parseBoolean(raw.trim()));
        }

        public String raw() { return raw; }
        public String key() { return key; }
        public boolean dyn() { return dyn; }
        public int intVal() { return intVal; }
        public boolean boolVal() { return boolVal; }
        public boolean hasPapi() { return hasPapi; }

        public int asInt(Map<String, Object> st) {
            if (!dyn) return intVal;
            if (key != null && !key.startsWith("=") && st != null && st.get(key) instanceof Number n) return n.intValue();
            String s = asStr(st).trim();
            try { return Integer.parseInt(s); }
            catch (Exception e) {
                try {
                    double d = Double.parseDouble(s);
                    return Double.isFinite(d) ? (int) Math.round(d) : intVal;
                } catch (Exception ignored) { return intVal; }
            }
        }
        public int asCol(Map<String, Object> st) {
            if (themeToken != null) return ThemePalette.fromState(st).resolveToken(themeToken, intVal);
            if (!dyn) return intVal;
            if (key != null && !key.startsWith("=") && st != null && st.get(key) instanceof Number n) return n.intValue() & 0xFFFFFF;
            return ThemePalette.fromState(st).resolveColor(asStr(st), intVal);
        }
        public boolean asBool(Map<String, Object> st) {
            if (!dyn) return boolVal;
            if (key != null && !key.startsWith("=") && st != null && st.get(key) instanceof Boolean b) return b;
            String s = asStr(st).trim();
            return s.isEmpty() ? boolVal : Boolean.parseBoolean(s);
        }
        public String asStr(Map<String, Object> st) {
            if (!dyn) return raw;
            if (raw != null && raw.contains("{=")) {
                return ExpressionEngine.resolveTemplate(raw, st);
            }
            if (key != null) { Object v = lookupStateOrLang(st, key); return v == null ? "" : String.valueOf(v); }
            if (st == null) return raw == null ? "" : raw;
            String[] lits = this.literals;
            String[] ks = this.keys;
            if (lits == null || ks == null) return resolve(raw, st);
            int n = ks.length;
            StringBuilder sb = new StringBuilder(raw.length() + 16);
            for (int i = 0; i < n; i++) {
                sb.append(lits[i]);
                Object v = lookupStateOrLang(st, ks[i]);
                if (v != null) sb.append(v);
            }
            sb.append(lits[n]);
            return sb.toString();
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Val other)) return false;
            return dyn == other.dyn && intVal == other.intVal && boolVal == other.boolVal
                && Objects.equals(raw, other.raw) && Objects.equals(key, other.key);
        }
        @Override public int hashCode() { return Objects.hash(raw, key, dyn, intVal, boolVal); }
        @Override public String toString() {
            return "Val[raw=" + raw + ", key=" + key + ", dyn=" + dyn + ", intVal=" + intVal + ", boolVal=" + boolVal + "]";
        }
    }

    public record InlineSprite(String id, PackIO.CachedPng cached, int displayHeight,
                               boolean nineSlice, String source,
                               int borderL, int borderT, int borderR, int borderB,
                               int bakeWidth, int bakeHeight, boolean registerSlices) {
        public InlineSprite(String id, PackIO.CachedPng cached) {
            this(id, cached, 0, false, null, 0, 0, 0, 0, 0, 0, false);
        }
        public InlineSprite(String id, PackIO.CachedPng cached, int displayHeight) {
            this(id, cached, displayHeight, false, null, 0, 0, 0, 0, 0, 0, false);
        }
    }
    public static final String ELEMENT_OVERRIDE_PREFIX = "__el.";

    public sealed interface Element permits SpriteEl, TextEl, BarEl, HitboxEl, PlayerHeadEl, AtlasSpriteEl, SmoothBarEl, NineSliceEl, RepeatEl, WidgetEl, DelayedEl, IdentifiedEl { Condition when(); }
    public record IdentifiedEl(String id, Element inner) implements Element {
        public IdentifiedEl {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("IdentifiedEl id must not be blank");
            id = id.trim();
            if (inner == null) throw new IllegalArgumentException("IdentifiedEl inner element must not be null");
        }
        @Override public Condition when() { return inner.when(); }
    }
    public record DelayedEl(int enterDelay, Element inner) implements Element {
        public DelayedEl {
            enterDelay = Math.max(0, enterDelay);
            if (inner == null) throw new IllegalArgumentException("DelayedEl inner element must not be null");
        }
        @Override public Condition when() { return inner.when(); }
    }
    public record SpriteEl(Val sprite, Val x, Val y, Val tint, Condition when,
                           List<String> frames, int[] tintFrames, int frameTicks, LoopMode loop, ShaderEffect effect) implements Element {
        public SpriteEl {
            frames = frames == null ? List.of() : List.copyOf(frames);
            tintFrames = tintFrames == null ? new int[0] : tintFrames.clone();
            frameTicks = Math.max(1, frameTicks);
            loop = loop == null ? LoopMode.LOOP : loop;
            effect = effect == null ? ShaderEffect.NONE : effect;
        }
        public SpriteEl(Val sprite, Val x, Val y, Val tint, Condition when,
                        List<String> frames, int[] tintFrames, int frameTicks, LoopMode loop) {
            this(sprite, x, y, tint, when, frames, tintFrames, frameTicks, loop, ShaderEffect.NONE);
        }
        public SpriteEl(Val sprite, Val x, Val y, Val tint, Condition when) {
            this(sprite, x, y, tint, when, List.of(), new int[0], 10, LoopMode.LOOP, ShaderEffect.NONE);
        }
        public boolean animated() { return !frames.isEmpty() || tintFrames.length > 0; }
    }
    public record TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                         int[] tintFrames, int frameTicks, LoopMode loop,
                         boolean wrap, int lineHeight, int maxLines, boolean shadowExplicit,
                         boolean large, int typewriterChars, String customFont, String id, ShaderEffect effect) implements Element {
        public TextEl {
            tintFrames = tintFrames == null ? new int[0] : tintFrames.clone();
            frameTicks = Math.max(1, frameTicks);
            loop = loop == null ? LoopMode.LOOP : loop;
            lineHeight = Math.max(1, lineHeight);
            maxLines = Math.max(0, maxLines);
            large = !micro && large;
            typewriterChars = Math.max(0, typewriterChars);
            customFont = customFont == null || customFont.isBlank() ? null : customFont.trim();
            id = id == null || id.isBlank() ? null : id.trim();
            effect = effect == null ? ShaderEffect.NONE : effect;
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop,
                      boolean wrap, int lineHeight, int maxLines, boolean shadowExplicit,
                      boolean large, int typewriterChars, String customFont, String id) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                wrap, lineHeight, maxLines, shadowExplicit, large, typewriterChars, customFont, id, ShaderEffect.NONE);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop,
                      boolean wrap, int lineHeight, int maxLines, boolean shadowExplicit,
                      boolean large, int typewriterChars, String customFont) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                wrap, lineHeight, maxLines, shadowExplicit, large, typewriterChars, customFont, null);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop,
                      boolean wrap, int lineHeight, int maxLines, boolean shadowExplicit,
                      boolean large, int typewriterChars) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                wrap, lineHeight, maxLines, shadowExplicit, large, typewriterChars, null);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop,
                      boolean wrap, int lineHeight, int maxLines, boolean shadowExplicit) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                wrap, lineHeight, maxLines, shadowExplicit, false, 0);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop,
                      boolean wrap, int lineHeight, int maxLines) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                wrap, lineHeight, maxLines, false, false, 0);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when,
                      int[] tintFrames, int frameTicks, LoopMode loop) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, tintFrames, frameTicks, loop,
                false, micro ? 7 : 10, 0, false, false, 0);
        }
        public TextEl(Val text, Val x, Val y, Val color, PixelCanvas.Align align, boolean micro, Val bold, Val shadow, int maxW, Condition when) {
            this(text, x, y, color, align, micro, bold, shadow, maxW, when, new int[0], 10, LoopMode.LOOP);
        }
        public boolean animated() { return tintFrames.length > 0; }
    }
    public record BarEl(Val x, Val y, Val value, Val total, Val tint, Condition when) implements Element {
        public BarEl(Val x, Val y, Val value, int total, Val tint, Condition when) {
            this(x, y, value, Val.of(String.valueOf(total), 1, total, false), tint, when);
        }
        /** Resolves the dynamic total, clamping invalid values below 1 to 1 to avoid division by zero. */
        public int totalInt(Map<String, Object> state) {
            return Math.max(1, total.asInt(state));
        }
    }
    public record HitboxEl(Val sprite, int w, int h, Val x, Val y, Val action, Condition when, Val tooltip) implements Element {
        public HitboxEl(Val sprite, int w, int h, Val x, Val y, Val action, Condition when) {
            this(sprite, w, h, x, y, action, when, null);
        }
    }
    public record PlayerHeadEl(Val player, Val uuid, Val hat, Val x, Val y, Condition when) implements Element {}
    public record AtlasSpriteEl(Val atlas, Val sprite, Val x, Val y, Condition when) implements Element {}
    public record SmoothBarEl(Val x, Val y, Val width, Val height, Val value, Val total, Val fill, Val bg, boolean hasBg, Condition when) implements Element {
        public int totalInt(Map<String, Object> state) { return Math.max(1, total.asInt(state)); }
    }
    public record NineSliceEl(Val sprite, Val x, Val y, Val width, Val height, Val tint, Condition when) implements Element {}
    public record RepeatEl(Val items, Val source, Val count, String as, String indexAs, int columns, int dx, int dy,
                           int offsetX, int offsetY, Val offset, Val limit, Condition when, List<Element> elements) implements Element {
        public RepeatEl {
            as = as == null || as.isBlank() ? "item" : as;
            indexAs = indexAs == null || indexAs.isBlank() ? "index" : indexAs;
            if (columns < 1) throw new IllegalArgumentException("repeat columns must be >= 1: " + columns);
            elements = elements == null ? List.of() : List.copyOf(elements);
        }
        public RepeatEl(Val items, Val count, String as, String indexAs, int columns, int dx, int dy,
                        int offsetX, int offsetY, Val offset, Val limit, Condition when, List<Element> elements) {
            this(items, null, count, as, indexAs, columns, dx, dy, offsetX, offsetY, offset, limit, when, elements);
        }
    }
    public record WidgetEl(Widget widget) implements Element {
        public WidgetEl {
            if (widget == null) throw new IllegalArgumentException("Widget must not be null");
        }
        @Override public Condition when() { return widget.when(); }
    }

    private interface InputDef {
        Condition when();
        DialogInputSpec build(Map<String, Object> state, Player player);
    }

    private record TextInputDef(String key, Val label, int width, Val initial, int maxLength,
                                boolean labelVisible, Integer multilineMaxLines, Integer multilineHeight,
                                Condition when) implements InputDef {
        @Override public DialogInputSpec build(Map<String, Object> state, Player player) {
            return new DialogInputSpec.TextInput(key, componentOf(label, state, player), width,
                applyPapi(initial.asStr(state), player), maxLength, labelVisible, multilineMaxLines, multilineHeight);
        }
    }

    private record RangeInputDef(String key, Val label, int width, float start, float end, Float step,
                                 Val initial, String labelFormat, Condition when) implements InputDef {
        @Override public DialogInputSpec build(Map<String, Object> state, Player player) {
            Float resolvedInitial = initial == null ? null : parseNullableFloat(applyPapi(initial.asStr(state), player));
            return new DialogInputSpec.NumberRangeInput(key, componentOf(label, state, player), width, start, end,
                step, resolvedInitial, labelFormat);
        }
    }

    private record BoolInputDef(String key, Val label, Val initial, String onTrue, String onFalse,
                                Condition when) implements InputDef {
        @Override public DialogInputSpec build(Map<String, Object> state, Player player) {
            return new DialogInputSpec.BooleanInput(key, componentOf(label, state, player), resolveBool(initial, state, player),
                onTrue, onFalse);
        }
    }

    private record OptionDef(String id, Val display, boolean initial) {}

    private record SelectInputDef(String key, Val label, int width, boolean labelVisible,
                                  List<OptionDef> options, Condition when) implements InputDef {
        @Override public DialogInputSpec build(Map<String, Object> state, Player player) {
            List<DialogInputSpec.SingleOptionInput.OptionEntry> entries = new ArrayList<>(options.size());
            for (OptionDef option : options) {
                Component display = parseMultilineComponent(applyPapi(option.display().asStr(state), player));
                entries.add(new DialogInputSpec.SingleOptionInput.OptionEntry(option.id(), display, option.initial()));
            }
            return new DialogInputSpec.SingleOptionInput(key, componentOf(label, state, player), width, labelVisible, entries);
        }
    }

    private record ItemBodyDef(Material material, String customSpec, int amount, Val name, List<Val> lore, Val description,
                               int descriptionWidth, boolean showTooltip, boolean showDecorations,
                               int width, int height, Condition when) {
        ItemBodySpec build(Map<String, Object> state, Player player) {
            ItemStack item = null;
            if (customSpec != null && !customSpec.isBlank()) {
                item = CustomItemBridge.resolveCustomItem(customSpec, amount);
            }
            if (item == null) {
                item = createItemStack(material, amount);
            }
            if (name != null || lore != null) applyItemMeta(item, name, lore, state, player);
            Component desc = description == null ? null : parseMultilineComponent(applyPapi(description.asStr(state), player));
            return new ItemBodySpec(item, desc, descriptionWidth, showDecorations, showTooltip, width, height);
        }
    }

    private record ButtonDef(Val label, int width, Val action, Val tooltip, Condition when) {
        DialogButtonSpec build(Map<String, Object> state, Player player) {
            Component tip = tooltip == null ? null : parseMultilineComponent(applyPapi(tooltip.asStr(state), player));
            return new DialogButtonSpec(componentOf(label, state, player), tip, width, resolveAction(action, state, player));
        }
    }

    private record DialogTypeDef(String type, Val title, Val externalTitle, int submitColumns,
                                 Val exitLabel, int exitWidth, ButtonDef yes, ButtonDef no,
                                 List<String> dialogs, int buttonWidth,
                                 boolean canCloseWithEscape, boolean pause, DialogAfterAction afterAction) {
        void apply(PixelCanvas canvas, Map<String, Object> state, Player player) {
            if (title != null) canvas.setTitle(componentOf(title, state, player));
            if (externalTitle != null) canvas.setExternalTitle(componentOf(externalTitle, state, player));
            if (submitColumns > 0) canvas.setSubmitColumns(submitColumns);
            canvas.setCanCloseWithEscape(canCloseWithEscape);
            canvas.setPause(pause);
            canvas.setAfterAction(afterAction);
            Component exit = exitLabel == null ? null : componentOf(exitLabel, state, player);
            switch (type) {
                case "multi_action" -> canvas.setDialogType(DialogTypeSpec.MultiAction.of(submitColumns, exit, exitWidth));
                case "confirmation" -> canvas.setDialogType(new DialogTypeSpec.Confirmation(
                    yes.build(state, player), no.build(state, player)));
                case "dialog_list" -> canvas.setDialogType(new DialogTypeSpec.DialogList(
                    dialogs, List.of(), submitColumns, buttonWidth, exit, exitWidth));
                case "server_links" -> canvas.setDialogType(new DialogTypeSpec.ServerLinks(
                    submitColumns, buttonWidth, exit, exitWidth));
                default -> canvas.setDialogType(DialogTypeSpec.Notice.INSTANCE);
            }
        }
    }

    private record BreakpointPlan(int width, int height, boolean hideFooter, Element[] elements,
                                  List<InputDef> inputDefs, List<ItemBodyDef> itemDefs, List<ButtonDef> buttonDefs,
                                  DialogTypeDef dialogType) {}

    /** Reusable parameterized YAML action function invoked via {@code call:<name>(arg1, arg2)}. */
    public record MenuFunction(String name, List<String> params, String actions) {
        public MenuFunction {
            name = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            params = params == null ? List.of() : List.copyOf(params);
            actions = actions == null ? "" : actions;
        }
    }

    /** Typed command argument specification parsed from e.g. {@code command: "profile <target:player> [page:int]"}. */
    public record CommandArg(String name, String type, boolean required) {
        public CommandArg {
            name = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            type = (type == null || type.isBlank()) ? "string" : type.trim().toLowerCase(Locale.ROOT);
        }
    }

    /** Declarative zero-code event triggers for opening this menu automatically. */
    public record Triggers(
        boolean onFirstJoin,
        boolean onJoin,
        int onJoinDelayTicks,
        Set<Material> rightClickItems,
        String rightClickName,
        Set<String> keybinds
    ) {
        public Triggers(boolean onFirstJoin, boolean onJoin, int onJoinDelayTicks, Set<Material> rightClickItems, String rightClickName) {
            this(onFirstJoin, onJoin, onJoinDelayTicks, rightClickItems, rightClickName, Set.of());
        }
        public static final Triggers NONE = new Triggers(false, false, 20, Set.of(), null, Set.of());
        public boolean hasAny() {
            return onFirstJoin || onJoin
                || (rightClickItems != null && !rightClickItems.isEmpty())
                || (keybinds != null && !keybinds.isEmpty());
        }
    }

    private final String id;
    private final int width, height;
    private final boolean hideFooter;
    private final int refreshTicks;
    private final int enterTicks;
    private final int enterDurationTicks;
    private final String permission;
    private final boolean commandOpenable;
    private final String command;
    private final List<CommandArg> commandArgs;
    private final List<String> aliases;
    private final String commandDescription;
    private final String themeId;
    private final boolean themeLocked;
    private final String defaultClickSound;
    private final String defaultOpenSound;
    private final Set<String> persistKeys;
    private final boolean pauseMenu;
    private final boolean quickAction;
    private final Triggers triggers;
    private final Map<String, MenuFunction> functions;
    private final boolean closeOnDamage;
    private final boolean closeOnDeath;
    private final boolean reopenPrevious;
    private final String bedrockMode;
    private final Map<String, Object> stateDefaults;
    private final List<InlineSprite> inlineSprites;
    private final Element[] elements;
    private final List<InputDef> inputDefs;
    private final List<ItemBodyDef> itemDefs;
    private final List<ButtonDef> buttonDefs;
    private final Map<String, BreakpointPlan> breakpoints;
    private final BreakpointPlan rootPlan;

    private YamlMenu(String id, int w, int h, boolean hideFooter, int refreshTicks, int enterTicks, int enterDurationTicks,
                     String permission, boolean commandOpenable,
                     String command, List<CommandArg> commandArgs, List<String> aliases, String commandDescription,
                     String themeId, boolean themeLocked,
                     String defaultClickSound, String defaultOpenSound,
                     Set<String> persistKeys, boolean pauseMenu, boolean quickAction, Triggers triggers,
                     Map<String, MenuFunction> functions,
                     boolean closeOnDamage, boolean closeOnDeath, boolean reopenPrevious, String bedrockMode,
                     Map<String, Object> def, List<InlineSprite> sp, Element[] els,
                     List<InputDef> inputDefs, List<ItemBodyDef> itemDefs, List<ButtonDef> buttonDefs,
                     DialogTypeDef rootDialogType, Map<String, BreakpointPlan> breakpoints) {
        this.id = id; this.width = w; this.height = h; this.hideFooter = hideFooter; this.refreshTicks = refreshTicks;
        this.enterTicks = enterTicks; this.enterDurationTicks = enterDurationTicks;
        this.permission = permission; this.commandOpenable = commandOpenable;
        this.command = command; this.commandArgs = commandArgs == null ? List.of() : List.copyOf(commandArgs);
        this.aliases = aliases; this.commandDescription = commandDescription;
        this.themeId = themeId; this.themeLocked = themeLocked;
        this.defaultClickSound = defaultClickSound; this.defaultOpenSound = defaultOpenSound;
        this.persistKeys = persistKeys == null || persistKeys.isEmpty() ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(persistKeys));
        this.pauseMenu = pauseMenu;
        this.quickAction = quickAction;
        this.triggers = triggers == null ? Triggers.NONE : triggers;
        this.functions = functions == null || functions.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(functions));
        this.closeOnDamage = closeOnDamage;
        this.closeOnDeath = closeOnDeath;
        this.reopenPrevious = reopenPrevious;
        this.bedrockMode = (bedrockMode == null || bedrockMode.isBlank()) ? "auto" : bedrockMode.trim();
        this.stateDefaults = def; this.inlineSprites = sp; this.elements = els;
        this.inputDefs = inputDefs; this.itemDefs = itemDefs; this.buttonDefs = buttonDefs;
        this.rootPlan = new BreakpointPlan(w, h, hideFooter, els, inputDefs, itemDefs, buttonDefs, rootDialogType);
        this.breakpoints = breakpoints == null || breakpoints.isEmpty()
            ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(breakpoints));
    }

    public String id() { return id; }
    public int width() { return width; }
    public int height() { return height; }
    public boolean hideFooter() { return hideFooter; }
    public int refreshTicks() { return refreshTicks; }
    public int enterTicks() { return enterTicks; }
    public int enterDurationTicks() { return enterDurationTicks; }
    public String permission() { return permission; }
    public boolean commandOpenable() { return commandOpenable; }
    public boolean isCommandOpenable() { return commandOpenable; }
    public boolean publicMenu() { return commandOpenable; }
    public boolean isPublic() { return commandOpenable; }
    public String command() { return command; }
    public List<CommandArg> commandArgs() { return commandArgs; }
    public List<String> aliases() { return aliases; }
    public String commandDescription() { return commandDescription; }
    public String themeId() { return themeId; }
    public boolean themeLocked() { return themeLocked; }
    public String defaultClickSound() { return defaultClickSound; }
    public String defaultOpenSound() { return defaultOpenSound; }
    public Set<String> persistKeys() { return persistKeys; }
    public boolean pauseMenu() { return pauseMenu; }
    public boolean quickAction() { return quickAction; }
    public Triggers triggers() { return triggers; }
    public Map<String, MenuFunction> functions() { return functions; }
    public boolean closeOnDamage() { return closeOnDamage; }
    public boolean closeOnDeath() { return closeOnDeath; }
    public boolean reopenPrevious() { return reopenPrevious; }
    public String bedrockMode() { return bedrockMode; }
    public Map<String, Object> stateDefaults() { return stateDefaults; }

    /**
     * Expands a {@code fn(arg1, arg2)} invocation against this menu's {@code functions:} map.
     * Returns {@code null} if no matching function exists.
     */
    public String expandFunctionCall(String callSpec) {
        if (callSpec == null || callSpec.isBlank() || functions.isEmpty()) return null;
        String trimmed = callSpec.trim();
        int lp = trimmed.indexOf('(');
        String fnName;
        List<String> args = new ArrayList<>();
        if (lp < 0) {
            fnName = trimmed.toLowerCase(Locale.ROOT);
        } else {
            fnName = trimmed.substring(0, lp).trim().toLowerCase(Locale.ROOT);
            int rp = trimmed.lastIndexOf(')');
            String argBody = (rp > lp) ? trimmed.substring(lp + 1, rp) : trimmed.substring(lp + 1);
            args = splitCallArgs(argBody);
        }
        MenuFunction fn = functions.get(fnName);
        if (fn == null) return null;
        String body = fn.actions();
        List<String> params = fn.params();
        for (int i = 0; i < params.size(); i++) {
            String val = i < args.size() ? args.get(i) : "";
            body = body.replace("{" + params.get(i) + "}", val);
        }
        return body;
    }

    private static List<String> splitCallArgs(String body) {
        List<String> out = new ArrayList<>();
        if (body == null || body.isBlank()) return out;
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        int parenDepth = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < body.length()) cur.append(body.charAt(++i));
                else if (c == quote) quote = 0;
                else cur.append(c);
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                parenDepth++;
                cur.append(c);
            } else if (c == ')') {
                if (parenDepth > 0) parenDepth--;
                cur.append(c);
            } else if (c == ',' && parenDepth == 0) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        String last = cur.toString().trim();
        if (!last.isEmpty() || !out.isEmpty()) out.add(last);
        return out;
    }
    public boolean hasBreakpoints() { return !breakpoints.isEmpty(); }
    public boolean responsive() { return !breakpoints.isEmpty(); }
    public Set<String> breakpointIds() { return breakpoints.keySet(); }
    public String dialogType() { return rootPlan.dialogType().type(); }

    private BreakpointPlan planFor(String viewportKey) {
        if (!breakpoints.isEmpty()) {
            BreakpointPlan plan = breakpoints.get(viewportKey);
            if (plan == null) plan = breakpoints.get("compact");
            if (plan != null) return plan;
        }
        return rootPlan;
    }

    public int widthFor(DialogViewport viewport) {
        DialogViewport vp = viewport == null ? DialogViewport.defaultViewport() : viewport;
        return planFor(vp.id()).width();
    }

    public int heightFor(DialogViewport viewport) {
        DialogViewport vp = viewport == null ? DialogViewport.defaultViewport() : viewport;
        return planFor(vp.id()).height();
    }

    public boolean hideFooterFor(DialogViewport viewport) {
        DialogViewport vp = viewport == null ? DialogViewport.defaultViewport() : viewport;
        return planFor(vp.id()).hideFooter();
    }

    public static YamlMenu load(Path file) throws IOException {
        return load(file, Map.of());
    }

    public static YamlMenu load(Path file, Map<String, List<Map<?, ?>>> globalPartials) throws IOException {
        try (Reader r = Files.newBufferedReader(file)) {
            return load(r, file.getFileName().toString().replaceFirst("\\.ya?ml$", "").toLowerCase(Locale.ROOT), globalPartials);
        }
    }

    public static YamlMenu load(Reader reader, String fallbackId) {
        return load(reader, fallbackId, Map.of());
    }

    public static YamlMenu load(Reader reader, String fallbackId, Map<String, List<Map<?, ?>>> globalPartials) {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(reader);
        String rawId = cfg.getString("id", fallbackId), id = (rawId == null || rawId.isBlank()) ? fallbackId : rawId;
        String menuId = id.toLowerCase(Locale.ROOT);

        String rawTheme = cfg.getString("theme", null);
        String parsedTheme = rawTheme == null ? null : ThemePalette.normalizeId(rawTheme);
        String themeId = parsedTheme == null || parsedTheme.isEmpty() ? null : parsedTheme;
        boolean themeLocked = cfg.getBoolean("theme-locked", false);
        boolean responsive = cfg.getBoolean("responsive", false);
        boolean autoHeight = cfg.getBoolean("auto-height", false);

        Map<String, List<Map<?, ?>>> localTemplates =
            PartialExpander.parseLocalTemplates(cfg.getConfigurationSection("templates"));
        Map<String, List<Map<?, ?>>> partials = globalPartials == null ? Map.of() : globalPartials;

        Map<String, ConfigurationSection> breakpointSections = new LinkedHashMap<>();
        ConfigurationSection bpRoot = cfg.getConfigurationSection("breakpoints");
        if (bpRoot != null) {
            for (String rawKey : bpRoot.getKeys(false)) {
                if (rawKey == null) continue;
                String bpKey = rawKey.trim().toLowerCase(Locale.ROOT);
                if (bpKey.isEmpty()) continue;
                ConfigurationSection bpSec = bpRoot.getConfigurationSection(rawKey);
                if (bpSec == null) {
                    throw new IllegalArgumentException("Breakpoint '" + rawKey + "' must be a YAML mapping");
                }
                breakpointSections.put(bpKey, bpSec);
            }
        }

        int mw, mh;
        Object rootWidthRaw = cfg.get("width");
        Object rootHeightRaw = cfg.get("height");
        if (breakpointSections.isEmpty()) {
            mw = cfg.getInt("width", 680);
            mh = cfg.getInt("height", 340);
        } else {
            String refKey = breakpointSections.containsKey("compact") ? "compact" : breakpointSections.keySet().iterator().next();
            ConfigurationSection refSec = breakpointSections.get(refKey);
            int refW = breakpointWidth(refKey, refSec);
            int refH = breakpointHeight(refKey, refSec);
            validateBreakpointSize(refKey, refW, refH);
            mw = rootWidthRaw != null ? cfg.getInt("width", 680) : refW;
            mh = rootHeightRaw != null ? cfg.getInt("height", 340) : refH;
        }
        if (mw < 1 || mw > 992 || mh < 1 || mh > SpriteAtlas.MAX_CANVAS_HEIGHT) throw new IllegalArgumentException("Invalid menu size: " + mw + "x" + mh);

        Map<String, Object> defaults = new LinkedHashMap<>();
        Set<String> persistKeys = new LinkedHashSet<>();
        Object rawPersist = cfg.get("persist-keys");
        if (rawPersist == null) rawPersist = cfg.get("persist_keys");
        if (rawPersist instanceof Collection<?> col) {
            for (Object o : col) if (o != null && !String.valueOf(o).isBlank()) persistKeys.add(String.valueOf(o).trim());
        } else if (rawPersist != null) {
            for (String p : String.valueOf(rawPersist).split(",")) if (!p.isBlank()) persistKeys.add(p.trim());
        }
        ConfigurationSection sec = cfg.getConfigurationSection("state-defaults");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                Object val = sec.get(k);
                if (val instanceof ConfigurationSection nested && (nested.contains("value") || nested.contains("persist"))) {
                    if (nested.getBoolean("persist", false)) persistKeys.add(k);
                    defaults.put(k, nested.get("value"));
                } else {
                    defaults.put(k, val);
                }
            }
        }

        List<InlineSprite> sprites = InlineSpriteParser.parseInlineSprites(cfg);
        List<InputDef> inputDefs = List.copyOf(parseInputDefs(cfg));
        List<ItemBodyDef> itemDefs = List.copyOf(parseItemDefs(cfg));
        List<ButtonDef> submitDefs = List.copyOf(parseButtonDefs(cfg, "submit"));
        List<ButtonDef> buttonsDefs = List.copyOf(parseButtonDefs(cfg, "buttons"));
        List<ButtonDef> buttonDefs = concatButtonDefs(submitDefs, buttonsDefs);
        DialogTypeDef rootDialogType = parseDialogTypeDef(cfg, null);
        boolean rootHideFooter = cfg.getBoolean("hide-footer", true);

        List<Map<?, ?>> expandedRoot = PartialExpander.expand(cfg.getMapList("elements"), localTemplates, partials);
        DialogViewport rootVp = mw <= DialogTheme.COMPACT_WIDTH ? DialogViewport.COMPACT : DialogViewport.WIDE;
        List<Element> elems;
        Map<String, BreakpointPlan> breakpoints = new LinkedHashMap<>();

        if (!breakpointSections.isEmpty()) {
            LayoutCompiler.CompiledLayout rootCompiled = LayoutCompiler.compile(expandedRoot, mw, mh, rootVp);
            elems = parseElements(rootCompiled.elements(), mh, 0);
            for (Map.Entry<String, ConfigurationSection> entry : breakpointSections.entrySet()) {
                String bpKey = entry.getKey();
                ConfigurationSection bp = entry.getValue();
                int bw = breakpointWidth(bpKey, bp);
                DialogViewport bpVp = DialogViewport.parseOrNull(bpKey);
                if (bpVp == null) bpVp = bw <= DialogTheme.COMPACT_WIDTH ? DialogViewport.COMPACT : DialogViewport.WIDE;
                boolean bpHasHeight = bp.contains("height") && bp.get("height") != null;
                int provisionalBh = breakpointHeight(bpKey, bp);
                List<Map<?, ?>> bpExpanded = PartialExpander.expand(bp.getMapList("elements"), localTemplates, partials);
                LayoutCompiler.CompiledLayout bpCompiled = LayoutCompiler.compile(bpExpanded, bw, provisionalBh, bpVp);
                int bh = provisionalBh;
                if (autoHeight || (!bpHasHeight && usesLayoutContainers(bpExpanded))) {
                    int upper = bpVp == DialogViewport.WIDE ? DialogTheme.WIDE_HEIGHT : 248;
                    bh = Math.max(40, Math.min(upper, bpCompiled.contentBottomY() + 8));
                    bpCompiled = LayoutCompiler.compile(bpExpanded, bw, bh, bpVp);
                }
                validateBreakpointSize(bpKey, bw, bh);
                boolean bpHideFooter = bp.get("hide-footer") != null ? bp.getBoolean("hide-footer", rootHideFooter) : rootHideFooter;
                List<Element> bpElems = parseElements(bpCompiled.elements(), bh, 0);
                Element[] bpElementArr = bpElems.toArray(Element[]::new);
                List<InputDef> bpInputs = bp.contains("inputs") ? List.copyOf(parseInputDefs(bp)) : inputDefs;
                List<ItemBodyDef> bpItems = bp.contains("items") ? List.copyOf(parseItemDefs(bp)) : itemDefs;
                List<ButtonDef> bpButtons;
                boolean hasSubmit = bp.contains("submit"), hasButtons = bp.contains("buttons");
                if (hasSubmit || hasButtons) {
                    List<ButtonDef> bpSubmit = hasSubmit ? parseButtonDefs(bp, "submit") : submitDefs;
                    List<ButtonDef> bpButtonList = hasButtons ? parseButtonDefs(bp, "buttons") : buttonsDefs;
                    bpButtons = concatButtonDefs(bpSubmit, bpButtonList);
                } else {
                    bpButtons = buttonDefs;
                }
                DialogTypeDef bpDialogType = parseDialogTypeDef(bp, cfg);
                breakpoints.put(bpKey, new BreakpointPlan(bw, bh, bpHideFooter, bpElementArr, bpInputs, bpItems, bpButtons, bpDialogType));
            }
        } else if (responsive) {
            int compactH = resolveResponsiveHeight(cfg, "compact-height", expandedRoot,
                DialogTheme.COMPACT_WIDTH, DialogViewport.COMPACT, DialogTheme.COMPACT_HEIGHT, 264);
            int wideH = resolveResponsiveHeight(cfg, "wide-height", expandedRoot,
                DialogTheme.WIDE_WIDTH, DialogViewport.WIDE, DialogTheme.WIDE_HEIGHT, 288);
            LayoutCompiler.CompiledLayout compactCompiled = LayoutCompiler.compile(
                expandedRoot, DialogTheme.COMPACT_WIDTH, compactH, DialogViewport.COMPACT);
            LayoutCompiler.CompiledLayout wideCompiled = LayoutCompiler.compile(
                expandedRoot, DialogTheme.WIDE_WIDTH, wideH, DialogViewport.WIDE);
            List<Element> compactElems = parseElements(compactCompiled.elements(), compactH, 0);
            List<Element> wideElems = parseElements(wideCompiled.elements(), wideH, 0);
            breakpoints.put("compact", new BreakpointPlan(DialogTheme.COMPACT_WIDTH, compactH, rootHideFooter,
                compactElems.toArray(Element[]::new), inputDefs, itemDefs, buttonDefs, rootDialogType));
            breakpoints.put("wide", new BreakpointPlan(DialogTheme.WIDE_WIDTH, wideH, rootHideFooter,
                wideElems.toArray(Element[]::new), inputDefs, itemDefs, buttonDefs, rootDialogType));
            elems = compactElems;
            if (rootWidthRaw == null) mw = DialogTheme.COMPACT_WIDTH;
            if (rootHeightRaw == null) mh = compactH;
        } else {
            LayoutCompiler.CompiledLayout rootCompiled = LayoutCompiler.compile(expandedRoot, mw, mh, rootVp);
            elems = parseElements(rootCompiled.elements(), mh, 0);
        }
        Element[] elementArr = elems.toArray(Element[]::new);

        int rawRefresh = cfg.getInt("refresh-ticks", 0);
        int refresh = rawRefresh > 0 ? Math.max(5, rawRefresh) : 0;
        if (refresh == 0) {
            int minFrameTicks = minAnimatedFrameTicks(elementArr);
            for (BreakpointPlan plan : breakpoints.values()) {
                minFrameTicks = Math.min(minFrameTicks, minAnimatedFrameTicks(plan.elements()));
            }
            if (minFrameTicks != Integer.MAX_VALUE) refresh = Math.max(5, minFrameTicks);
        }
        int computedEnterDuration = maxEnterFrameTick(elementArr, 0);
        for (BreakpointPlan plan : breakpoints.values()) {
            computedEnterDuration = Math.max(computedEnterDuration, maxEnterFrameTick(plan.elements(), 0));
        }
        int rawEnterDuration = cfg.getInt("enter-duration", 0);
        int enterDuration = rawEnterDuration > 0
            ? Math.min(120, rawEnterDuration)
            : Math.min(120, computedEnterDuration);
        int rawEnterTicks = cfg.getInt("enter-ticks", 0);
        int enterTicks = enterDuration > 0
            ? (rawEnterTicks > 0 ? Math.clamp(rawEnterTicks, 2, 20) : 2)
            : 0;
        String rawPermission = cfg.getString("permission", null);
        String permission = rawPermission == null || rawPermission.isBlank() ? null : rawPermission.trim();
        boolean commandOpenable = true;
        if (cfg.contains("command-openable")) commandOpenable = cfg.getBoolean("command-openable", true);
        else if (cfg.contains("public")) commandOpenable = cfg.getBoolean("public", true);
        String rawCommand = cfg.getString("command", null);
        String command = parseCommandBase(rawCommand);
        List<CommandArg> commandArgs = parseCommandArgs(rawCommand);
        List<String> aliases = parseAliases(cfg.get("aliases"), command);
        String rawCommandDescription = cfg.getString("command-description", null);
        String commandDescription = rawCommandDescription == null || rawCommandDescription.isBlank()
            ? "Opens the " + menuId + " DialogUI menu" : rawCommandDescription.trim();
        String defaultClickSound = firstNonBlank(cfg.getString("default-click-sound"), cfg.getString("click-sound"));
        String defaultOpenSound = firstNonBlank(cfg.getString("default-open-sound"), cfg.getString("open-sound"));
        boolean pauseMenu = cfg.getBoolean("pause-menu", cfg.getBoolean("pause_menu", false));
        boolean quickAction = cfg.getBoolean("quick-action", cfg.getBoolean("quick_action", cfg.getBoolean("quick-actions", false)));
        Triggers triggers = parseTriggers(cfg.getConfigurationSection("triggers"));
        Map<String, MenuFunction> functions = parseFunctions(cfg.getConfigurationSection("functions"));
        boolean closeOnDamage = cfg.getBoolean("close-on-damage", cfg.getBoolean("close_on_damage", false));
        boolean closeOnDeath = cfg.getBoolean("close-on-death", cfg.getBoolean("close_on_death", false));
        boolean reopenPrevious = cfg.getBoolean("reopen-previous", cfg.getBoolean("reopen_previous", false));
        String bedrockMode = cfg.getString("bedrock", "auto");
        return new YamlMenu(menuId, mw, mh, rootHideFooter, refresh, enterTicks, enterDuration,
            permission, commandOpenable, command, commandArgs, aliases, commandDescription, themeId, themeLocked,
            defaultClickSound, defaultOpenSound, persistKeys, pauseMenu, quickAction, triggers,
            functions, closeOnDamage, closeOnDeath, reopenPrevious, bedrockMode,
            defaults, sprites, elementArr, inputDefs, itemDefs, buttonDefs, rootDialogType, breakpoints);
    }

    private static String parseCommandBase(String raw) {
        String norm = normalizeCommandToken(raw);
        if (norm == null) return null;
        int sp = norm.indexOf(' ');
        return sp > 0 ? norm.substring(0, sp).trim() : norm;
    }

    private static List<CommandArg> parseCommandArgs(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String trimmed = raw.trim();
        while (trimmed.startsWith("/")) trimmed = trimmed.substring(1).trim();
        int sp = trimmed.indexOf(' ');
        if (sp < 0) return List.of();
        String rest = trimmed.substring(sp + 1).trim();
        if (rest.isEmpty()) return List.of();
        List<CommandArg> out = new ArrayList<>();
        for (String tok : rest.split("\\s+")) {
            if (tok.length() < 3) continue;
            boolean req = tok.startsWith("<") && tok.endsWith(">");
            boolean opt = tok.startsWith("[") && tok.endsWith("]");
            if (!req && !opt) continue;
            String inner = tok.substring(1, tok.length() - 1).trim();
            if (inner.isEmpty()) continue;
            int colon = inner.indexOf(':');
            String name = colon > 0 ? inner.substring(0, colon).trim() : inner;
            String type = colon > 0 ? inner.substring(colon + 1).trim() : "string";
            if (!name.isEmpty()) out.add(new CommandArg(name, type, req));
        }
        return List.copyOf(out);
    }

    private static Map<String, MenuFunction> parseFunctions(ConfigurationSection sec) {
        if (sec == null) return Map.of();
        Map<String, MenuFunction> out = new LinkedHashMap<>();
        for (String fnName : sec.getKeys(false)) {
            if (fnName == null || fnName.isBlank()) continue;
            String key = fnName.trim().toLowerCase(Locale.ROOT);
            Object raw = sec.get(fnName);
            if (raw instanceof ConfigurationSection sub) {
                List<String> params = new ArrayList<>();
                Object rawParams = sub.get("params");
                if (rawParams instanceof Collection<?> col) {
                    for (Object p : col) if (p != null && !String.valueOf(p).isBlank()) params.add(String.valueOf(p).trim());
                } else if (rawParams != null) {
                    for (String p : String.valueOf(rawParams).split(",")) if (!p.isBlank()) params.add(p.trim());
                }
                Object rawAct = sub.get("actions") != null ? sub.get("actions") : sub.get("action");
                String actions;
                if (rawAct instanceof Collection<?> col) {
                    List<String> parts = new ArrayList<>();
                    for (Object a : col) if (a != null && !String.valueOf(a).isBlank()) parts.add(String.valueOf(a).trim());
                    actions = String.join(";", parts);
                } else {
                    actions = rawAct == null ? "" : String.valueOf(rawAct).trim();
                }
                out.put(key, new MenuFunction(key, params, actions));
            } else if (raw != null) {
                out.put(key, new MenuFunction(key, List.of(), String.valueOf(raw).trim()));
            }
        }
        return out;
    }

    private static Triggers parseTriggers(ConfigurationSection sec) {
        if (sec == null) return Triggers.NONE;
        boolean onFirstJoin = sec.getBoolean("on-first-join", sec.getBoolean("on_first_join", false));
        boolean onJoin = sec.getBoolean("on-join", sec.getBoolean("on_join", false));
        int delay = Math.max(0, sec.getInt("on-join-delay-ticks", sec.getInt("delay-ticks", 20)));
        Object rawItem = sec.get("right-click-item");
        if (rawItem == null) rawItem = sec.get("right_click_item");
        if (rawItem == null) rawItem = sec.get("right-click-items");
        Set<Material> items = new LinkedHashSet<>();
        if (rawItem instanceof Collection<?> col) {
            for (Object o : col) {
                if (o == null) continue;
                Material m = Material.matchMaterial(String.valueOf(o).trim());
                if (m != null) items.add(m);
            }
        } else if (rawItem != null) {
            for (String part : String.valueOf(rawItem).split(",")) {
                if (part.isBlank()) continue;
                Material m = Material.matchMaterial(part.trim());
                if (m != null) items.add(m);
            }
        }
        String rcName = firstNonBlank(sec.getString("right-click-name"), sec.getString("right_click_name"));
        Object rawKeys = sec.get("key") != null ? sec.get("key") : (sec.get("keys") != null ? sec.get("keys") : sec.get("keybind"));
        Set<String> keybinds = new LinkedHashSet<>();
        if (rawKeys instanceof Collection<?> col) {
            for (Object o : col) if (o != null && !String.valueOf(o).isBlank()) keybinds.add(String.valueOf(o).trim().toLowerCase(Locale.ROOT));
        } else if (rawKeys != null) {
            for (String p : String.valueOf(rawKeys).split(",")) if (!p.isBlank()) keybinds.add(p.trim().toLowerCase(Locale.ROOT));
        }
        return new Triggers(onFirstJoin, onJoin, delay,
            items.isEmpty() ? Set.of() : Collections.unmodifiableSet(items),
            rcName,
            keybinds.isEmpty() ? Set.of() : Collections.unmodifiableSet(keybinds));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private static boolean usesLayoutContainers(List<Map<?, ?>> elements) {
        if (elements == null) return false;
        for (Map<?, ?> el : elements) {
            if (el == null) continue;
            String type = str(el, "type", "sprite").trim().toLowerCase(Locale.ROOT);
            switch (type) {
                case "spacer", "column", "vstack", "stack", "row", "hstack", "grid", "card" -> { return true; }
                default -> {}
            }
        }
        return false;
    }

    private static int resolveResponsiveHeight(ConfigurationSection cfg, String heightKey,
                                               List<Map<?, ?>> elements, int width, DialogViewport vp,
                                               int defaultHeight, int maxHeight) {
        LayoutCompiler.CompiledLayout provisional = LayoutCompiler.compile(elements, width, defaultHeight, vp);
        int height;
        if (cfg.contains(heightKey) && cfg.get(heightKey) != null) {
            height = cfg.getInt(heightKey, defaultHeight);
        } else {
            height = Math.max(48, Math.min(maxHeight, provisional.contentBottomY() + 6));
        }
        validateBreakpointSize(vp.id(), width, height);
        return height;
    }

    private static int breakpointWidth(String key, ConfigurationSection sec) {
        int def = switch (key) {
            case "compact" -> 348;
            case "wide" -> 552;
            default -> 680;
        };
        return sec.getInt("width", def);
    }

    private static int breakpointHeight(String key, ConfigurationSection sec) {
        int def = switch (key) {
            case "compact" -> 224;
            case "wide" -> 288;
            default -> 340;
        };
        return sec.getInt("height", def);
    }

    private static void validateBreakpointSize(String key, int w, int h) {
        if (w < 1 || w > 992 || h < 1 || h > SpriteAtlas.MAX_CANVAS_HEIGHT) {
            throw new IllegalArgumentException("Invalid breakpoint size for '" + key + "': " + w + "x" + h);
        }
    }

    private static List<ButtonDef> concatButtonDefs(List<ButtonDef> first, List<ButtonDef> second) {
        if (first.isEmpty()) return List.copyOf(second);
        if (second.isEmpty()) return List.copyOf(first);
        List<ButtonDef> out = new ArrayList<>(first.size() + second.size());
        out.addAll(first);
        out.addAll(second);
        return List.copyOf(out);
    }

    private static String normalizeCommandToken(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int i = 0;
        while (i < s.length() && s.charAt(i) == '/') i++;
        s = s.substring(i).trim();
        if (s.isEmpty()) return null;
        return s.toLowerCase(Locale.ROOT);
    }

    private static List<String> parseAliases(Object raw, String primary) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw instanceof Collection<?> col) {
            for (Object o : col) {
                if (o != null) parseAliasText(String.valueOf(o), primary, out);
            }
        } else if (raw != null) {
            parseAliasText(String.valueOf(raw), primary, out);
        }
        return List.copyOf(out);
    }

    private static void parseAliasText(String raw, String primary, Set<String> out) {
        int start = 0;
        int len = raw.length();
        for (int i = 0; i <= len; i++) {
            if (i == len || raw.charAt(i) == ',') {
                String normalized = normalizeCommandToken(raw.substring(start, i));
                if (normalized != null && !normalized.equals(primary)) out.add(normalized);
                start = i + 1;
            }
        }
    }

    private static List<Element> parseElements(List<Map<?, ?>> list, int mh, int depth) {
        if (depth > MAX_REPEAT_DEPTH) {
            throw new IllegalArgumentException("repeat nesting exceeds max depth " + MAX_REPEAT_DEPTH);
        }
        List<Element> elems = new ArrayList<>();
        for (Map<?, ?> m : list) {
            Condition c = Condition.parse(str(m, "when", null));
            Val xVal = Val.of(str(m, "x", "0"), 1, 0, false);
            Val y = Val.of(str(m, "y", "0"), 1, 0, false);
            if (!y.dyn() && (y.intVal() < 0 || y.intVal() >= mh)) throw new IllegalArgumentException("Element Y out of range: " + y.intVal());
            int enterDelay = Math.max(0, num(m, "enter-delay", 0));
            int beforeCount = elems.size();
            switch (str(m, "type", "sprite").toLowerCase(Locale.ROOT)) {
                case "sprite" -> {
                    List<String> frames = stringList(m, "frames");
                    int[] tintFrames = colorList(m, "tint-frames", "color-frames");
                    int frameTicks = Math.max(1, num(m, "frame-ticks", 10));
                    LoopMode loop = DialogAnimations.parseLoopMode(str(m, "loop", "loop"));
                    ShaderEffect effect = ShaderEffect.parse(str(m, "effect", null));
                    elems.add(new SpriteEl(Val.of(str(m, "sprite", ""), 0, 0, false), xVal, y,
                        Val.of(str(m, "tint", "#FFFFFF"), 2, 0xFFFFFF, false), c, frames, tintFrames, frameTicks, loop, effect));
                }
                case "text" -> {
                    int[] tintFrames = colorList(m, "tint-frames", "color-frames");
                    int frameTicks = Math.max(1, num(m, "frame-ticks", 10));
                    LoopMode loop = DialogAnimations.parseLoopMode(str(m, "loop", "loop"));
                    boolean micro = bool(m, "micro", false);
                    boolean large = !micro && (bool(m, "large", false)
                        || "large".equalsIgnoreCase(str(m, "size", ""))
                        || num(m, "scale", 1) >= 2);
                    int lineHeight = num(m, "line-height", micro ? 7 : (large ? 18 : 10));
                    if (lineHeight < 1) throw new IllegalArgumentException("Text line-height must be >= 1: " + lineHeight);
                    int maxLines = num(m, "max-lines", 0);
                    if (maxLines < 0) throw new IllegalArgumentException("Text max-lines must be >= 0: " + maxLines);
                    boolean shadowExplicit = m.containsKey("shadow") && m.get("shadow") != null;
                    int typewriterChars = parseTypewriterChars(m.get("typewriter"));
                    String customFont = str(m, "font", null);
                    String elId = str(m, "id", null);
                    ShaderEffect effect = ShaderEffect.parse(str(m, "effect", null));
                    elems.add(new TextEl(Val.of(str(m, "text", ""), 0, 0, false), xVal, y,
                        Val.of(str(m, "color", "#F4F6FA"), 2, 0xF4F6FA, false), PixelCanvas.Align.valueOf(str(m, "align", "left").toUpperCase(Locale.ROOT)),
                        micro, Val.of(str(m, "bold", "false"), 3, 0, false), Val.of(str(m, "shadow", "true"), 3, 0, true),
                        num(m, "max-width", 0), c, tintFrames, frameTicks, loop,
                        bool(m, "wrap", false), lineHeight, maxLines, shadowExplicit, large, typewriterChars, customFont, elId, effect));
                }
                case "bar" -> {
                    if (m.get("width") != null) {
                        elems.add(parseSmoothBar(m, xVal, y, c, true));
                    } else {
                        Val total = Val.of(str(m, "total", "10"), 1, 10, false);
                        if (!total.dyn() && total.intVal() < 1) throw new IllegalArgumentException("Invalid bar total: " + total.raw());
                        elems.add(new BarEl(xVal, y, Val.of(str(m, "value", "0"), 1, 0, false), total, Val.of(str(m, "tint", "#FFFFFF"), 2, 0xFFFFFF, false), c));
                    }
                }
                case "smooth_bar" -> elems.add(parseSmoothBar(m, xVal, y, c, false));
                case "nine_slice", "nineslice" -> {
                    String spriteRaw = str(m, "sprite", null);
                    if (spriteRaw == null || spriteRaw.isBlank()) spriteRaw = str(m, "nine-slice", null);
                    if (spriteRaw == null || spriteRaw.isBlank()) spriteRaw = str(m, "nine_slice", null);
                    if (spriteRaw == null || spriteRaw.isBlank()) spriteRaw = str(m, "id", "");
                    Val nsWidth = Val.of(str(m, "width", "16"), 1, 16, false);
                    Val nsHeight = Val.of(str(m, "height", "16"), 1, 16, false);
                    if (!nsWidth.dyn() && nsWidth.intVal() < 1) throw new IllegalArgumentException("Invalid nine-slice width: " + nsWidth.raw());
                    if (!nsHeight.dyn() && nsHeight.intVal() < 1) throw new IllegalArgumentException("Invalid nine-slice height: " + nsHeight.raw());
                    elems.add(new NineSliceEl(Val.of(spriteRaw, 0, 0, false), xVal, y, nsWidth, nsHeight,
                        Val.of(str(m, "tint", "#FFFFFF"), 2, 0xFFFFFF, false), c));
                }
                case "hitbox" -> { int hw = num(m, "width", 0), hh = num(m, "height", 0); if (hw < 0 || hh < 0) throw new IllegalArgumentException("Invalid hitbox: " + hw + "x" + hh);
                    String compiledHitAction = ActionRules.compileOnClick(m.get("on-click"), str(m, "action", "noop"),
                        "hit_" + str(m, "x", "0") + "_" + str(m, "y", "0"));
                    Val action = Val.of(compiledHitAction, 0, 0, false);
                    if (!action.dyn() && action.raw().length() >= 9 && action.raw().regionMatches(true, 0, "open_url:", 0, 9)) {
                        PixelCanvas.validateHttpUrl(action.raw().substring(9));
                    }
                    Val tooltip = m.get("tooltip") == null ? null : Val.of(str(m, "tooltip", ""), 0, 0, false);
                    elems.add(new HitboxEl(Val.of(str(m, "sprite", hw > 0 && hh > 0 ? ("hit_" + hw + "x" + hh) : ""), 0, 0, false), hw, hh,
                        Val.of(str(m, "x", "0"), 1, 0, false), y, action, c, tooltip)); }
                case "player_head" -> {
                    elems.add(new PlayerHeadEl(
                        Val.of(str(m, "player", "{player}"), 0, 0, false),
                        Val.of(str(m, "uuid", ""), 0, 0, false),
                        Val.of(str(m, "hat", "true"), 3, 0, true),
                        Val.of(str(m, "x", "0"), 1, 0, false), y, c));
                }
                case "atlas_sprite" -> {
                    Val sprite = Val.of(str(m, "sprite", ""), 0, 0, false);
                    if (!sprite.dyn() && sprite.raw().trim().isEmpty()) {
                        throw new IllegalArgumentException("Atlas sprite element requires a non-blank 'sprite'");
                    }
                    elems.add(new AtlasSpriteEl(
                        Val.of(str(m, "atlas", ""), 0, 0, false), sprite,
                        Val.of(str(m, "x", "0"), 1, 0, false), y, c));
                }
                case "repeat" -> {
                    Val items = null;
                    Object itemsRaw = m.get("items");
                    if (itemsRaw != null) {
                        if (itemsRaw instanceof List<?> il) {
                            StringBuilder sb = new StringBuilder();
                            boolean first = true;
                            for (Object o : il) {
                                if (o == null) continue;
                                if (!first) sb.append(',');
                                sb.append(o);
                                first = false;
                            }
                            items = Val.of(sb.toString(), 0, 0, false);
                        } else {
                            items = Val.of(String.valueOf(itemsRaw), 0, 0, false);
                        }
                    }
                    String sourceRaw = str(m, "source", null);
                    Val source = (sourceRaw == null || sourceRaw.isBlank()) ? null : Val.of(sourceRaw.trim(), 0, 0, false);
                    Val count = Val.of(str(m, "count", "0"), 1, 0, false);
                    String as = str(m, "as", "item");
                    if (as == null || as.isBlank()) as = "item";
                    String indexAs = str(m, "index-as", "index");
                    if (indexAs == null || indexAs.isBlank()) indexAs = "index";
                    int columns = num(m, "columns", 1);
                    if (columns < 1) throw new IllegalArgumentException("repeat columns must be >= 1: " + columns);
                    int dx = num(m, "dx", 0);
                    int dy = num(m, "dy", 0);
                    int offsetX = num(m, "offset-x", 0);
                    int offsetY = num(m, "offset-y", 0);
                    Val offset = Val.of(str(m, "offset", "0"), 1, 0, false);
                    Val limit = Val.of(str(m, "limit", String.valueOf(MAX_REPEAT_ITEMS)), 1, MAX_REPEAT_ITEMS, false);
                    Object childRaw = m.get("elements");
                    List<Map<?, ?>> childMaps = new ArrayList<>();
                    if (childRaw instanceof List<?> childList) {
                        for (Object o : childList) {
                            if (o instanceof Map<?, ?> mm) childMaps.add(mm);
                            else throw new IllegalArgumentException("repeat elements must be maps");
                        }
                    } else if (childRaw != null) {
                        throw new IllegalArgumentException("repeat elements must be a list");
                    }
                    List<Element> childEls = parseElements(childMaps, mh, depth + 1);
                    elems.add(new RepeatEl(items, source, count, as, indexAs, columns, dx, dy, offsetX, offsetY,
                        offset, limit, c, childEls));
                }
                case "box" -> elems.add(new WidgetEl(ThemedBoxWidget.parse(m, mh)));
                case "button" -> elems.add(new WidgetEl(ButtonWidget.parse(m, mh)));
                case "divider" -> elems.add(new WidgetEl(DividerWidget.parse(m, mh)));
                case "dropdown" -> elems.add(new WidgetEl(DropdownWidget.parse(m, mh)));
                case "toggle" -> elems.add(new WidgetEl(ToggleWidget.parse(m, mh)));
                case "stepper" -> elems.add(new WidgetEl(StepperWidget.parse(m, mh)));
                case "slider" -> elems.add(new WidgetEl(SliderWidget.parse(m, mh)));
                case "graph", "skill_tree" -> elems.add(new WidgetEl(GraphWidget.parse(m, mh)));
                case "segmented" -> elems.add(new WidgetEl(SegmentedWidget.parse(m, mh)));
                case "checkbox" -> elems.add(new WidgetEl(CheckboxWidget.parse(m, mh)));
                case "radio" -> elems.add(new WidgetEl(RadioWidget.parse(m, mh)));
                case "tabs" -> elems.add(new WidgetEl(TabsWidget.parse(m, mh)));
                case "accordion" -> {
                    Object childRaw = m.get("elements");
                    List<Map<?, ?>> childMaps = new ArrayList<>();
                    if (childRaw instanceof List<?> childList) {
                        for (Object o : childList) {
                            if (o instanceof Map<?, ?> mm) childMaps.add(mm);
                            else throw new IllegalArgumentException("accordion elements must be maps");
                        }
                    } else if (childRaw != null) {
                        throw new IllegalArgumentException("accordion elements must be a list");
                    }
                    List<Element> childEls = parseElements(childMaps, mh, depth + 1);
                    elems.add(new WidgetEl(AccordionWidget.parse(m, mh, childEls)));
                }
                case "pager" -> elems.add(new WidgetEl(PagerWidget.parse(m, mh)));
                case "modal" -> elems.add(new WidgetEl(ModalWidget.parse(m, mh)));
                case "toast" -> elems.add(new WidgetEl(ToastWidget.parse(m, mh)));
                case "item_slot" -> elems.add(new WidgetEl(ItemSlotWidget.parseSlot(m, mh)));
                case "item_grid" -> {
                    for (Widget w : ItemSlotWidget.parseGridWidgets(m, mh)) elems.add(new WidgetEl(w));
                }
                case "scroll_list" -> elems.add(new WidgetEl(ScrollListWidget.parse(m, mh)));
                case "radial_ring" -> elems.add(new WidgetEl(RadialRingWidget.parse(m, mh)));
                case "sparkline" -> elems.add(new WidgetEl(SparklineWidget.parse(m, mh)));
                case "radar_chart" -> elems.add(new WidgetEl(RadarChartWidget.parse(m, mh)));
                case "map_view" -> elems.add(new WidgetEl(MapViewWidget.parse(m, mh)));
            }
            if (enterDelay > 0) {
                for (int k = beforeCount; k < elems.size(); k++) {
                    elems.set(k, new DelayedEl(enterDelay, elems.get(k)));
                }
            }
            String elementId = str(m, "id", null);
            String elType = str(m, "type", "sprite").toLowerCase(Locale.ROOT);
            boolean wrapId = elementId != null && !elementId.isBlank()
                && !((elType.equals("nine_slice") || elType.equals("nineslice"))
                    && m.get("sprite") == null && m.get("nine-slice") == null && m.get("nine_slice") == null);
            if (wrapId) {
                for (int k = beforeCount; k < elems.size(); k++) {
                    elems.set(k, new IdentifiedEl(elementId.trim(), elems.get(k)));
                }
            }
        }
        return elems;
    }

    private static int parseTypewriterChars(Object raw) {
        if (raw == null) return 0;
        if (raw instanceof Boolean b) return b ? 2 : 0;
        if (raw instanceof Number n) return Math.max(0, n.intValue());
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || "false".equals(s) || "0".equals(s)) return 0;
        if ("true".equals(s)) return 2;
        try { return Math.max(0, Integer.parseInt(s)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static int maxEnterFrameTick(Element[] elements, int inheritedDelay) {
        int max = 0;
        for (Element el : elements) {
            if (el instanceof IdentifiedEl idEl) {
                max = Math.max(max, maxEnterFrameTick(new Element[]{idEl.inner()}, inheritedDelay));
            } else if (el instanceof DelayedEl d) {
                int combined = inheritedDelay + d.enterDelay();
                max = Math.max(max, combined);
                max = Math.max(max, maxEnterFrameTick(new Element[]{d.inner()}, combined));
            } else if (el instanceof TextEl t && t.typewriterChars() > 0) {
                String raw = t.text() == null || t.text().raw() == null ? "" : t.text().raw();
                int estLen = t.text() != null && t.text().dyn() ? Math.max(raw.length(), 48) : raw.length();
                max = Math.max(max, DialogAnimations.typewriterFrames(estLen, inheritedDelay, t.typewriterChars()));
            } else if (el instanceof RepeatEl r) {
                max = Math.max(max, maxEnterFrameTick(r.elements().toArray(Element[]::new), inheritedDelay));
            } else if (el instanceof WidgetEl we && we.widget() instanceof AccordionWidget acc) {
                max = Math.max(max, maxEnterFrameTick(acc.children().toArray(Element[]::new), inheritedDelay));
            }
        }
        return max;
    }

    private static int minAnimatedFrameTicks(Element[] elements) {
        int min = Integer.MAX_VALUE;
        for (Element el : elements) {
            if (el instanceof IdentifiedEl idEl) min = Math.min(min, minAnimatedFrameTicks(new Element[]{idEl.inner()}));
            else if (el instanceof DelayedEl d) min = Math.min(min, minAnimatedFrameTicks(new Element[]{d.inner()}));
            else if (el instanceof SpriteEl s && s.animated()) min = Math.min(min, s.frameTicks());
            else if (el instanceof TextEl t && t.animated()) min = Math.min(min, t.frameTicks());
            else if (el instanceof RepeatEl r) min = Math.min(min, minAnimatedFrameTicks(r.elements().toArray(Element[]::new)));
            else if (el instanceof WidgetEl we && we.widget() instanceof AccordionWidget acc)
                min = Math.min(min, minAnimatedFrameTicks(acc.children().toArray(Element[]::new)));
        }
        return min;
    }

    private static List<InputDef> parseInputDefs(ConfigurationSection cfg) {
        List<InputDef> defs = new ArrayList<>();
        for (Map<?, ?> m : cfg.getMapList("inputs")) {
            String type = str(m, "type", "").trim().toLowerCase(Locale.ROOT);
            String key = str(m, "key", null);
            DialogInputSpec.validateKey(key);
            Condition when = Condition.parse(str(m, "when", null));
            switch (type) {
                case "text" -> {
                    Val label = Val.of(str(m, "label", key), 0, 0, false);
                    int width = num(m, "width", 200);
                    if (width < 1 || width > 1024) throw new IllegalArgumentException("TextInput width must be in [1,1024]: " + width);
                    Val initial = Val.of(str(m, "initial", ""), 0, 0, false);
                    int maxLength = m.containsKey("max-length") ? num(m, "max-length", 32) : num(m, "max_length", 32);
                    if (maxLength < 1) throw new IllegalArgumentException("TextInput maxLength must be >= 1: " + maxLength);
                    boolean labelVisible = m.containsKey("label-visible")
                        ? bool(m, "label-visible", true) : bool(m, "label_visible", true);
                    Integer multilineMaxLines = null, multilineHeight = null;
                    if (m.containsKey("multiline")) {
                        Object mv = m.get("multiline");
                        if (mv instanceof Boolean b) {
                            if (b) multilineHeight = 64;
                        } else if (mv instanceof Map<?, ?> mm) {
                            multilineMaxLines = mm.containsKey("max-lines") ? optInt(mm, "max-lines") : optInt(mm, "max_lines");
                            multilineHeight = optInt(mm, "height");
                        } else if (mv != null && Boolean.parseBoolean(String.valueOf(mv).trim())) {
                            multilineHeight = 64;
                        }
                    } else {
                        multilineMaxLines = optInt(m, "multiline-max-lines");
                        multilineHeight = optInt(m, "multiline-height");
                    }
                    if (multilineMaxLines != null && multilineMaxLines < 1) {
                        throw new IllegalArgumentException("TextInput multilineMaxLines must be >= 1: " + multilineMaxLines);
                    }
                    if (multilineHeight != null && (multilineHeight < 1 || multilineHeight > 512)) {
                        throw new IllegalArgumentException("TextInput multilineHeight must be in [1,512]: " + multilineHeight);
                    }
                    defs.add(new TextInputDef(key, label, width, initial, maxLength, labelVisible,
                        multilineMaxLines, multilineHeight, when));
                }
                case "range", "slider", "number_range" -> {
                    Val label = Val.of(str(m, "label", key), 0, 0, false);
                    int width = num(m, "width", 200);
                    if (width < 1 || width > 1024) throw new IllegalArgumentException("NumberRangeInput width must be in [1,1024]: " + width);
                    float start = floatField(m, "min", "start", 0f);
                    float end = floatField(m, "max", "end", 100f);
                    if (!Float.isFinite(start) || !Float.isFinite(end) || start > end) {
                        throw new IllegalArgumentException("NumberRangeInput start must be <= end: " + start + " > " + end);
                    }
                    Float step = optFloatField(m, "step");
                    if (step != null && (!Float.isFinite(step) || step <= 0f)) {
                        throw new IllegalArgumentException("NumberRangeInput step must be finite and > 0: " + step);
                    }
                    Val initial = m.get("initial") == null ? null : Val.of(str(m, "initial", ""), 0, 0, false);
                    String labelFormat = m.containsKey("label-format")
                        ? str(m, "label-format", "options.generic_value")
                        : str(m, "label_format", "options.generic_value");
                    if (labelFormat == null || labelFormat.isBlank()) labelFormat = "options.generic_value";
                    defs.add(new RangeInputDef(key, label, width, start, end, step, initial, labelFormat, when));
                }
                case "boolean", "toggle" -> {
                    Val label = Val.of(str(m, "label", key), 0, 0, false);
                    Val initial = Val.of(str(m, "initial", "false"), 3, 0, false);
                    String onTrue = m.containsKey("on-true") ? str(m, "on-true", "true") : str(m, "on_true", "true");
                    String onFalse = m.containsKey("on-false") ? str(m, "on-false", "false") : str(m, "on_false", "false");
                    defs.add(new BoolInputDef(key, label, initial, onTrue, onFalse, when));
                }
                case "select", "option", "single_option" -> {
                    Val label = Val.of(str(m, "label", key), 0, 0, false);
                    int width = num(m, "width", 200);
                    if (width < 1 || width > 1024) throw new IllegalArgumentException("SingleOptionInput width must be in [1,1024]: " + width);
                    boolean labelVisible = m.containsKey("label-visible")
                        ? bool(m, "label-visible", true) : bool(m, "label_visible", true);
                    Object optsRaw = m.get("options");
                    if (!(optsRaw instanceof List<?> optsList) || optsList.isEmpty()) {
                        throw new IllegalArgumentException("Select input '" + key + "' requires a non-empty 'options' list");
                    }
                    List<OptionDef> options = new ArrayList<>(optsList.size());
                    int initialCount = 0;
                    for (Object o : optsList) {
                        if (o == null) throw new IllegalArgumentException("Select input '" + key + "' option must not be null");
                        String id;
                        Val display;
                        boolean initial;
                        if (o instanceof Map<?, ?> om) {
                            id = str(om, "id", null);
                            if (id == null || id.isBlank()) {
                                throw new IllegalArgumentException("Select input option requires a non-blank 'id'");
                            }
                            Object displayRaw = om.get("display");
                            if (displayRaw == null) displayRaw = om.get("label");
                            display = Val.of(displayRaw == null ? id : String.valueOf(displayRaw), 0, 0, false);
                            initial = bool(om, "initial", false);
                        } else if (o instanceof String s) {
                            id = s;
                            if (id.isBlank()) throw new IllegalArgumentException("Select input option id must not be blank");
                            display = Val.of(id, 0, 0, false);
                            initial = false;
                        } else {
                            throw new IllegalArgumentException("Select input option must be a map or string: " + o);
                        }
                        if (initial) initialCount++;
                        options.add(new OptionDef(id, display, initial));
                    }
                    if (initialCount > 1) {
                        throw new IllegalArgumentException("Select input '" + key + "' may have at most one initial entry: " + initialCount);
                    }
                    defs.add(new SelectInputDef(key, label, width, labelVisible, List.copyOf(options), when));
                }
                default -> throw new IllegalArgumentException("Unknown input type: " + type);
            }
        }
        return defs;
    }

    private static List<ItemBodyDef> parseItemDefs(ConfigurationSection cfg) {
        List<ItemBodyDef> defs = new ArrayList<>();
        for (Map<?, ?> m : cfg.getMapList("items")) {
            String rawMaterial = str(m, "material", null);
            if (rawMaterial == null || rawMaterial.isBlank()) rawMaterial = str(m, "item", null);
            if (rawMaterial == null || rawMaterial.isBlank()) {
                throw new IllegalArgumentException("Item body requires a non-blank 'material'");
            }
            String customSpec = null;
            Material material;
            if (CustomItemBridge.isCustomSpec(rawMaterial)) {
                customSpec = rawMaterial.trim();
                material = Material.PAPER;
            } else {
                material = Material.matchMaterial(rawMaterial.trim());
                if (material == null) throw new IllegalArgumentException("Unknown item material: " + rawMaterial);
            }
            int amount = num(m, "amount", 1);
            if (amount < 1) throw new IllegalArgumentException("Item body amount must be >= 1: " + amount);
            Val name = m.get("name") == null ? null : Val.of(str(m, "name", ""), 0, 0, false);
            List<Val> lore = null;
            Object loreRaw = m.get("lore");
            if (loreRaw != null) {
                List<Val> lines = new ArrayList<>();
                if (loreRaw instanceof List<?> list) {
                    for (Object o : list) if (o != null) lines.add(Val.of(String.valueOf(o), 0, 0, false));
                } else {
                    lines.add(Val.of(String.valueOf(loreRaw), 0, 0, false));
                }
                lore = List.copyOf(lines);
            }
            Val description = m.get("description") == null ? null : Val.of(str(m, "description", ""), 0, 0, false);
            int descriptionWidth = m.containsKey("description-width")
                ? num(m, "description-width", 200) : num(m, "description_width", 200);
            if (descriptionWidth < 1 || descriptionWidth > 1024) {
                throw new IllegalArgumentException("ItemBodySpec descriptionWidth must be in [1,1024]: " + descriptionWidth);
            }
            boolean showTooltip = m.containsKey("show-tooltip")
                ? bool(m, "show-tooltip", true) : bool(m, "show_tooltip", true);
            boolean showDecorations = m.containsKey("show-decorations")
                ? bool(m, "show-decorations", true)
                : (m.containsKey("show_decorations")
                    ? bool(m, "show_decorations", true) : bool(m, "show_decoration", true));
            int width = num(m, "width", 16), height = num(m, "height", 16);
            if (width < 1 || width > 256) throw new IllegalArgumentException("ItemBodySpec width must be in [1,256]: " + width);
            if (height < 1 || height > 256) throw new IllegalArgumentException("ItemBodySpec height must be in [1,256]: " + height);
            Condition when = Condition.parse(str(m, "when", null));
            defs.add(new ItemBodyDef(material, customSpec, amount, name, lore, description, descriptionWidth,
                showTooltip, showDecorations, width, height, when));
        }
        return defs;
    }

    private static List<ButtonDef> parseButtonDefs(ConfigurationSection cfg, String section) {
        List<ButtonDef> defs = new ArrayList<>();
        for (Map<?, ?> m : cfg.getMapList(section)) {
            Val label = Val.of(str(m, "label", "Submit"), 0, 0, false);
            int width = num(m, "width", 150);
            if (width < 1 || width > 1024) throw new IllegalArgumentException("DialogButtonSpec width must be in [1,1024]: " + width);
            String compiledBtnAction = ActionRules.compileOnClick(m.get("on-click"), str(m, "action", "submit"),
                section + "_" + defs.size());
            Val action = Val.of(compiledBtnAction, 0, 0, false);
            if (!action.dyn() && action.raw().trim().isEmpty()) {
                throw new IllegalArgumentException("DialogButtonSpec actionId must not be null or blank");
            }
            if (!action.dyn() && action.raw().length() >= 9 && action.raw().regionMatches(true, 0, "open_url:", 0, 9)) {
                PixelCanvas.validateHttpUrl(action.raw().substring(9));
            }
            Val tooltip = m.get("tooltip") == null ? null : Val.of(str(m, "tooltip", ""), 0, 0, false);
            Condition when = Condition.parse(str(m, "when", null));
            defs.add(new ButtonDef(label, width, action, tooltip, when));
        }
        return List.copyOf(defs);
    }

    private static Object resolveDialogField(ConfigurationSection sec, ConfigurationSection fallback, String... keys) {
        for (String key : keys) {
            if (sec != null && sec.contains(key)) return sec.get(key);
        }
        for (String key : keys) {
            if (fallback != null && fallback.contains(key)) return fallback.get(key);
        }
        return null;
    }

    private static boolean parseDialogBool(Object raw, boolean def) {
        if (raw == null) return def;
        if (raw instanceof Boolean b) return b;
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return def;
        if ("true".equals(s) || "yes".equals(s) || "1".equals(s)) return true;
        if ("false".equals(s) || "no".equals(s) || "0".equals(s)) return false;
        return def;
    }

    private static String normalizeDialogType(Object raw) {
        if (raw == null) return "notice";
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return switch (s) {
            case "", "notice" -> "notice";
            case "multi_action" -> "multi_action";
            case "confirmation", "confirm" -> "confirmation";
            case "dialog_list" -> "dialog_list";
            case "server_links" -> "server_links";
            default -> throw new IllegalArgumentException("Unknown dialog-type: " + raw);
        };
    }

    private static int parseDialogInt(Object raw, int def, String field) {
        if (raw == null) return def;
        if (raw instanceof Number n) return n.intValue();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid " + field + ": " + raw);
        }
    }

    private static List<String> parseDialogIds(Object raw) {
        if (raw == null) return List.of();
        List<String> out = new ArrayList<>();
        if (raw instanceof Collection<?> col) {
            for (Object o : col) {
                if (o == null) continue;
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) out.add(s);
            }
        } else {
            String s = String.valueOf(raw).trim();
            if (!s.isEmpty()) {
                for (String part : s.split(",")) {
                    String p = part.trim();
                    if (!p.isEmpty()) out.add(p);
                }
            }
        }
        return List.copyOf(out);
    }

    private static ButtonDef parseDialogButton(Object raw, String defaultLabel) {
        Map<?, ?> m = null;
        if (raw instanceof ConfigurationSection cs) m = cs.getValues(false);
        else if (raw instanceof Map<?, ?> map) m = map;
        if (m == null) {
            return new ButtonDef(Val.of(defaultLabel, 0, 0, false), 120, Val.of("close", 0, 0, false), null, null);
        }
        String label = str(m, "label", defaultLabel);
        if (label == null || label.isBlank()) label = defaultLabel;
        int width = num(m, "width", 120);
        if (width < 1 || width > 1024) throw new IllegalArgumentException("Dialog button width must be in [1,1024]: " + width);
        Val action = Val.of(str(m, "action", "close"), 0, 0, false);
        if (!action.dyn() && action.raw().trim().isEmpty()) {
            throw new IllegalArgumentException("Dialog actionId must not be null or blank");
        }
        Val tooltip = m.get("tooltip") == null ? null : Val.of(str(m, "tooltip", ""), 0, 0, false);
        return new ButtonDef(Val.of(label, 0, 0, false), width, action, tooltip, null);
    }

    private static DialogTypeDef parseDialogTypeDef(ConfigurationSection sec, ConfigurationSection fallback) {
        String type = normalizeDialogType(resolveDialogField(sec, fallback, "dialog-type", "dialog_type"));
        boolean columnsAlias = "multi_action".equals(type) || "dialog_list".equals(type) || "server_links".equals(type);
        Object titleRaw = resolveDialogField(sec, fallback, "title");
        Val title = titleRaw == null ? null : Val.of(String.valueOf(titleRaw), 0, 0, false);
        Object externalTitleRaw = resolveDialogField(sec, fallback, "external-title", "external_title");
        Val externalTitle = externalTitleRaw == null ? null : Val.of(String.valueOf(externalTitleRaw), 0, 0, false);
        int defaultColumns = "dialog_list".equals(type) || "server_links".equals(type) ? 2 : 0;
        Object columnsRaw = resolveDialogField(sec, fallback, "submit-columns", "submit_columns");
        if (columnsRaw == null && columnsAlias) columnsRaw = resolveDialogField(sec, fallback, "columns");
        int submitColumns = columnsRaw == null ? defaultColumns : parseDialogInt(columnsRaw, defaultColumns, "submit-columns");
        if (submitColumns < 0) throw new IllegalArgumentException("Invalid submit-columns: " + submitColumns);
        Object exitLabelRaw = resolveDialogField(sec, fallback, "exit-label", "exit_label");
        Val exitLabel = exitLabelRaw == null ? null : Val.of(String.valueOf(exitLabelRaw), 0, 0, false);
        int exitWidth = parseDialogInt(resolveDialogField(sec, fallback, "exit-width", "exit_width"), 90, "exit-width");
        int buttonWidth = parseDialogInt(resolveDialogField(sec, fallback, "button-width", "button_width"), 150, "button-width");
        Object yesRaw = resolveDialogField(sec, fallback, "yes", "true", "confirm");
        Object noRaw = resolveDialogField(sec, fallback, "no", "false", "cancel");
        ButtonDef yes = parseDialogButton(yesRaw, "Yes");
        ButtonDef no = parseDialogButton(noRaw, "No");
        List<String> dialogs = parseDialogIds(resolveDialogField(sec, fallback, "dialogs"));
        boolean canCloseWithEscape = parseDialogBool(
            resolveDialogField(sec, fallback, "can-close-with-escape", "can_close_with_escape"), true);
        boolean pause = parseDialogBool(resolveDialogField(sec, fallback, "pause"), false);
        Object afterRaw = resolveDialogField(sec, fallback, "after-action", "after_action");
        DialogAfterAction afterAction;
        if (afterRaw == null) {
            afterAction = pause ? DialogAfterAction.CLOSE : DialogAfterAction.NONE;
        } else {
            afterAction = DialogAfterAction.parse(String.valueOf(afterRaw));
            if (pause && afterAction == DialogAfterAction.NONE) {
                throw new IllegalArgumentException(
                    "Dialog cannot combine pause: true with after-action: none (Minecraft client forbids it)");
            }
        }
        return new DialogTypeDef(type, title, externalTitle, submitColumns, exitLabel, exitWidth,
            yes, no, dialogs, buttonWidth, canCloseWithEscape, pause, afterAction);
    }

    private static int parseInlineDisplayHeight(Map<?, ?> m, int baseHeight) {
        if (m.get("display-height") != null) {
            int dh = num(m, "display-height", 0);
            if (dh < 1 || dh > SpriteAtlas.MAX_CANVAS_HEIGHT)
                throw new IllegalArgumentException("Invalid sprite display-height: " + dh);
            return dh;
        }
        if (m.get("scale") != null) {
            Object v = m.get("scale");
            double scale;
            if (v instanceof Number n) scale = n.doubleValue();
            else {
                try { scale = Double.parseDouble(String.valueOf(v).trim()); }
                catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid sprite scale: " + v); }
            }
            if (!Double.isFinite(scale) || scale <= 0.0d)
                throw new IllegalArgumentException("Invalid sprite scale: " + scale);
            int dh = Math.max(1, (int) Math.round(baseHeight * scale));
            if (dh > SpriteAtlas.MAX_CANVAS_HEIGHT)
                throw new IllegalArgumentException("Scaled sprite display height exceeds max: " + dh);
            return dh;
        }
        return 0;
    }

    private static SmoothBarEl parseSmoothBar(Map<?, ?> m, Val x, Val y, Condition when, boolean barAlias) {
        Val width = Val.of(str(m, "width", "80"), 1, 80, false);
        Val height = Val.of(str(m, "height", "6"), 1, 6, false);
        if (!width.dyn() && width.intVal() < 1) throw new IllegalArgumentException("Invalid smooth bar width: " + width.raw());
        if (!height.dyn() && height.intVal() < 1) throw new IllegalArgumentException("Invalid smooth bar height: " + height.raw());
        Val value = Val.of(str(m, "value", "0"), 1, 0, false);
        int defTotal = barAlias ? 10 : 100;
        Val total = Val.of(str(m, "total", String.valueOf(defTotal)), 1, defTotal, false);
        if (!total.dyn() && total.intVal() < 1) throw new IllegalArgumentException("Invalid bar total: " + total.raw());
        String fillRaw;
        if (barAlias) {
            fillRaw = m.get("tint") != null ? str(m, "tint", "#FFFFFF")
                : (m.get("fill") != null ? str(m, "fill", "#FFFFFF") : "#FFFFFF");
        } else {
            fillRaw = m.get("fill") != null ? str(m, "fill", "#52D17B")
                : (m.get("tint") != null ? str(m, "tint", "#52D17B") : "#52D17B");
        }
        Val fill = Val.of(fillRaw, 2, barAlias ? 0xFFFFFF : 0x52D17B, false);
        Object bgRaw = m.get("bg") != null ? m.get("bg") : m.get("background");
        boolean hasBg = false;
        Val bg = null;
        if (bgRaw != null) {
            String s = String.valueOf(bgRaw).trim();
            if (!s.isEmpty() && !"none".equalsIgnoreCase(s) && !"transparent".equalsIgnoreCase(s)) {
                hasBg = true;
                bg = Val.of(s, 2, 0, false);
            }
        }
        return new SmoothBarEl(x, y, width, height, value, total, fill, bg, hasBg, when);
    }

    private static final int[] SMOOTH_HEIGHTS = {8, 6, 4, 2, 1};
    private static int smoothSlice(int rem) {
        for (int s : SMOOTH_HEIGHTS) if (s <= rem) return s;
        return 1;
    }

    private static void bindNineSlicePieces(SpriteAtlas atlas, SpriteAtlas.NineSlice ns, int minY, int maxY) {
        if (ns == null || minY > maxY) return;
        SpriteAtlas.Sprite[] pieces = {ns.tl(), ns.t(), ns.tr(), ns.l(), ns.c(), ns.r(), ns.bl(), ns.b(), ns.br()};
        for (SpriteAtlas.Sprite p : pieces) {
            if (p == null) continue;
            for (int yy = minY; yy <= maxY; yy++) atlas.bindSpriteY(p.id(), yy);
        }
    }

    private static String applyPapi(String text, Player player) {
        if (text == null || text.indexOf('%') < 0) return text;
        return PlaceholderApiBridge.resolve(player, text);
    }

    private static boolean resolveBool(Val val, Map<String, Object> state, Player player) {
        if (!val.dyn()) return val.boolVal();
        if (val.key() != null && state != null && state.get(val.key()) instanceof Boolean b) return b;
        String s = applyPapi(val.asStr(state), player).trim();
        return s.isEmpty() ? val.boolVal() : Boolean.parseBoolean(s);
    }

    private static Component componentOf(Val val, Map<String, Object> state, Player player) {
        if (val == null) return Component.empty();
        Component parsed = parseMultilineComponent(applyPapi(val.asStr(state), player));
        return parsed == null ? Component.empty() : parsed;
    }

    private static Component parseMultilineComponent(String text) {
        if (text == null || text.isEmpty()) return null;
        String normalized = text.indexOf('\r') >= 0 ? text.replace("\r\n", "\n").replace('\r', '\n') : text;
        int firstNl = normalized.indexOf('\n');
        if (firstNl < 0) return Component.text(normalized);
        Component out = Component.text(normalized.substring(0, firstNl));
        int start = firstNl + 1;
        int len = normalized.length();
        while (true) {
            int nl = normalized.indexOf('\n', start);
            String line = nl < 0 ? normalized.substring(start) : normalized.substring(start, nl);
            out = out.append(Component.newline()).append(Component.text(line));
            if (nl < 0) break;
            start = nl + 1;
        }
        return out;
    }

    private static Integer optInt(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return parseInt(s, 0);
    }

    private static float floatField(Map<?, ?> m, String primary, String alternative, float def) {
        Object v = m.get(primary);
        if (v == null) v = m.get(alternative);
        if (v == null) return def;
        if (v instanceof Number n) return n.floatValue();
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return def;
        try { return Float.parseFloat(s); } catch (NumberFormatException ex) { return def; }
    }

    private static Float optFloatField(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.floatValue();
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try { return Float.parseFloat(s); } catch (NumberFormatException ex) { return null; }
    }

    private static Float parseNullableFloat(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        try { return Float.parseFloat(s); } catch (NumberFormatException ex) { return null; }
    }

    private static ItemStack createItemStack(Material material, int amount) {
        boolean serverAvailable;
        try { serverAvailable = Bukkit.getServer() != null; } catch (Throwable ignored) { serverAvailable = false; }
        if (serverAvailable) {
            try {
                return new ItemStack(material, amount);
            } catch (IllegalArgumentException ex) {
                throw ex;
            } catch (Throwable ignored) {}
        }
        return new HeadlessItemStack(material, amount);
    }

    private static void applyItemMeta(ItemStack item, Val name, List<Val> lore, Map<String, Object> state, Player player) {
        try { if (Bukkit.getServer() == null) return; } catch (Throwable ignored) { return; }
        try {
            ItemMeta meta = item.getItemMeta();
            if (meta == null) return;
            boolean changed = false;
            if (name != null) {
                Component displayName = parseMultilineComponent(applyPapi(name.asStr(state), player));
                if (displayName != null) { meta.displayName(displayName); changed = true; }
            }
            if (lore != null) {
                List<Component> lines = new ArrayList<>(lore.size());
                for (Val lineVal : lore) {
                    Component line = parseMultilineComponent(applyPapi(lineVal.asStr(state), player));
                    lines.add(line == null ? Component.empty() : line);
                }
                meta.lore(lines);
                changed = true;
            }
            if (changed) item.setItemMeta(meta);
        } catch (Throwable ignored) {}
    }

    private static final class HeadlessItemStack extends ItemStack {
        private Material material;
        private int amount;

        HeadlessItemStack(Material material, int amount) {
            super();
            this.material = material;
            this.amount = amount;
        }

        @Override public Material getType() { return material; }
        @Override public void setType(Material type) { this.material = type; }
        @Override public int getAmount() { return amount; }
        @Override public void setAmount(int amount) { this.amount = amount; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public ItemMeta getItemMeta() { return null; }
        @Override public boolean hasItemMeta() { return false; }
        @Override public boolean setItemMeta(ItemMeta itemMeta) { return false; }
        @Override public ItemStack clone() { return new HeadlessItemStack(material, amount); }
        @Override public String toString() { return "ItemStack{type=" + material + ", amount=" + amount + "}"; }
        @Override public int hashCode() { return Objects.hash(material, amount); }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof HeadlessItemStack other)) return false;
            return material == other.material && amount == other.amount;
        }
        @Override public HoverEvent<HoverEvent.ShowItem> asHoverEvent(java.util.function.UnaryOperator<HoverEvent.ShowItem> op) {
            HoverEvent.ShowItem showItem = HoverEvent.ShowItem.showItem(Key.key(material.getKey().asString()), amount);
            return HoverEvent.showItem(op == null ? showItem : op.apply(showItem));
        }
    }

    private static List<String> stringList(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v == null) return List.of();
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object o : list) if (o != null) { String s = String.valueOf(o).trim(); if (!s.isEmpty()) out.add(s); }
        } else {
            String s = String.valueOf(v).trim();
            if (!s.isEmpty()) for (String part : s.split(",")) { String p = part.trim(); if (!p.isEmpty()) out.add(p); }
        }
        return out;
    }

    private static int[] colorList(Map<?, ?> m, String... keys) {
        Object v = null;
        for (String key : keys) { v = m.get(key); if (v != null) break; }
        if (v == null) return new int[0];
        List<Integer> colors = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object o : list) if (o != null) colors.add(parseColor(String.valueOf(o), 0xFFFFFF, false) & 0xFFFFFF);
        } else {
            String s = String.valueOf(v).trim();
            if (!s.isEmpty()) for (String part : s.split(",")) {
                String p = part.trim();
                if (!p.isEmpty()) colors.add(parseColor(p, 0xFFFFFF, false) & 0xFFFFFF);
            }
        }
        int[] out = new int[colors.size()];
        for (int i = 0; i < out.length; i++) out[i] = colors.get(i);
        return out;
    }

    public void contributeToAtlas(SpriteAtlas atlas) {
        for (InlineSprite sp : inlineSprites) {
            if (sp.id().isEmpty() || sp.nineSlice() || atlas.getOrNull(sp.id()) != null) continue;
            if (sp.displayHeight() > 0) atlas.registerStandaloneScaled(sp.id(), sp.cached(), sp.displayHeight());
            else if (sp.cached().image().getWidth() <= 24 && sp.cached().image().getHeight() <= 24) {
                atlas.registerIcon(sp.id(), sp.cached().image());
            } else atlas.registerStandalone(sp.id(), sp.cached());
        }
        for (InlineSprite sp : inlineSprites) {
            if (sp.id().isEmpty() || !sp.nineSlice()) continue;
            BufferedImage base = null;
            if (sp.source() != null) {
                SpriteAtlas.Sprite srcSprite = atlas.getOrNull(sp.source());
                if (srcSprite != null) base = srcSprite.image();
            }
            if (base == null && sp.cached() != null) base = sp.cached().image();
            if (base == null) continue;
            if (sp.bakeWidth() > 0 && sp.bakeHeight() > 0 && atlas.getOrNull(sp.id()) == null) {
                BufferedImage baked = PackIO.nineSlice(base, sp.bakeWidth(), sp.bakeHeight(),
                    sp.borderL(), sp.borderT(), sp.borderR(), sp.borderB());
                if (sp.displayHeight() > 0) atlas.registerStandaloneScaled(sp.id(), baked, null, sp.displayHeight());
                else atlas.registerStandalone(sp.id(), baked, null);
            }
            if (sp.registerSlices() && atlas.getNineSliceOrNull(sp.id()) == null) {
                atlas.registerNineSlice(sp.id(), base, sp.borderL(), sp.borderT(), sp.borderR(), sp.borderB());
            }
        }
        for (Element el : elements) contributeElement(atlas, el, 0, 0, width, height);
        for (BreakpointPlan plan : breakpoints.values()) {
            for (Element el : plan.elements()) contributeElement(atlas, el, 0, 0, plan.width(), plan.height());
        }
    }

    private static int clampInt(long value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return (int) value;
    }

    private void contributeElement(SpriteAtlas atlas, Element el, int baseOffsetX, int baseOffsetY, int planWidth, int planHeight) {
        if (el == null) return;
        int maxBound = SpriteAtlas.MAX_CANVAS_HEIGHT - 1;
        switch (el) {
            case SpriteEl s -> {
                if (!s.y().dyn()) {
                    long rawY = (long) s.y().intVal() + (long) baseOffsetY;
                    if (rawY < 0 || rawY > maxBound) return;
                    int y = (int) rawY;
                    if (!s.frames().isEmpty()) {
                        for (String fid : s.frames()) atlas.bindSpriteY(fid, y);
                    } else if (!s.sprite().dyn()) {
                        atlas.bindSpriteY(s.sprite().raw(), y);
                    } else {
                        atlas.registerIconYs(y);
                    }
                } else {
                    int y = clampInt((long) baseOffsetY + (long) s.y().intVal(), 0, maxBound);
                    if (!s.frames().isEmpty()) {
                        for (String fid : s.frames()) atlas.bindSpriteY(fid, y);
                        atlas.registerIconYs(y);
                    } else {
                        atlas.registerIconYs(y);
                    }
                }
            }
            case BarEl b -> {
                if (!b.y().dyn()) {
                    long rawY = (long) b.y().intVal() + (long) baseOffsetY;
                    if (rawY >= 0 && rawY <= maxBound) atlas.registerBars((int) rawY);
                }
            }
            case SmoothBarEl sb -> {
                atlas.registerSmoothBarIcons();
                if (!sb.y().dyn()) {
                    long rawY0 = (long) sb.y().intVal() + (long) baseOffsetY;
                    if (rawY0 > maxBound) return;
                    if (!sb.height().dyn()) {
                        int rem = Math.max(1, sb.height().intVal());
                        int cur = (int) rawY0;
                        while (rem > 0 && cur <= maxBound) {
                            if (cur >= 0) atlas.registerIconYs(cur);
                            int sh = smoothSlice(rem);
                            cur += sh; rem -= sh;
                        }
                    } else {
                        int minY = clampInt(rawY0, 0, maxBound);
                        int maxY = clampInt((long) baseOffsetY + (long) planHeight - 1L, 0, maxBound);
                        if (minY <= maxY) atlas.registerIconYRange(minY, maxY);
                    }
                } else {
                    int minY = clampInt(baseOffsetY, 0, maxBound);
                    int maxY = clampInt((long) baseOffsetY + (long) Math.max(0, planHeight - 1), 0, maxBound);
                    if (minY <= maxY) atlas.registerIconYRange(minY, maxY);
                }
            }
            case NineSliceEl nsEl -> {
                long minY, maxY;
                if (!nsEl.y().dyn()) {
                    long y0 = (long) nsEl.y().intVal() + (long) baseOffsetY;
                    if (!nsEl.height().dyn()) {
                        int h = Math.max(1, nsEl.height().intVal());
                        minY = y0;
                        maxY = Math.min((long) maxBound, y0 + (long) h - 1L);
                    } else {
                        minY = y0;
                        maxY = Math.min((long) maxBound, (long) baseOffsetY + (long) planHeight - 1L);
                    }
                } else {
                    minY = baseOffsetY;
                    maxY = Math.min((long) maxBound, (long) baseOffsetY + (long) planHeight - 1L);
                }
                long clampedMin = Math.max(0L, minY);
                long clampedMax = Math.min((long) maxBound, maxY);
                if (clampedMin <= clampedMax) {
                    int min = (int) clampedMin, max = (int) clampedMax;
                    atlas.registerIconYRange(min, max);
                    if (!nsEl.sprite().dyn()) {
                        SpriteAtlas.NineSlice ns = atlas.getNineSliceOrNull(nsEl.sprite().raw());
                        bindNineSlicePieces(atlas, ns, min, max);
                    }
                }
            }
            case HitboxEl h -> {
                int[] ys;
                if (h.y().dyn()) {
                    ys = new int[0];
                } else {
                    long rawY = (long) h.y().intVal() + (long) baseOffsetY;
                    if (rawY < 0 || rawY > maxBound) return;
                    ys = new int[]{(int) rawY};
                }
                if (h.w() > 0 && h.h() > 0) atlas.registerHitbox(h.sprite().raw(), h.w(), h.h(), ys);
                else if (ys.length > 0 && !h.sprite().dyn()) atlas.bindSpriteY(h.sprite().raw(), ys[0]);
            }
            case TextEl ignored -> {}
            case PlayerHeadEl ignored -> {}
            case AtlasSpriteEl ignored -> {}
            case RepeatEl r -> contributeRepeat(atlas, r, baseOffsetX, baseOffsetY, planWidth, planHeight);
            case IdentifiedEl idEl -> contributeElement(atlas, idEl.inner(), baseOffsetX, baseOffsetY, planWidth, planHeight);
            case DelayedEl d -> contributeElement(atlas, d.inner(), baseOffsetX, baseOffsetY, planWidth, planHeight);
            case WidgetEl we -> we.widget().contributeToAtlas(atlas, baseOffsetX, baseOffsetY, planWidth, planHeight,
                new Widget.ChildHost() {
                    @Override public void contribute(SpriteAtlas childAtlas, Element child, int childOffsetY, int childPlanHeight) {
                        contributeElement(childAtlas, child, baseOffsetX, childOffsetY, planWidth, childPlanHeight);
                    }
                    @Override public void contribute(SpriteAtlas childAtlas, Element child, int childOffsetX, int childOffsetY, int childPlanHeight) {
                        contributeElement(childAtlas, child, childOffsetX, childOffsetY, planWidth, childPlanHeight);
                    }
                    @Override public void render(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas childAtlas,
                                                 Map<String, Object> state, Player player, long tick, Element element) {}
                });
        }
    }

    private void contributeRepeat(SpriteAtlas atlas, RepeatEl r, int baseOffsetX, int baseOffsetY, int planWidth, int planHeight) {
        int limit = -1;
        if (r.limit() != null && !r.limit().dyn() && r.limit().intVal() > 0) {
            limit = Math.min(r.limit().intVal(), MAX_REPEAT_ITEMS);
        }
        int count = -1;
        if (r.count() != null && !r.count().dyn() && r.count().intVal() > 0) {
            count = Math.min(r.count().intVal(), MAX_REPEAT_ITEMS);
        }
        int slots = 0;
        if (limit > 0) {
            slots = limit;
            if (count > 0) slots = Math.min(slots, count);
        } else if (count > 0) {
            slots = count;
        }
        int columns = Math.max(1, r.columns());
        if (slots > 0) {
            int rows = Math.max(1, (slots + columns - 1) / columns);
            for (int row = 0; row < rows; row++) {
                long rawShift = (long) baseOffsetY + (long) r.offsetY() + (long) row * (long) r.dy();
                if (rawShift < -SpriteAtlas.MAX_CANVAS_HEIGHT || rawShift >= SpriteAtlas.MAX_CANVAS_HEIGHT) {
                    if (r.dy() > 0 && rawShift >= planHeight) break;
                    continue;
                }
                int shiftY = (int) rawShift;
                if (shiftY < 0 || shiftY >= planHeight) {
                    if (r.dy() > 0 && shiftY >= planHeight) break;
                    continue;
                }
                int colsInRow = Math.min(columns, slots - row * columns);
                for (int col = 0; col < colsInRow; col++) {
                    int shiftX = baseOffsetX + r.offsetX() + col * r.dx();
                    for (Element child : r.elements()) contributeElement(atlas, child, shiftX, shiftY, planWidth, planHeight);
                }
            }
        } else if (r.dy() > 0) {
            long startShift = (long) baseOffsetY + (long) r.offsetY();
            long firstRow = startShift >= 0 ? 0L : ((-startShift) + r.dy() - 1L) / r.dy();
            int maxRows = SpriteAtlas.MAX_CANVAS_HEIGHT + 1;
            for (int i = 0; i < maxRows; i++) {
                long row = firstRow + i;
                long rawShift = startShift + row * (long) r.dy();
                if (rawShift >= planHeight) break;
                if (rawShift < 0) continue;
                int shiftY = (int) rawShift;
                if (shiftY < 0 || shiftY >= planHeight) continue;
                for (int col = 0; col < columns; col++) {
                    int shiftX = baseOffsetX + r.offsetX() + col * r.dx();
                    for (Element child : r.elements()) contributeElement(atlas, child, shiftX, shiftY, planWidth, planHeight);
                }
            }
        } else {
            long rawShift = (long) baseOffsetY + (long) r.offsetY();
            if (rawShift >= 0 && rawShift < planHeight) {
                int shiftY = (int) rawShift;
                for (int col = 0; col < columns; col++) {
                    int shiftX = baseOffsetX + r.offsetX() + col * r.dx();
                    for (Element child : r.elements()) contributeElement(atlas, child, shiftX, shiftY, planWidth, planHeight);
                }
            }
        }
    }

    public PixelCanvas render(SpriteAtlas atlas, Map<String, Object> state) {
        return render(atlas, state, null);
    }

    private static String viewportKeyOf(Map<String, Object> state) {
        Object raw = state == null ? null : state.get("viewport");
        if (raw == null) return DialogViewport.defaultViewport().id();
        if (raw instanceof DialogViewport vp) return vp.id();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return DialogViewport.defaultViewport().id();
        return s.toLowerCase(Locale.ROOT);
    }

    public PixelCanvas render(SpriteAtlas atlas, Map<String, Object> state, Player player) {
        String vpKey = viewportKeyOf(state);
        BreakpointPlan plan = planFor(vpKey);
        boolean needViewportOverlay = state == null || !state.containsKey("viewport");
        boolean needThemeOverlay = this.themeId != null && (state == null || !state.containsKey(ThemePalette.STATE_KEY));
        Map<String, Object> effectiveState;
        if (!needViewportOverlay && !needThemeOverlay) {
            effectiveState = state;
        } else {
            String overlayThemeId = needThemeOverlay ? this.themeId : null;
            ThemePalette overlayTheme = needThemeOverlay ? ThemePalette.builtInOrNull(this.themeId) : null;
            effectiveState = new ViewportStateOverlay(state, vpKey, overlayThemeId, overlayTheme);
        }
        PixelCanvas c = new PixelCanvas(atlas, plan.width(), plan.height());
        plan.dialogType().apply(c, effectiveState, player);
        long tick = effectiveState.get("tick") instanceof Number n ? n.longValue() : 0L;
        PixelCanvas.SubCanvas rootView = c.subCanvas(0, 0);
        RenderHost renderHost = new RenderHost();
        for (Element el : plan.elements()) {
            renderElement(c, rootView, atlas, effectiveState, player, tick, el, renderHost);
        }
        List<PendingOverlay> overlays = renderHost.takeOverlays();
        if (overlays != null && !overlays.isEmpty()) {
            if (overlays.size() > 1) {
                overlays.sort(Comparator.comparingInt(o -> o.widget().overlayPriority()));
            }
            for (PendingOverlay ov : overlays) {
                ov.widget().renderOverlay(c, ov.target(), atlas, ov.state(), player, tick, renderHost);
            }
        }
        for (InputDef def : plan.inputDefs()) {
            if (def.when() != null && !def.when().test(effectiveState, player)) continue;
            c.addInput(def.build(effectiveState, player));
        }
        for (ItemBodyDef def : plan.itemDefs()) {
            if (def.when() != null && !def.when().test(effectiveState, player)) continue;
            c.addItemBody(def.build(effectiveState, player));
        }
        for (ButtonDef def : plan.buttonDefs()) {
            if (def.when() != null && !def.when().test(effectiveState, player)) continue;
            c.addSubmitButton(def.build(effectiveState, player));
        }
        return c;
    }

    /** Zero-copy state overlay injecting the resolved {@code viewport} and menu-theme defaults during YAML rendering. */
    private static final class ViewportStateOverlay extends AbstractMap<String, Object> {
        private final Map<String, Object> delegate;
        private Map<String, Object> localExtras;
        private final String viewport;
        private final String themeId;
        private final ThemePalette themeOverride;

        ViewportStateOverlay(Map<String, Object> delegate, String viewport) {
            this(delegate, viewport, null, null);
        }

        ViewportStateOverlay(Map<String, Object> delegate, String viewport, String themeId, ThemePalette themeOverride) {
            this.delegate = delegate;
            this.viewport = viewport;
            this.themeId = themeId;
            this.themeOverride = themeOverride;
        }

        @Override public Object put(String key, Object value) {
            if (delegate != null) {
                try { return delegate.put(key, value); }
                catch (UnsupportedOperationException ignored) {}
            }
            if (localExtras == null) localExtras = new LinkedHashMap<>();
            return localExtras.put(key, value);
        }

        @Override public Object get(Object key) {
            if (localExtras != null && localExtras.containsKey(key)) return localExtras.get(key);
            if ("viewport".equals(key)) return viewport;
            if (ThemePalette.STATE_KEY.equals(key) && themeOverride != null) return themeOverride;
            if ("theme".equals(key) && themeId != null) {
                Object existing = delegate == null ? null : delegate.get("theme");
                return existing == null ? themeId : existing;
            }
            return delegate == null ? null : delegate.get(key);
        }

        @Override public boolean containsKey(Object key) {
            if (localExtras != null && localExtras.containsKey(key)) return true;
            if ("viewport".equals(key)) return true;
            if (ThemePalette.STATE_KEY.equals(key) && themeOverride != null) return true;
            if ("theme".equals(key) && themeId != null && (delegate == null || !delegate.containsKey("theme"))) return true;
            return delegate != null && delegate.containsKey(key);
        }

        @Override public int size() {
            int size = delegate == null ? 0 : delegate.size();
            if (delegate == null || !delegate.containsKey("viewport")) size++;
            if (themeOverride != null && (delegate == null || !delegate.containsKey(ThemePalette.STATE_KEY))) size++;
            if (themeId != null && (delegate == null || !delegate.containsKey("theme"))) size++;
            return size;
        }

        @Override public Set<Map.Entry<String, Object>> entrySet() {
            LinkedHashMap<String, Object> copy = new LinkedHashMap<>();
            if (delegate != null) copy.putAll(delegate);
            copy.put("viewport", viewport);
            if (themeOverride != null) copy.put(ThemePalette.STATE_KEY, themeOverride);
            if (themeId != null && !copy.containsKey("theme")) copy.put("theme", themeId);
            return Collections.unmodifiableMap(copy).entrySet();
        }
    }

    /** Zero-copy repeat-slot scope resolving {@code as}, {@code index-as} and {@code as.sub} bindings on demand. */
    private static final class RepeatScope extends AbstractMap<String, Object> {
        private final Map<String, Object> parent;
        private final String asKey;
        private final Object itemVal;
        private final String indexKey;
        private final Object indexVal;
        private final Map<?, ?> itemMap;

        RepeatScope(Map<String, Object> parent, String asKey, Object itemVal, String indexKey, Object indexVal) {
            this.parent = parent;
            this.asKey = asKey;
            this.itemVal = itemVal;
            this.indexKey = indexKey;
            this.indexVal = indexVal;
            this.itemMap = itemVal instanceof Map<?, ?> m ? m : null;
        }

        @Override public Object get(Object key) {
            if (key instanceof String sk) {
                if (itemMap != null && sk.length() > asKey.length() && sk.charAt(asKey.length()) == '.'
                    && sk.startsWith(asKey)) {
                    String sub = sk.substring(asKey.length() + 1);
                    if (itemMap.containsKey(sub)) return itemMap.get(sub);
                }
                if (indexKey.equals(sk)) return indexVal;
                if (asKey.equals(sk)) return itemVal;
            }
            return parent == null ? null : parent.get(key);
        }

        @Override public boolean containsKey(Object key) {
            if (key instanceof String sk) {
                if (itemMap != null && sk.length() > asKey.length() && sk.charAt(asKey.length()) == '.'
                    && sk.startsWith(asKey) && itemMap.containsKey(sk.substring(asKey.length() + 1))) return true;
                if (indexKey.equals(sk) || asKey.equals(sk)) return true;
            }
            return parent != null && parent.containsKey(key);
        }

        @Override public Set<Map.Entry<String, Object>> entrySet() {
            LinkedHashMap<String, Object> out = new LinkedHashMap<>();
            if (parent != null) out.putAll(parent);
            out.put(asKey, itemVal);
            out.put(indexKey, indexVal);
            if (itemMap != null) {
                String prefix = asKey + ".";
                for (Map.Entry<?, ?> entry : itemMap.entrySet()) {
                    if (entry.getKey() != null) out.put(prefix + entry.getKey(), entry.getValue());
                }
            }
            return Collections.unmodifiableMap(out).entrySet();
        }
    }

    private static boolean yInBounds(PixelCanvas root, PixelCanvas.SubCanvas target, int y) {
        long ty = (long) target.offsetY() + (long) y;
        return ty >= 0 && ty < root.height();
    }

    private record PendingOverlay(Widget widget, PixelCanvas.SubCanvas target, Map<String, Object> state) {}

    private final class RenderHost implements Widget.ChildHost {
        private List<PendingOverlay> overlays;

        void addOverlay(Widget widget, PixelCanvas.SubCanvas target, Map<String, Object> state) {
            if (overlays == null) overlays = new ArrayList<>(2);
            overlays.add(new PendingOverlay(widget, target, state));
        }

        List<PendingOverlay> takeOverlays() {
            List<PendingOverlay> out = overlays;
            overlays = null;
            return out;
        }

        @Override public void contribute(SpriteAtlas atlas, Element element, int baseOffsetY, int planHeight) {}

        @Override public void render(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                                     Map<String, Object> state, Player player, long tick, Element element) {
            renderElement(root, target, atlas, state, player, tick, element, this);
        }
    }

    private void renderElement(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                               Map<String, Object> state, Player player, long tick, Element el,
                               Widget.ChildHost renderHost) {
        if (el == null) return;
        if (el.when() != null && !el.when().test(state, player)) return;
        switch (el) {
            case SpriteEl s -> {
                String spriteId;
                if (!s.frames().isEmpty()) {
                    int idx = DialogAnimations.frameIndex(tick, s.frames().size(), s.frameTicks(), s.loop());
                    spriteId = s.frames().get(idx);
                    if (spriteId.indexOf('{') >= 0) spriteId = resolve(spriteId, state);
                } else {
                    spriteId = s.sprite().asStr(state);
                }
                spriteId = applyPapi(spriteId, player);
                SpriteAtlas.Sprite sp = atlas.getOrNull(spriteId);
                if (sp != null) {
                    int sy = s.y().asInt(state);
                    if (!yInBounds(root, target, sy)) return;
                    int tint = s.tintFrames().length > 0
                        ? DialogAnimations.cycleColor(s.tintFrames(), tick, s.frameTicks(), s.loop())
                        : s.tint().asCol(state);
                    tint = ShaderEffect.encode(tint, s.effect());
                    target.drawSprite(sp, s.x().asInt(state), sy, tint);
                }
            }
            case BarEl b -> {
                int by = b.y().asInt(state);
                if (!yInBounds(root, target, by)) return;
                target.drawBar(b.x().asInt(state), by, b.value().asInt(state), b.totalInt(state), b.tint().asCol(state));
            }
            case SmoothBarEl sb -> {
                int sy = sb.y().asInt(state);
                if (!yInBounds(root, target, sy)) return;
                int total = sb.totalInt(state);
                double progress = (double) sb.value().asInt(state) / (double) total;
                int bg = sb.hasBg() && sb.bg() != null ? sb.bg().asCol(state) : -1;
                target.drawSmoothBar(sb.x().asInt(state), sy, sb.width().asInt(state), sb.height().asInt(state),
                    progress, sb.fill().asCol(state), bg);
            }
            case NineSliceEl ns -> {
                String nsId = applyPapi(ns.sprite().asStr(state), player).trim();
                if (nsId.isEmpty()) return;
                int ny = ns.y().asInt(state);
                if (!yInBounds(root, target, ny)) return;
                target.drawNineSlice(nsId, ns.x().asInt(state), ny,
                    ns.width().asInt(state), ns.height().asInt(state), ns.tint().asCol(state));
            }
            case HitboxEl h -> {
                SpriteAtlas.Sprite sp = atlas.getOrNull(applyPapi(h.sprite().asStr(state), player));
                if (sp != null) {
                    int hx = h.x().asInt(state), hy = h.y().asInt(state);
                    if (!yInBounds(root, target, hy)) return;
                    String actionStr = resolveAction(h.action(), state, player);
                    Component tooltip = h.tooltip() == null ? null : parseMultilineComponent(applyPapi(h.tooltip().asStr(state), player));
                    if (actionStr.length() >= 9 && actionStr.regionMatches(true, 0, "open_url:", 0, 9)) {
                        target.addUrlHitbox(sp, hx, hy, actionStr.substring(9), tooltip);
                    } else if (actionStr.length() >= 5 && actionStr.regionMatches(true, 0, "copy:", 0, 5)) {
                        target.addCopyHitbox(sp, hx, hy, actionStr.substring(5), tooltip);
                    } else if (actionStr.length() >= 8 && actionStr.regionMatches(true, 0, "suggest:", 0, 8)) {
                        target.addSuggestHitbox(sp, hx, hy, actionStr.substring(8), tooltip);
                    } else {
                        target.addHitbox(sp, hx, hy, actionStr, tooltip);
                    }
                }
            }
            case TextEl t -> {
                String txt = applyPapi(t.text().asStr(state), player);
                if (t.id() != null && state != null) {
                    Object visOv = state.get(ELEMENT_OVERRIDE_PREFIX + t.id() + ".visible");
                    if (isExplicitlyFalse(visOv)) return;
                    Object textOv = state.get(ELEMENT_OVERRIDE_PREFIX + t.id() + ".text");
                    if (textOv != null) txt = applyPapi(resolve(String.valueOf(textOv), state), player);
                }
                if (txt.isEmpty()) return;
                int ty = t.y().asInt(state);
                if (!yInBounds(root, target, ty)) return;
                boolean bold = t.bold().asBool(state);
                if (t.id() != null && state != null) {
                    int measuredW = t.micro() ? DialogFonts.measureMicro(txt)
                        : (t.large() ? DialogFonts.measureLarge(txt, bold) : DialogFonts.measure(txt, bold));
                    try { state.put("text_width:" + t.id(), measuredW); } catch (UnsupportedOperationException ignored) {}
                }
                ThemePalette activeTheme = ThemePalette.fromState(state);
                boolean shadow = t.shadowExplicit()
                    ? t.shadow().asBool(state)
                    : activeTheme.textShadow();
                int color = t.tintFrames().length > 0
                    ? DialogAnimations.cycleColor(t.tintFrames(), tick, t.frameTicks(), t.loop())
                    : t.color().asCol(state);
                if (t.id() != null && state != null) {
                    Object colorOv = state.get(ELEMENT_OVERRIDE_PREFIX + t.id() + ".color");
                    if (colorOv != null) {
                        String rawCol = String.valueOf(colorOv).trim();
                        if (!rawCol.isEmpty()) color = Val.of(rawCol, 2, color, false).asCol(state);
                    }
                }
                color = ShaderEffect.encode(color, t.effect());
                int tx = t.x().asInt(state);
                if (RichText.hasMarkup(txt)) {
                    List<RichText.Span> spans = RichText.parse(txt, color, bold, activeTheme);
                    if (t.typewriterChars() > 0) {
                        if (tick < 0) return;
                        long visible = (tick + 1L) * Math.max(1, t.typewriterChars());
                        spans = RichText.sliceVisibleChars(spans, (int) Math.min(Integer.MAX_VALUE, visible));
                    }
                    if (spans.isEmpty()) return;
                    if (t.wrap() && t.maxW() > 0) {
                        int maxLines = t.maxLines() > 0 ? t.maxLines() : Integer.MAX_VALUE;
                        target.drawWrappedRichText(spans, tx, ty, t.maxW(), t.lineHeight(), maxLines,
                            t.micro(), shadow, t.large(), t.align());
                    } else {
                        if (t.maxW() > 0) {
                            spans = RichText.truncate(spans, t.maxW(), color, bold, t.micro(), t.large());
                        }
                        if (!spans.isEmpty()) {
                            target.drawRichSpans(spans, tx, ty, t.micro(), shadow, t.large(), t.align());
                        }
                    }
                    return;
                }
                if (t.typewriterChars() > 0) txt = DialogAnimations.typewriter(txt, tick, 0, t.typewriterChars());
                if (txt.isEmpty()) return;
                if (t.wrap() && t.maxW() > 0) {
                    int maxLines = t.maxLines() > 0 ? t.maxLines() : Integer.MAX_VALUE;
                    if (t.micro()) target.drawWrappedMicro(txt, tx, ty, t.maxW(), t.lineHeight(), maxLines, color, shadow, t.align());
                    else if (t.large()) target.drawWrappedLargeText(txt, tx, ty, t.maxW(), t.lineHeight(), maxLines, color, bold, shadow, t.align());
                    else target.drawWrappedText(txt, tx, ty, t.maxW(), t.lineHeight(), maxLines, color, bold, shadow, t.align());
                } else {
                    if (t.maxW() > 0) txt = t.micro()
                        ? DialogFonts.truncateMicro(txt, t.maxW())
                        : (t.large() ? DialogFonts.truncateLarge(txt, t.maxW(), bold) : DialogFonts.truncate(txt, t.maxW(), bold));
                    if (t.micro()) target.drawMicro(txt, tx, ty, color, shadow, t.align());
                    else if (t.large()) target.drawLargeText(txt, tx, ty, color, bold, shadow, t.align());
                    else if (t.customFont() != null) target.drawCustomFontText(txt, t.customFont(), tx, ty, color, bold, shadow, t.align());
                    else target.drawText(txt, tx, ty, color, bold, shadow, t.align());
                }
            }
            case PlayerHeadEl ph -> {
                int ry = ph.y().asInt(state);
                if (!yInBounds(root, target, ry)) return;
                int rx = ph.x().asInt(state);
                boolean hat = ph.hat().asBool(state);
                String rawUuid = applyPapi(ph.uuid().asStr(state), player).trim();
                if (!rawUuid.isEmpty()) {
                    try {
                        UUID parsed = UUID.fromString(rawUuid);
                        target.drawPlayerHead(parsed, rx, ry, hat);
                        return;
                    } catch (IllegalArgumentException ignored) {}
                }
                String playerName = applyPapi(ph.player().asStr(state), player).trim();
                if (!playerName.isEmpty()) target.drawPlayerHead(playerName, rx, ry, hat);
            }
            case AtlasSpriteEl as -> {
                int ay = as.y().asInt(state);
                if (!yInBounds(root, target, ay)) return;
                String spriteStr = applyPapi(as.sprite().asStr(state), player).trim();
                if (spriteStr.isEmpty()) return;
                Key spriteKey = Key.key(spriteStr);
                String atlasStr = applyPapi(as.atlas().asStr(state), player).trim();
                int ax = as.x().asInt(state);
                if (!atlasStr.isEmpty()) target.drawAtlasSprite(Key.key(atlasStr), spriteKey, ax, ay);
                else target.drawAtlasSprite(spriteKey, ax, ay);
            }
            case RepeatEl r -> renderRepeat(root, target, atlas, state, player, tick, r, renderHost);
            case IdentifiedEl idEl -> {
                if (state != null && isExplicitlyFalse(state.get(ELEMENT_OVERRIDE_PREFIX + idEl.id() + ".visible"))) {
                    return;
                }
                renderElement(root, target, atlas, state, player, tick, idEl.inner(), renderHost);
            }
            case DelayedEl d -> {
                if (DialogAnimations.isEntered(tick, d.enterDelay())) {
                    renderElement(root, target, atlas, state, player, tick - d.enterDelay(), d.inner(), renderHost);
                }
            }
            case WidgetEl we -> {
                Widget w = we.widget();
                w.renderBase(root, target, atlas, state, player, tick, renderHost);
                if (w.hasOverlay() && renderHost instanceof RenderHost rh) rh.addOverlay(w, target, state);
            }
        }
    }

    private void renderRepeat(PixelCanvas root, PixelCanvas.SubCanvas target, SpriteAtlas atlas,
                              Map<String, Object> state, Player player, long tick, RepeatEl r,
                              Widget.ChildHost renderHost) {
        Map<String, Object> safeState = state != null ? state : Map.of();
        int start = Math.max(0, r.offset() == null ? 0 : r.offset().asInt(safeState));
        int limitValue = r.limit() == null ? MAX_REPEAT_ITEMS : r.limit().asInt(safeState);
        int max = Math.clamp(limitValue, 0, MAX_REPEAT_ITEMS);
        if (max <= 0) return;
        int columns = Math.max(1, r.columns());
        List<Object> items = null;
        int total;
        if (r.source() != null && r.source().raw() != null && !r.source().raw().isBlank()) {
            String srcSpec = applyPapi(r.source().asStr(safeState), player).trim();
            List<Map<String, Object>> rows = DataSourceProvider.resolveFromState(safeState, player, srcSpec);
            items = new ArrayList<>(rows);
            total = items.size();
        } else if (r.items() != null && r.items().raw() != null && !r.items().raw().isEmpty()) {
            items = resolveRepeatItems(r.items(), safeState, player);
            total = items.size();
        } else {
            int n = r.count() == null ? 0 : r.count().asInt(safeState);
            total = Math.max(0, n);
        }
        if (total <= 0 || start >= total) return;
        int visible = Math.min(max, total - start);
        for (int slot = 0; slot < visible; slot++) {
            int idx = start + slot;
            Object item = items != null ? items.get(idx) : idx;
            int col = slot % columns;
            int row = slot / columns;
            long rawShiftX = (long) r.offsetX() + (long) col * (long) r.dx();
            long rawShiftY = (long) r.offsetY() + (long) row * (long) r.dy();
            if (rawShiftX < Integer.MIN_VALUE || rawShiftX > Integer.MAX_VALUE) continue;
            if (rawShiftY < Integer.MIN_VALUE || rawShiftY > Integer.MAX_VALUE) continue;
            int shiftX = (int) rawShiftX;
            int shiftY = (int) rawShiftY;
            Map<String, Object> childState = new RepeatScope(safeState, r.as(), item, r.indexAs(), idx);
            PixelCanvas.SubCanvas childTarget = target.subCanvas(shiftX, shiftY);
            for (Element child : r.elements()) {
                renderElement(root, childTarget, atlas, childState, player, tick, child, renderHost);
            }
        }
    }

    private static List<Object> resolveRepeatItems(Val items, Map<String, Object> state, Player player) {
        List<Object> out = new ArrayList<>();
        if (items.key() != null && state != null) {
            Object raw = state.get(items.key());
            if (raw instanceof Collection<?> col) {
                out.addAll(col);
            } else if (raw instanceof Object[] arr) {
                out.addAll(Arrays.asList(arr));
            } else if (raw != null) {
                appendCommaSplit(String.valueOf(raw), out);
            }
        } else {
            appendCommaSplit(applyPapi(items.asStr(state), player), out);
        }
        return out;
    }

    private static void appendCommaSplit(String raw, List<Object> out) {
        if (raw == null || raw.isEmpty()) return;
        int len = raw.length();
        int start = 0;
        for (int i = 0; i <= len; i++) {
            if (i == len || raw.charAt(i) == ',') {
                String trimmed = raw.substring(start, i).trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
                start = i + 1;
            }
        }
    }

    private static String resolveAction(Val action, Map<String, Object> st, Player player) {
        if (action == null) return "";
        if (!action.dyn()) return applyPapi(action.raw(), player);
        return applyPapi(resolvePreservingInputs(action.raw(), st), player);
    }

    private static String resolvePreservingInputs(String expr, Map<String, Object> st) {
        if (expr == null || expr.indexOf('{') < 0) return expr == null ? "" : expr;
        StringBuilder sb = new StringBuilder(expr.length() + 16);
        for (int i = 0; i < expr.length(); ) {
            int o = expr.indexOf('{', i);
            if (o < 0) { sb.append(expr, i, expr.length()); break; }
            sb.append(expr, i, o);
            int cl = expr.indexOf('}', o + 1);
            if (cl < 0) { sb.append(expr, o, expr.length()); break; }
            String key = expr.substring(o + 1, cl);
            Object v = lookupStateOrLang(st, key);
            if (v != null) sb.append(v);
            else if (key.startsWith("input.")) sb.append(expr, o, cl + 1);
            i = cl + 1;
        }
        return sb.toString();
    }

    private static Object lookupStateOrLang(Map<String, Object> st, String key) {
        if (st == null || key == null) return null;
        Object v = st.get(key);
        if (v != null) return v;
        if (key.startsWith("lang.")) return LangRegistry.resolveFromState(st, key);
        return null;
    }

    public static String resolve(String expr, Map<String, Object> st) {
        if (expr == null || st == null || expr.indexOf('{') < 0) return expr == null ? "" : expr;
        if (expr.contains("{=")) return ExpressionEngine.resolveTemplate(expr, st);
        int len = expr.length();
        if (len > 2 && expr.charAt(0) == '{' && expr.indexOf('}', 1) == len - 1 && expr.indexOf('{', 1) < 0) {
            Object v = lookupStateOrLang(st, expr.substring(1, len - 1));
            return v == null ? "" : String.valueOf(v);
        }
        StringBuilder sb = new StringBuilder(len + 16);
        for (int i = 0; i < expr.length(); ) {
            int o = expr.indexOf('{', i);
            if (o < 0) { sb.append(expr, i, expr.length()); break; }
            sb.append(expr, i, o);
            int cl = expr.indexOf('}', o + 1);
            if (cl < 0) { sb.append(expr, o, expr.length()); break; }
            Object v = lookupStateOrLang(st, expr.substring(o + 1, cl));
            if (v != null) sb.append(v);
            i = cl + 1;
        }
        return sb.toString();
    }

    public static int parseColor(String s, int def, boolean alpha) {
        if (s == null || s.isBlank()) return def;
        int start = 0, end = s.length();
        while (start < end && s.charAt(start) <= ' ') start++;
        while (end > start && s.charAt(end - 1) <= ' ') end--;
        if (start < end && s.charAt(start) == '#') start++;
        else if (start + 1 < end && s.charAt(start) == '0' && (s.charAt(start + 1) == 'x' || s.charAt(start + 1) == 'X')) start += 2;
        if (start >= end) return def;
        try {
            long v = Long.parseLong(s, start, end, 16);
            return (int) (alpha ? ((end - start) <= 6 ? (0xFF000000L | (v & 0xFFFFFFL)) : v) : (v & 0xFFFFFFL));
        } catch (NumberFormatException ex) { return def; }
    }

    public static boolean isExplicitlyFalse(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean b) return !b;
        String s = String.valueOf(value).trim();
        return "false".equalsIgnoreCase(s) || "0".equals(s) || "no".equalsIgnoreCase(s) || "off".equalsIgnoreCase(s);
    }

    private static String str(Map<?, ?> m, String k, String def) { Object v = m.get(k); return v == null ? def : String.valueOf(v); }
    private static int num(Map<?, ?> m, String k, int def) {
        Object v = m.get(k); return v instanceof Number n ? n.intValue() : (v == null ? def : parseInt(String.valueOf(v), def));
    }
    private static int parseInt(String s, int def) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; } }
    private static boolean bool(Map<?, ?> m, String k, boolean def) { Object v = m.get(k); return v instanceof Boolean b ? b : (v == null ? def : Boolean.parseBoolean(String.valueOf(v))); }
}
