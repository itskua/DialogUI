package dev.kowa.dialogui.menu;

import java.util.*;

/**
 * Shared parser & compiler for DialogUI conditional action chains ({@code if:<cond>?<then>:<else>}),
 * duration strings ({@code 500ms}, {@code 5s}, {@code 2m}, {@code 1h}), and structured YAML
 * {@code on-click:} rule lists.
 */
public final class ActionRules {

    public record ConditionalBranch(String condition, String thenChain, String elseChain) {}

    private static final Set<String> KNOWN_PREFIXES = Set.of(
        "set_state", "toggle_state", "step_state", "clear_state", "open_menu", "open",
        "push_menu", "push", "command", "cmd", "player_cmd", "console", "console_cmd",
        "callback", "sound", "msg", "message", "actionbar", "set_theme", "set_viewport",
        "require_money", "take_money", "give_money", "require_perm", "require_item",
        "has_item", "take_item", "give_item", "cooldown", "if", "minecraft", "http", "https"
    );

    private ActionRules() {}

    /**
     * Parses a duration string such as {@code 500ms}, {@code 5s}, {@code 2m}, {@code 1h},
     * or bare seconds ({@code 10}) into milliseconds. Returns {@code 0} for invalid/non-positive durations.
     */
    public static long parseDurationMs(String raw) {
        if (raw == null) return 0L;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return 0L;
        long mult = 1000L;
        String numPart = s;
        if (s.endsWith("ms")) {
            mult = 1L;
            numPart = s.substring(0, s.length() - 2).trim();
        } else if (s.endsWith("s")) {
            mult = 1000L;
            numPart = s.substring(0, s.length() - 1).trim();
        } else if (s.endsWith("m")) {
            mult = 60_000L;
            numPart = s.substring(0, s.length() - 1).trim();
        } else if (s.endsWith("h")) {
            mult = 3_600_000L;
            numPart = s.substring(0, s.length() - 1).trim();
        } else if (s.endsWith("t")) {
            mult = 50L;
            numPart = s.substring(0, s.length() - 1).trim();
        }
        try {
            double val = Double.parseDouble(numPart);
            if (!Double.isFinite(val) || val <= 0.0d) return 0L;
            return Math.max(1L, Math.round(val * mult));
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    /**
     * Splits an {@code if:<condition>?<then>[:<else>]} expression (passing the substring after {@code if:}).
     * Supports {@code |} to separate multiple sub-actions inside branches and {@code ::} or {@code :}
     * (intelligently skipping action-prefix colons like {@code set_state:} or {@code minecraft:})
     * to separate the {@code then} and {@code else} branches.
     */
    public static ConditionalBranch parseConditional(String expr) {
        if (expr == null) return null;
        int qIdx = findTopLevelChar(expr, '?', 0);
        if (qIdx <= 0) return null;
        String cond = expr.substring(0, qIdx).trim();
        if (cond.isEmpty()) return null;
        String rest = expr.substring(qIdx + 1);
        int elseIdx = findElseSeparator(rest);
        if (elseIdx < 0) {
            return new ConditionalBranch(cond, rest.trim(), "");
        }
        int sepLen = (elseIdx + 1 < rest.length() && rest.charAt(elseIdx) == ':' && rest.charAt(elseIdx + 1) == ':') ? 2 : 1;
        String thenPart = rest.substring(0, elseIdx).trim();
        String elsePart = rest.substring(elseIdx + sepLen).trim();
        return new ConditionalBranch(cond, thenPart, elsePart);
    }

    /** Splits a branch body on top-level {@code |} or {@code ;} separators without breaking quotes. */
    public static List<String> splitSubActions(String chain) {
        if (chain == null || chain.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false, inDouble = false;
        int depth = 0;
        for (int i = 0; i < chain.length(); i++) {
            char c = chain.charAt(i);
            if (c == '\\' && i + 1 < chain.length()) {
                cur.append(c).append(chain.charAt(++i));
                continue;
            }
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble) {
                if (c == '(' || c == '{') depth++;
                else if (c == ')' || c == '}') depth = Math.max(0, depth - 1);
                else if (depth == 0 && (c == '|' || c == ';')) {
                    // Preserve || logical OR inside nested conditions
                    if (c == '|' && i + 1 < chain.length() && chain.charAt(i + 1) == '|') {
                        cur.append("||");
                        i++;
                        continue;
                    }
                    String s = stripOuterParens(cur.toString().trim());
                    if (!s.isEmpty()) out.add(s);
                    cur.setLength(0);
                    continue;
                }
            }
            cur.append(c);
        }
        String tail = stripOuterParens(cur.toString().trim());
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    private static String stripOuterParens(String s) {
        while (s.length() >= 2 && s.charAt(0) == '(' && s.charAt(s.length() - 1) == ')') {
            int depth = 0;
            boolean matchesEnd = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < s.length() - 1) { matchesEnd = false; break; }
                }
            }
            if (!matchesEnd || depth != 0) break;
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    /**
     * Compiles a YAML {@code on-click:} rule list (or single rule map) into a single deterministic
     * action chain string so it flows through the standard {@code allowedActions} security gate.
     */
    public static String compileOnClick(Object rawOnClick, String fallbackAction, String ruleScopeId) {
        if (rawOnClick == null) return fallbackAction;
        List<Map<?, ?>> rules = new ArrayList<>();
        if (rawOnClick instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) rules.add(m);
                else if (item != null) {
                    String s = String.valueOf(item).trim();
                    if (!s.isEmpty()) rules.add(Map.of("actions", List.of(s)));
                }
            }
        } else if (rawOnClick instanceof Map<?, ?> single) {
            rules.add(single);
        } else {
            String s = String.valueOf(rawOnClick).trim();
            return s.isEmpty() ? fallbackAction : s;
        }
        if (rules.isEmpty()) return fallbackAction;

        List<String> compiledSteps = new ArrayList<>();
        int idx = 0;
        for (Map<?, ?> rule : rules) {
            idx++;
            String when = rule.get("when") == null ? null : String.valueOf(rule.get("when")).trim();
            String cooldown = rule.get("cooldown") == null ? null : String.valueOf(rule.get("cooldown")).trim();
            String cooldownKey = rule.get("cooldown-key") == null
                ? (ruleScopeId + "_r" + idx)
                : String.valueOf(rule.get("cooldown-key")).trim();
            String actions = joinRuleActions(rule.get("actions") != null ? rule.get("actions") : rule.get("action"));
            String deny = joinRuleActions(rule.get("deny-actions") != null ? rule.get("deny-actions") : rule.get("deny"));

            String body = actions;
            if (cooldown != null && !cooldown.isEmpty()) {
                String cdStep = "cooldown:" + cooldownKey + ":" + cooldown;
                if (!deny.isEmpty()) {
                    body = "if:cooldown_ready:" + cooldownKey + ":" + cooldown + "?" + (body.isEmpty() ? "noop" : body) + "::" + deny;
                } else {
                    body = body.isEmpty() ? cdStep : cdStep + "|" + body;
                }
            }

            if (when != null && !when.isEmpty()) {
                String thenPart = body.isEmpty() ? "noop" : (body.startsWith("if:") ? "(" + body + ")" : body);
                compiledSteps.add(deny.isEmpty()
                    ? "if:" + when + "?" + thenPart
                    : "if:" + when + "?" + thenPart + "::" + deny);
            } else if (!body.isEmpty()) {
                compiledSteps.add(body);
            }
        }
        if (compiledSteps.isEmpty()) return fallbackAction;
        return String.join(";", compiledSteps);
    }

