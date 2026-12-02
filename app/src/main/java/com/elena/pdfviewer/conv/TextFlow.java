package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.List;

/** Susun teks beraneka gaya: bungkus baris, jajar, lukis. Dikongsi oleh docx dan pptx. */
public final class TextFlow {

    public static final class Run {
        public String text = "";
        public float size = 11;
        public boolean bold, italic, underline, strike;
        public int color = 0xFF000000;
        public int family = 0;
        /** Anjakan menegak (+ = ke atas) untuk superskrip/subskrip. */
        public float rise = 0;
        public byte[] image;
        public float imgW, imgH;
        public boolean lineBreak, pageBreak, tab;

        public Run copy() {
            Run r = new Run();
            r.text = text; r.size = size; r.bold = bold; r.italic = italic; r.underline = underline;
            r.strike = strike; r.color = color; r.family = family; r.rise = rise;
            return r;
        }
    }

    private static final int TEXT = 0, IMAGE = 1, BREAK = 2, PAGEBREAK = 3, TAB = 4;

    private static final class Atom {
        Run run; String text; float w; boolean space; int kind; float x;
    }

    public static final class Line {
        final List<Atom> atoms = new ArrayList<>();
        float ascent, descent, width;
        boolean last, pageBreakAfter;
        float height;
    }

    public final List<Line> lines = new ArrayList<>();
    public float height;
    private float width, firstIndent;
    private String align = "left";

    public int lineCount() { return lines.size(); }
    public float lineHeight(int i) { return lines.get(i).height; }
    public boolean pageBreakAfter(int i) { return lines.get(i).pageBreakAfter; }

    /**
     * @param lineFactor pengali jarak baris (1.0 = biasa)
     * @param exactLine  jika > 0, tinggi baris tetap dalam pt
     */
    public static TextFlow layout(PageSink m, List<Run> runs, float width, float firstIndent,
                                  float lineFactor, float exactLine, float tabStop, String align) {
        TextFlow f = new TextFlow();
        f.width = Math.max(width, 10f);
        f.firstIndent = firstIndent;
        f.align = align == null ? "left" : align;
        List<Atom> atoms = new ArrayList<>();
        for (Run r : runs) {
            if (r.image != null) {
                Atom a = new Atom(); a.run = r; a.kind = IMAGE; a.w = r.imgW; atoms.add(a);
            } else if (r.pageBreak) {
                Atom a = new Atom(); a.run = r; a.kind = PAGEBREAK; atoms.add(a);
            } else if (r.lineBreak) {
                Atom a = new Atom(); a.run = r; a.kind = BREAK; atoms.add(a);
            } else if (r.tab) {
                Atom a = new Atom(); a.run = r; a.kind = TAB; atoms.add(a);
            } else if (r.text != null && !r.text.isEmpty()) {
                String s = r.text;
                int i = 0;
                while (i < s.length()) {
                    int j = i;
                    boolean sp = Character.isWhitespace(s.charAt(i));
                    while (j < s.length() && Character.isWhitespace(s.charAt(j)) == sp) j++;
                    String tok = s.substring(i, j);
                    if (sp) tok = tok.replace(' ', ' ');
                    Atom a = new Atom(); a.run = r; a.kind = TEXT; a.text = sp ? " " : tok; a.space = sp;
                    a.w = m.measure(a.text, r.size, r.bold, r.italic, r.family);
                    if (sp && tok.length() > 1) a.w *= tok.length();
                    atoms.add(a);
                    i = j;
                }
            }
        }
        Line cur = new Line();
        float x = firstIndent;
        boolean first = true;
        float defSize = runs.isEmpty() ? 11 : runs.get(0).size;
        for (Atom a : atoms) {
            if (a.kind == BREAK || a.kind == PAGEBREAK) {
                if (a.kind == PAGEBREAK) cur.pageBreakAfter = true;
                f.finish(cur, defSize, lineFactor, exactLine, false);
                cur = new Line(); x = 0; first = false;
                continue;
            }
            if (a.kind == TAB) {
                float rel = x;
                float next = (float) (Math.floor(rel / tabStop) + 1) * tabStop;
                a.w = Math.max(next - rel, 4f);
                a.space = true;
            }
            if (a.space && cur.atoms.isEmpty() && !first && a.kind != TAB) continue;
            float avail = f.width;
            if (x + a.w > avail && hasContent(cur) && !a.space) {
                trimTrailing(cur);
                f.finish(cur, defSize, lineFactor, exactLine, false);
                cur = new Line(); x = 0; first = false;
            }
            if (a.kind == TEXT && !a.space && a.w > avail) {
                // perkataan lebih panjang daripada baris: pecah aksara
                String s = a.text;
                int pos = 0;
                while (pos < s.length()) {
                    int end = pos + 1;
                    while (end < s.length() && m.measure(s.substring(pos, end + 1), a.run.size, a.run.bold, a.run.italic, a.run.family) <= avail - x) end++;
                    Atom part = new Atom(); part.run = a.run; part.kind = TEXT; part.text = s.substring(pos, end);
                    part.w = m.measure(part.text, a.run.size, a.run.bold, a.run.italic, a.run.family);
                    if (x + part.w > avail && hasContent(cur)) {
                        trimTrailing(cur);
                        f.finish(cur, defSize, lineFactor, exactLine, false);
                        cur = new Line(); x = 0;
                    }
                    part.x = x; cur.atoms.add(part); x += part.w;
                    pos = end;
                }
                continue;
            }
            a.x = x;
            cur.atoms.add(a);
            x += a.w;
        }
        trimTrailing(cur);
        f.finish(cur, defSize, lineFactor, exactLine, true);
        if (!f.lines.isEmpty()) f.lines.get(f.lines.size() - 1).last = true;
        return f;
    }

