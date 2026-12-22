package dev.kowa.dialogui.canvas;

import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.pack.DialogFonts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight inline styled text parser and layout engine for {@link PixelCanvas}.
 * <p>
 * Supports {@code <#RRGGBB>}, {@code <0xRRGGBB>}, {@code <$token>}, {@code <${token}>},
 * {@code <b>} / {@code <bold>}, {@code </b>} / {@code </bold>}, {@code </color>}, and
 * {@code <reset>} / {@code <r>} inside canvas text without allocating any extra resource-pack glyphs.
 * Unknown angle-bracket sequences (e.g. {@code <Player>} or {@code a < b > c}) are preserved literally.
 */
public final class RichText {

    public record Span(String text, int colorRgb, boolean bold) {}

    private RichText() {}

    /** Fast-path check before allocating span lists. */
    public static boolean hasMarkup(String text) {
        return text != null && text.indexOf('<') >= 0 && text.indexOf('>') > text.indexOf('<');
    }

    /** Parses inline style tags into normalized contiguous styled spans. */
    public static List<Span> parse(String text, int baseRgb, boolean baseBold, ThemePalette theme) {
        if (text == null || text.isEmpty()) return List.of();
        ThemePalette pal = theme != null ? theme : ThemePalette.OBSIDIAN_CYAN;
        int curColor = baseRgb & 0xFFFFFF;
        boolean curBold = baseBold;
        List<Span> out = new ArrayList<>(4);
        StringBuilder buf = new StringBuilder(text.length());
        int len = text.length();
        int i = 0;

        while (i < len) {
            char c = text.charAt(i);
            if (c == '<') {
                int close = text.indexOf('>', i + 1);
                if (close > i + 1) {
                    String inner = text.substring(i + 1, close).trim();
                    TagAction action = classifyTag(inner, baseRgb & 0xFFFFFF, baseBold, pal);
                    if (action != null) {
                        if (!buf.isEmpty()) {
                            appendSpan(out, buf.toString(), curColor, curBold);
                            buf.setLength(0);
                        }
                        if (action.setColor) curColor = action.colorRgb;
                        if (action.setBold) curBold = action.bold;
                        i = close + 1;
                        continue;
                    }
                }
            }
            buf.append(c);
            i++;
        }
        if (!buf.isEmpty()) appendSpan(out, buf.toString(), curColor, curBold);
        return out;
    }

    /** Reveals the first {@code visibleChars} non-markup characters across spans while preserving style tags. */
    public static List<Span> sliceVisibleChars(List<Span> spans, int visibleChars) {
        if (spans == null || spans.isEmpty() || visibleChars <= 0) return List.of();
        List<Span> out = new ArrayList<>(spans.size());
        int rem = visibleChars;
        for (Span s : spans) {
            if (rem <= 0) break;
            if (s.text().length() <= rem) {
                out.add(s);
                rem -= s.text().length();
            } else {
                out.add(new Span(s.text().substring(0, rem), s.colorRgb(), s.bold()));
                rem = 0;
            }
        }
        return out;
    }

    /** Normalizes each span's text for the target font mode and drops empty spans. */
    public static List<Span> normalize(List<Span> spans, boolean micro) {
        if (spans == null || spans.isEmpty()) return List.of();
        List<Span> out = new ArrayList<>(spans.size());
        for (Span s : spans) {
            String norm = micro ? DialogFonts.normalizeMicroText(s.text()) : DialogFonts.normalizeText(s.text());
            if (!norm.isEmpty()) {
                appendSpan(out, norm, s.colorRgb(), micro ? false : s.bold());
            }
        }
        return out;
    }

    /** Measures the total pixel width of a span sequence in the requested font mode. */
    public static int measure(List<Span> spans, boolean micro, boolean large) {
        if (spans == null || spans.isEmpty()) return 0;
        int total = 0;
        for (Span s : spans) {
            total += measureSpan(s.text(), s.bold(), micro, large);
        }
        return total;
    }

    private static int measureSpan(String text, boolean bold, boolean micro, boolean large) {
        if (text == null || text.isEmpty()) return 0;
        if (micro) return DialogFonts.measureMicro(text);
        if (large) return DialogFonts.measureLarge(text, bold);
        return DialogFonts.measure(text, bold);
    }

    private static int charAdvance(char c, boolean bold, boolean micro, boolean large) {
        if (micro) return DialogFonts.microCharAdvance(c);
        if (large) return DialogFonts.largeCharWidth(c, bold);
        return DialogFonts.charWidth(c, bold);
    }

    /** Truncates a span sequence to fit {@code maxWidth} pixels, appending {@code "..."} when clipped. */
    public static List<Span> truncate(List<Span> spans, int maxWidth, int baseRgb, boolean baseBold, boolean micro, boolean large) {
        if (spans == null || spans.isEmpty() || maxWidth <= 0) return List.of();
        List<Span> norm = normalize(spans, micro);
        if (norm.isEmpty()) return List.of();
        if (measure(norm, micro, large) <= maxWidth) return norm;

        int ellipW = measureSpan("...", !micro && baseBold, micro, large);
        if (ellipW > maxWidth) return List.of();
        int budget = maxWidth - ellipW;
        List<Span> out = new ArrayList<>(norm.size() + 1);
        int used = 0;
        int lastColor = baseRgb & 0xFFFFFF;
        boolean lastBold = !micro && baseBold;

        outer:
        for (Span s : norm) {
            StringBuilder kept = new StringBuilder();
            String txt = s.text();
            for (int i = 0; i < txt.length(); i++) {
                char c = txt.charAt(i);
                int cw = charAdvance(c, s.bold(), micro, large);
                if (used + cw > budget) {
                    if (!kept.isEmpty()) appendSpan(out, kept.toString(), s.colorRgb(), s.bold());
                    lastColor = s.colorRgb();
                    lastBold = s.bold();
                    break outer;
                }
                kept.append(c);
                used += cw;
                lastColor = s.colorRgb();
                lastBold = s.bold();
            }
            if (!kept.isEmpty()) appendSpan(out, kept.toString(), s.colorRgb(), s.bold());
        }
        appendSpan(out, "...", lastColor, lastBold);
        return out;
    }

    /** Word-wraps a span sequence to {@code maxWidth} pixels while preserving inline colors and bold across lines. */
    public static List<List<Span>> wrap(List<Span> spans, int maxWidth, boolean micro, boolean large) {
        if (spans == null || spans.isEmpty() || maxWidth <= 0) return List.of();
        List<List<Span>> lines = new ArrayList<>();
        List<Span> currentLine = new ArrayList<>();
        int lineWidth = 0;

        // Flatten into atomic word / whitespace / newline tokens carrying style
        List<Span> tokens = tokenizeForWrap(spans, micro);
        for (Span tok : tokens) {
            String t = tok.text();
            if ("\n".equals(t)) {
                trimTrailingSpaces(currentLine);
                lines.add(currentLine);
                currentLine = new ArrayList<>();
                lineWidth = 0;
                continue;
            }
            boolean isSpace = t.equals(" ");
            int tw = measureSpan(t, tok.bold(), micro, large);
            if (isSpace) {
                if (currentLine.isEmpty()) continue; // never lead wrapped line with space
                if (lineWidth + tw <= maxWidth) {
                    appendSpan(currentLine, t, tok.colorRgb(), tok.bold());
                    lineWidth += tw;
                } else {
                    trimTrailingSpaces(currentLine);
                    lines.add(currentLine);
                    currentLine = new ArrayList<>();
                    lineWidth = 0;
                }
                continue;
            }
            if (lineWidth + tw <= maxWidth) {
                appendSpan(currentLine, t, tok.colorRgb(), tok.bold());
                lineWidth += tw;
            } else if (tw <= maxWidth) {
                if (!currentLine.isEmpty()) {
                    trimTrailingSpaces(currentLine);
                    lines.add(currentLine);
                    currentLine = new ArrayList<>();
                    lineWidth = 0;
                }
                appendSpan(currentLine, t, tok.colorRgb(), tok.bold());
                lineWidth = tw;
            } else {
                // Word wider than maxWidth: break character by character
                if (!currentLine.isEmpty()) {
                    trimTrailingSpaces(currentLine);
                    lines.add(currentLine);
                    currentLine = new ArrayList<>();
                    lineWidth = 0;
                }
                StringBuilder chunk = new StringBuilder();
                int chunkW = 0;
                for (int i = 0; i < t.length(); i++) {
                    char ch = t.charAt(i);
                    int cw = charAdvance(ch, tok.bold(), micro, large);
                    if (chunkW > 0 && chunkW + cw > maxWidth) {
                        appendSpan(currentLine, chunk.toString(), tok.colorRgb(), tok.bold());
                        lines.add(currentLine);
                        currentLine = new ArrayList<>();
                        chunk.setLength(0);
                        chunkW = 0;
                    }
                    chunk.append(ch);
                    chunkW += cw;
                }
                if (!chunk.isEmpty()) {
                    appendSpan(currentLine, chunk.toString(), tok.colorRgb(), tok.bold());
                    lineWidth = chunkW;
                }
            }
        }
        trimTrailingSpaces(currentLine);
        if (!currentLine.isEmpty() || lines.isEmpty()) {
            lines.add(currentLine);
        }
        return lines;
    }

    private static List<Span> tokenizeForWrap(List<Span> spans, boolean micro) {
        List<Span> out = new ArrayList<>(spans.size() * 2);
        for (Span s : spans) {
            String raw = s.text();
            boolean bold = !micro && s.bold();
            StringBuilder word = new StringBuilder();
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == '\r') continue;
                if (c == '\n') {
                    flushNormalizedWord(out, word, s.colorRgb(), bold, micro);
                    out.add(new Span("\n", s.colorRgb(), bold));
                } else if (c == ' ') {
                    flushNormalizedWord(out, word, s.colorRgb(), bold, micro);
                    out.add(new Span(" ", s.colorRgb(), bold));
                } else {
                    word.append(c);
                }
            }
            flushNormalizedWord(out, word, s.colorRgb(), bold, micro);
        }
        return out;
    }

    private static void flushNormalizedWord(List<Span> out, StringBuilder word, int colorRgb, boolean bold, boolean micro) {
        if (word.isEmpty()) return;
        String norm = micro ? DialogFonts.normalizeMicroText(word.toString()) : DialogFonts.normalizeText(word.toString());
        word.setLength(0);
        if (!norm.isEmpty()) out.add(new Span(norm, colorRgb, bold));
    }

    private static void trimTrailingSpaces(List<Span> line) {
        while (!line.isEmpty()) {
            int lastIdx = line.size() - 1;
            Span last = line.get(lastIdx);
            String t = last.text();
            int end = t.length();
            while (end > 0 && t.charAt(end - 1) == ' ') end--;
            if (end == t.length()) break;
            if (end == 0) line.remove(lastIdx);
            else {
                line.set(lastIdx, new Span(t.substring(0, end), last.colorRgb(), last.bold()));
                break;
            }
        }
    }

    private static void appendSpan(List<Span> list, String text, int colorRgb, boolean bold) {
        if (text == null || text.isEmpty()) return;
        if (!list.isEmpty()) {
            int lastIdx = list.size() - 1;
            Span prev = list.get(lastIdx);
            if (prev.colorRgb() == colorRgb && prev.bold() == bold) {
                list.set(lastIdx, new Span(prev.text() + text, colorRgb, bold));
                return;
            }
        }
        list.add(new Span(text, colorRgb, bold));
    }

    private record TagAction(boolean setColor, int colorRgb, boolean setBold, boolean bold) {}

    private static TagAction classifyTag(String inner, int baseRgb, boolean baseBold, ThemePalette pal) {
        if (inner.isEmpty()) return null;
        String lower = inner.toLowerCase(Locale.ROOT);
        switch (lower) {
            case "b", "bold" -> { return new TagAction(false, 0, true, true); }
            case "/b", "/bold" -> { return new TagAction(false, 0, true, false); }
            case "reset", "r" -> { return new TagAction(true, baseRgb, true, baseBold); }
            case "/color", "/#" -> { return new TagAction(true, baseRgb, false, false); }
            default -> {}
        }
        if (inner.charAt(0) == '$') {
            if (!ThemePalette.hasToken(inner)) return null;
            return new TagAction(true, pal.resolveToken(inner, baseRgb), false, false);
        }
        int hex = parseStrictHex(inner);
        if (hex >= 0) {
            return new TagAction(true, hex, false, false);
        }
        return null;
    }

    private static int parseStrictHex(String s) {
        int start;
        if (s.charAt(0) == '#') start = 1;
        else if (s.length() >= 2 && s.charAt(0) == '0' && (s.charAt(1) == 'x' || s.charAt(1) == 'X')) start = 2;
        else return -1;
        if (s.length() - start != 6) return -1;
        int val = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            int d;
            if (c >= '0' && c <= '9') d = c - '0';
            else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;
            else if (c >= 'A' && c <= 'F') d = c - 'A' + 10;
            else return -1;
            val = (val << 4) | d;
        }
        return val & 0xFFFFFF;
    }
}