    private static String joinRuleActions(Object raw) {
        if (raw == null) return "";
        if (raw instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object o : list) {
                if (o == null) continue;
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) parts.add(s);
            }
            return String.join("|", parts);
        }
        return String.valueOf(raw).trim();
    }

    private static int findTopLevelChar(String s, char target, int start) {
        boolean inSingle = false, inDouble = false;
        int depth = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { i++; continue; }
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble) {
                if (c == '(' || c == '{') depth++;
                else if (c == ')' || c == '}') depth = Math.max(0, depth - 1);
                else if (depth == 0 && c == target) return i;
            }
        }
        return -1;
    }

    private static int findElseSeparator(String rest) {
        // First preference: explicit "::" top-level separator (unambiguous with colons in actions)
        boolean inSingle = false, inDouble = false;
        int depth = 0;
        int nestedIf = 0;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '\\' && i + 1 < rest.length()) { i++; continue; }
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble) {
                if (c == '(' || c == '{') depth++;
                else if (c == ')' || c == '}') depth = Math.max(0, depth - 1);
                else if (depth == 0) {
                    if (c == '?') nestedIf++;
                    else if (c == ':' && i + 1 < rest.length() && rest.charAt(i + 1) == ':') {
                        if (nestedIf == 0) return i;
                        nestedIf--;
                        i++;
                    }
                }
            }
        }
        // Fallback: single ":" not belonging to a known action prefix or URL scheme
        inSingle = false; inDouble = false; depth = 0; nestedIf = 0;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '\\' && i + 1 < rest.length()) { i++; continue; }
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble) {
                if (c == '(' || c == '{') depth++;
                else if (c == ')' || c == '}') depth = Math.max(0, depth - 1);
                else if (depth == 0) {
                    if (c == '?') nestedIf++;
                    else if (c == ':') {
                        // Extract preceding identifier word
                        int j = i - 1;
                        while (j >= 0 && (Character.isLetterOrDigit(rest.charAt(j)) || rest.charAt(j) == '_')) j--;
                        String word = rest.substring(j + 1, i).toLowerCase(Locale.ROOT);
                        if (KNOWN_PREFIXES.contains(word)) continue;
                        // Skip step_state:key:delta:min:max numeric colons
                        if (isInsideStepStateOrCooldown(rest, i)) continue;
                        if (nestedIf == 0) return i;
                        nestedIf--;
                    }
                }
            }
        }
        return -1;
    }

    private static boolean isInsideStepStateOrCooldown(String rest, int colonPos) {
        int segStart = Math.max(rest.lastIndexOf('|', colonPos - 1), rest.lastIndexOf(';', colonPos - 1)) + 1;
        String segBefore = rest.substring(segStart, colonPos).trim().toLowerCase(Locale.ROOT);
        if (segBefore.startsWith("step_state:") || segBefore.startsWith("cooldown:")
            || segBefore.startsWith("require_item:") || segBefore.startsWith("has_item:")
            || segBefore.startsWith("take_item:") || segBefore.startsWith("give_item:")
            || segBefore.startsWith("sound:")) {
            // If what follows looks like a known action prefix (e.g. ":msg:" or ":set_state:"), this colon IS the else separator!
            String after = rest.substring(colonPos + 1).trim();
            int nextColon = after.indexOf(':');
            if (nextColon > 0) {
                String nextWord = after.substring(0, nextColon).trim().toLowerCase(Locale.ROOT);
                if (KNOWN_PREFIXES.contains(nextWord)) return false;
            }
            String lowerAfter = after.toLowerCase(Locale.ROOT);
            if ("close".equals(lowerAfter) || "back".equals(lowerAfter) || "noop".equals(lowerAfter)) return false;
            return true;
        }
        return false;
    }
}