    private static boolean hasContent(Line l) {
        for (Atom a : l.atoms) if (!a.space) return true;
        return false;
    }

    private static void trimTrailing(Line l) {
        while (!l.atoms.isEmpty() && l.atoms.get(l.atoms.size() - 1).space
                && l.atoms.get(l.atoms.size() - 1).kind != TAB) l.atoms.remove(l.atoms.size() - 1);
    }

    private void finish(Line l, float defSize, float factor, float exact, boolean isLast) {
        float asc = 0, desc = 0, w = 0;
        for (Atom a : l.atoms) {
            if (a.kind == IMAGE) {
                asc = Math.max(asc, a.run.imgH);
            } else if (a.kind == TEXT || a.kind == TAB) {
                asc = Math.max(asc, a.run.size * 0.95f);
                desc = Math.max(desc, a.run.size * 0.25f);
            }
            w = Math.max(w, a.x + a.w);
        }
        if (l.atoms.isEmpty()) { asc = defSize * 0.95f; desc = defSize * 0.25f; }
        l.ascent = asc; l.descent = desc; l.width = w;
        float natural = asc + desc;
        l.height = exact > 0 ? exact : natural * factor;
        lines.add(l);
        height += l.height;
    }

    /** Lukis baris ke-i dengan sudut kiri-atas (x, y); [x] ialah tepi kiri kawasan teks. */
    public void drawLine(PageSink m, int i, float x, float y) {
        Line l = lines.get(i);
        float baseline = y + l.height - l.descent;
        float offset = 0, extraPerSpace = 0;
        float start = (i == 0 ? firstIndent : 0);
        float avail = width - start;
        float used = l.width - (i == 0 ? 0 : 0);
        float lineStartX = (i == 0 ? firstIndent : 0);
        float textW = l.width - lineStartX;
        if ("center".equals(align)) offset = Math.max(0, (width - lineStartX - textW) / 2f);
        else if ("right".equals(align)) offset = Math.max(0, width - lineStartX - textW);
        else if ("justify".equals(align) && !l.last && !l.pageBreakAfter) {
            int spaces = 0;
            for (Atom a : l.atoms) if (a.space && a.kind == TEXT) spaces++;
            if (spaces > 0) extraPerSpace = Math.max(0, (width - l.width)) / spaces;
        }
        float shift = 0;
        for (Atom a : l.atoms) {
            float ax = x + a.x + offset + shift;
            if (a.kind == TEXT) {
                if (!a.space) {
                    Run r = a.run;
                    m.text(a.text, ax, baseline - r.rise, r.size, r.bold, r.italic, r.family, r.color, r.underline, r.strike);
                } else {
                    Run r = a.run;
                    if (r.underline || r.strike) {
                        float yy = r.underline ? baseline + r.size * 0.12f : baseline - r.size * 0.3f;
                        m.line(ax, yy, ax + a.w, yy, Math.max(0.5f, r.size * 0.05f), r.color);
                    }
                    shift += extraPerSpace;
                }
            } else if (a.kind == IMAGE) {
                m.image(a.run.image, ax, baseline - a.run.imgH, a.run.imgW, a.run.imgH);
            }
        }
    }
}
