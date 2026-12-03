package com.elena.fileviewer;

import com.elena.fileviewer.Engine.Block;
import com.elena.fileviewer.Engine.ImgBox;
import com.elena.fileviewer.Engine.PageInfo;
import com.elena.fileviewer.Engine.TextRun;
import com.elena.fileviewer.Geom.RectF;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Tukar PDF kepada Word (.docx) tanpa pustaka luar. Teks dikumpul sebagai perenggan (fon, saiz, tebal/condong,
 * indent, jarak), gambar diletak sebaris. Halaman lukisan (banyak garis vektor) dimasukkan sebagai gambar.
 */
public final class PdfToWord {
    private PdfToWord() {}

    public interface Progress { void update(int done, int total); }

    public static final class Result {
        public int pages, images, tables;
        public final List<Integer> pictured = new ArrayList<>();
        public final List<Integer> empty = new ArrayList<>();
    }

    /** Halaman dengan lebih daripada ini laluan vektor dianggap lukisan dan dimasukkan sebagai gambar. */
    static final int DRAWING_PATHS = 100;

    private static final class Media {
        final String name;
        final byte[] data;

        Media(String name, byte[] data) { this.name = name; this.data = data; }
    }

    private static final class Docx {
        final StringBuilder body = new StringBuilder();
        final List<Media> media = new ArrayList<>();
        int docPrId = 1;
    }

    public static Result convert(File src, File dst, List<Integer> pages, Progress progress) throws Exception {
        Result res = new Result();
        Docx dx = new Docx();
        try (Engine eng = new Engine(); PDDocument rdoc = Pdf.load(src)) {
            eng.open(src);
            PDFRenderer renderer = new PDFRenderer(rdoc);
            int total = pages.size();
            for (int k = 0; k < total; k++) {
                int pg = pages.get(k);
                if (progress != null) progress.update(k, total);
                PageInfo pi = eng.analyze(pg);
                Engine.ObjectInfo oi = eng.analyzeObjects(pg);
                boolean last = k == total - 1;
                List<Table> tables = detectTables(oi.paths, pi.width, pi.height);
                int other = 0;
                for (RectF p : oi.paths) {
                    boolean inTable = false;
                    for (Table t : tables) if (p.centerX() >= t.bbox.left - 3 && p.centerX() <= t.bbox.right + 3 && p.centerY() >= t.bbox.top - 3 && p.centerY() <= t.bbox.bottom + 3) { inTable = true; break; }
                    if (!inTable) other++;
                }
                if (other > DRAWING_PATHS) {
                    addPicturePage(dx, renderer, pg, pi, last);
                    res.pictured.add(pg + 1);
                    res.images++;
                } else {
                    int imgs = addTextPage(dx, eng, pg, pi, oi, tables, last);
                    res.images += imgs;
                    res.tables += tables.size();
                    if (pi.runs.isEmpty() && imgs == 0) res.empty.add(pg + 1);
                }
                res.pages++;
            }
            if (progress != null) progress.update(total, total);
        }
        write(dst, dx);
        return res;
    }

    // ------------------------------------------------------------------ halaman

    private static String sect(float wPt, float hPt, float l, float r, float t, float b, boolean pageBreak) {
        return "<w:sectPr>" + (pageBreak ? "<w:type w:val=\"nextPage\"/>" : "")
                + "<w:pgSz w:w=\"" + tw(wPt) + "\" w:h=\"" + tw(hPt) + "\"" + (wPt > hPt ? " w:orient=\"landscape\"" : "") + "/>"
                + "<w:pgMar w:top=\"" + tw(t) + "\" w:right=\"" + tw(r) + "\" w:bottom=\"" + tw(b) + "\" w:left=\"" + tw(l)
                + "\" w:header=\"0\" w:footer=\"0\" w:gutter=\"0\"/></w:sectPr>";
    }

    private static int tw(float pt) { return Math.max(0, Math.round(pt * 20f)); }

    private static void addPicturePage(Docx dx, PDFRenderer renderer, int pg, PageInfo pi, boolean last) throws IOException {
        float s = 2.0f; // 144 dpi
        BufferedImage img = renderer.renderImage(pg, s, ImageType.RGB);
        float w = pi.width, h = pi.height - 14f;
        float k = Math.min(1f, h / pi.height);
        String sect = sect(pi.width, pi.height, 0, 0, 0, 0, true);
        String p = "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"auto\"/><w:jc w:val=\"center\"/>"
                + (last ? "" : sect) + "</w:pPr><w:r><w:rPr><w:sz w:val=\"2\"/></w:rPr>"
                + drawing(dx, img, true, pi.width * k, h) + "</w:r></w:p>";
        dx.body.append(p);
        if (last) dx.body.append(sect(pi.width, pi.height, 0, 0, 0, 0, false));
    }

    private static final class Item {
        final float top, left;
        final Block block;
        final ImgBox img;
        final Table table;

        Item(Block b) { block = b; img = null; table = null; top = b.rect.top; left = b.rect.left; }

        Item(ImgBox i) { img = i; block = null; table = null; top = i.rect.top; left = i.rect.left; }

        Item(Table t) { table = t; block = null; img = null; top = t.bbox.top; left = t.bbox.left; }
    }

    /** Jadual bergaris: kotak, garisan lajur (x) dan baris (y). */
    static final class Table {
        RectF bbox;
        float[] xs, ys;
        final List<TextRun> runs = new ArrayList<>();
    }

    // ------------------------------------------------------------------ pra-proses teks

    static String mapChars(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0xF000 && c <= 0xF0FF) {
                switch (c) {
                    case 0xF0B7: case 0xF0A7: case 0xF076: case 0xF06E: sb.append('\u2022'); break;
                    case 0xF0FC: sb.append('\u2713'); break;
                    case 0xF0D8: sb.append('\u27A2'); break;
                    default: break;
                }
            } else if (c == '\u00A0') sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }

    private static boolean isBullet(String t) {
        String s = t.trim();
        if (s.length() == 1) return "\u2022\u25AA\u25CF\u25E6\u2023\u2043-\u2013\u2014\u00B7*o\u2713\u27A2".indexOf(s.charAt(0)) >= 0;
        return s.matches("(\\d{1,3}|[a-zA-Z])[.)]") || s.matches("\\(\\d{1,3}\\)");
    }

    /** Terjemah teks dan gabungkan penanda senarai (bullet / nombor) dengan teks yang mengikutinya. */
    static List<TextRun> prepare(List<TextRun> in, java.util.Map<TextRun, Float> hanging) {
        List<TextRun> mapped = new ArrayList<>();
        for (TextRun r : in) {
            String t = mapChars(r.text);
            if (t.trim().isEmpty()) continue;
            TextRun n = new TextRun(r.rect, t, r.size, r.bold, r.italic, r.family);
            n.fontName = r.fontName;
            mapped.add(n);
        }
        List<TextRun> out = new ArrayList<>();
        boolean[] used = new boolean[mapped.size()];
        for (int i = 0; i < mapped.size(); i++) {
            if (used[i]) continue;
            TextRun b = mapped.get(i);
            if (isBullet(b.text)) {
                int best = -1;
                float bestGap = Float.MAX_VALUE;
                for (int j = 0; j < mapped.size(); j++) {
                    if (j == i || used[j]) continue;
                    TextRun t = mapped.get(j);
                    if (isBullet(t.text)) continue;
                    float gap = t.rect.left - b.rect.right;
                    if (Math.abs(Engine.base(t) - Engine.base(b)) < 0.35f * Math.max(t.size, b.size) && gap > -1f && gap < 4f * Math.max(t.size, b.size) && gap < bestGap) {
                        best = j; bestGap = gap;
                    }
                }
                if (best >= 0) {
                    TextRun t = mapped.get(best);
                    used[best] = true;
                    RectF u = new RectF(b.rect.left, Math.min(b.rect.top, t.rect.top), t.rect.right, Math.max(b.rect.bottom, t.rect.bottom));
                    TextRun m = new TextRun(u, b.text.trim() + "\t" + t.text, t.size, t.bold, t.italic, t.family);
                    m.fontName = t.fontName;
                    hanging.put(m, t.rect.left - b.rect.left);
                    out.add(m);
                    continue;
                }
            }
            out.add(b);
        }
        return out;
    }

    // ------------------------------------------------------------------ jadual

    static List<Table> detectTables(List<RectF> paths, float pageW, float pageH) {
        List<RectF> h = new ArrayList<>(), v = new ArrayList<>();
        for (RectF p : paths) {
            float w = p.width(), ht = p.height();
            if (ht < 3f && w >= 12f) h.add(new RectF(p.left, p.centerY(), p.right, p.centerY()));
            else if (w < 3f && ht >= 12f) v.add(new RectF(p.centerX(), p.top, p.centerX(), p.bottom));
            else if (w >= 8f && ht >= 8f && w * ht < 0.6f * pageW * pageH) {
                h.add(new RectF(p.left, p.top, p.right, p.top)); h.add(new RectF(p.left, p.bottom, p.right, p.bottom));
                v.add(new RectF(p.left, p.top, p.left, p.bottom)); v.add(new RectF(p.right, p.top, p.right, p.bottom));
            }
        }
        List<Table> out = new ArrayList<>();
        if (h.size() < 2 || v.size() < 2 || h.size() + v.size() > 600) return out;
        int n = h.size() + v.size();
        int[] par = new int[n];
        for (int i = 0; i < n; i++) par[i] = i;
        float tol = 2.5f;
        for (int i = 0; i < h.size(); i++) {
            RectF a = h.get(i);
            for (int j = 0; j < v.size(); j++) {
                RectF b = v.get(j);
                if (b.left >= a.left - tol && b.left <= a.right + tol && a.top >= b.top - tol && a.top <= b.bottom + tol) {
                    int x = find(par, i), y = find(par, h.size() + j);
                    if (x != y) par[x] = y;
                }
            }
        }
        java.util.Map<Integer, List<RectF>> hs = new java.util.HashMap<>(), vs = new java.util.HashMap<>();
        for (int i = 0; i < h.size(); i++) hs.computeIfAbsent(find(par, i), k -> new ArrayList<>()).add(h.get(i));
        for (int j = 0; j < v.size(); j++) vs.computeIfAbsent(find(par, h.size() + j), k -> new ArrayList<>()).add(v.get(j));
        for (java.util.Map.Entry<Integer, List<RectF>> en : hs.entrySet()) {
            List<RectF> hl = en.getValue(), vl = vs.get(en.getKey());
            if (vl == null) continue;
            float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (RectF q : hl) { l = Math.min(l, q.left); r = Math.max(r, q.right); t = Math.min(t, q.top); b = Math.max(b, q.bottom); }
            for (RectF q : vl) { l = Math.min(l, q.left); r = Math.max(r, q.right); t = Math.min(t, q.top); b = Math.max(b, q.bottom); }
            float bw = r - l, bh = b - t;
            if (bw < 30f || bh < 12f || bw * bh > 0.9f * pageW * pageH) continue;
            int okH = 0, okV = 0;
            for (RectF q : hl) if (q.width() >= 0.8f * bw) okH++;
            for (RectF q : vl) if (q.height() >= 0.8f * bh) okV++;
            if (okH < 0.6f * hl.size() || okV < 0.6f * vl.size()) continue;
            float[] ys = uniq(hl, true), xs = uniq(vl, false);
            if (ys.length < 2 || xs.length < 2 || ys.length > 120 || xs.length > 40) continue;
            Table tb = new Table();
            tb.bbox = new RectF(xs[0], ys[0], xs[xs.length - 1], ys[ys.length - 1]);
            tb.xs = xs;
            tb.ys = ys;
            out.add(tb);
        }
        return out;
    }

    private static int find(int[] p, int x) { while (p[x] != x) { p[x] = p[p[x]]; x = p[x]; } return x; }

    private static float[] uniq(List<RectF> lines, boolean horizontal) {
        List<Float> vals = new ArrayList<>();
        for (RectF q : lines) vals.add(horizontal ? q.top : q.left);
        java.util.Collections.sort(vals);
        List<Float> out = new ArrayList<>();
        for (float f : vals) if (out.isEmpty() || f - out.get(out.size() - 1) > 2f) out.add(f);
        float[] a = new float[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    static int idx(float[] a, float v) {
        int i = 0;
        for (int k = 0; k < a.length - 1; k++) if (v >= a[k] - 1f) i = k;
        return Math.min(i, a.length - 2);
    }

    private static String tableXml(Table t, float ml, java.util.Map<TextRun, Float> hanging) {
        int rows = t.ys.length - 1, cols = t.xs.length - 1;
        List<List<List<TextRun>>> cell = new ArrayList<>();
        for (int r = 0; r < rows; r++) { List<List<TextRun>> row = new ArrayList<>(); for (int c = 0; c < cols; c++) row.add(new ArrayList<>()); cell.add(row); }
        for (TextRun r : t.runs) cell.get(idx(t.ys, r.rect.centerY())).get(idx(t.xs, r.rect.centerX())).add(r);
        StringBuilder sb = new StringBuilder();
        int total = 0;
        for (int c = 0; c < cols; c++) total += tw(t.xs[c + 1] - t.xs[c]);
        String bd = "w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"000000\"";
        sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"").append(total).append("\" w:type=\"dxa\"/><w:tblInd w:w=\"").append(tw(Math.max(0, t.bbox.left - ml)))
                .append("\" w:type=\"dxa\"/><w:tblBorders><w:top ").append(bd).append("/><w:left ").append(bd).append("/><w:bottom ").append(bd)
                .append("/><w:right ").append(bd).append("/><w:insideH ").append(bd).append("/><w:insideV ").append(bd)
                .append("/></w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:left w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"60\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int c = 0; c < cols; c++) sb.append("<w:gridCol w:w=\"").append(tw(t.xs[c + 1] - t.xs[c])).append("\"/>");
        sb.append("</w:tblGrid>");
        for (int r = 0; r < rows; r++) {
            sb.append("<w:tr><w:trPr><w:trHeight w:val=\"").append(tw(t.ys[r + 1] - t.ys[r])).append("\" w:hRule=\"atLeast\"/></w:trPr>");
            for (int c = 0; c < cols; c++) {
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(tw(t.xs[c + 1] - t.xs[c])).append("\" w:type=\"dxa\"/><w:vAlign w:val=\"center\"/></w:tcPr>");
                List<TextRun> rs = cell.get(r).get(c);
                if (rs.isEmpty()) sb.append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr></w:p>");
                for (Block b : Engine.groupBlocks(rs)) sb.append(paragraph(b, 0f, 0f, null, hanging, false));
                sb.append("</w:tc>");
            }
            sb.append("</w:tr>");
        }
        sb.append("</w:tbl>");
        return sb.toString();
    }

    // ------------------------------------------------------------------ perenggan

    static String fontOf(TextRun r) { return cleanFont(r.fontName, r.family); }

    /** Nama fon PDF mentah -> nama keluarga fon biasa (Arial, Calibri, Times New Roman ...). */
    static String cleanFont(String raw, int family) {
        String n = raw == null ? "" : raw;
        int plus = n.indexOf('+');
        if (plus >= 0 && plus <= 7) n = n.substring(plus + 1);
        int cut = n.length();
        for (char ch : new char[]{'-', ',', '_'}) { int i = n.indexOf(ch); if (i > 0) cut = Math.min(cut, i); }
        n = n.substring(0, cut);
        n = n.replaceAll("(PS)?MT$", "").replaceAll("PS$", "");
        n = n.replaceAll("([a-z])([A-Z])", "$1 $2").replaceAll("([A-Za-z])(\\d)", "$1 $2").trim();
        String l = n.toLowerCase();
        if (l.isEmpty()) return family == 2 ? "Courier New" : family == 1 ? "Times New Roman" : "Arial";
        if (l.equals("carlito")) return "Calibri";
        if (l.equals("caladea")) return "Cambria";
        if (l.equals("liberation sans") || l.equals("arimo") || l.equals("helvetica") || l.equals("helvetica neue")) return "Arial";
        if (l.equals("liberation serif") || l.equals("tinos") || l.equals("times") || l.equals("times roman")) return "Times New Roman";
        if (l.equals("liberation mono") || l.equals("cousine") || l.equals("courier")) return "Courier New";
        if (l.startsWith("dejavu sans")) return "Verdana";
        return n;
    }

    private static String rpr(TextRun r) {
        String font = fontOf(r);
        int sz = Math.max(2, Math.round(r.size * 2f));
        return "<w:rPr><w:rFonts w:ascii=\"" + esc(font) + "\" w:hAnsi=\"" + esc(font) + "\" w:cs=\"" + esc(font) + "\"/>"
                + (r.bold ? "<w:b/>" : "") + (r.italic ? "<w:i/>" : "") + "<w:sz w:val=\"" + sz + "\"/><w:szCs w:val=\"" + sz + "\"/></w:rPr>";
    }

    private static String runXml(TextRun r) {
        StringBuilder sb = new StringBuilder("<w:r>").append(rpr(r));
        String[] parts = r.text.split("\t", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append("<w:tab/>");
            if (!parts[i].isEmpty()) sb.append("<w:t xml:space=\"preserve\">").append(esc(parts[i])).append("</w:t>");
        }
        return sb.append("</w:r>").toString();
    }

    /** Baris-baris yang hampir sama panjang dianggap satu perenggan yang dibungkus: boleh dilaras semula oleh Word. */
    private static boolean wrapped(Block b) {
        if (b.runs.size() < 2) return false;
        float max = 0;
        for (TextRun r : b.runs) max = Math.max(max, r.rect.width());
        for (int i = 0; i < b.runs.size() - 1; i++) if (b.runs.get(i).rect.width() < 0.8f * max) return false;
        return true;
    }

    private static String paragraph(Block b, float before, float indent, String jc, java.util.Map<TextRun, Float> hanging, boolean withIndent) {
        TextRun f = b.first();
        float lh = b.leading() > 0 ? b.leading() : f.size * 1.2f;
        Float hang = hanging.get(f);
        StringBuilder runs = new StringBuilder();
        if (wrapped(b)) {
            for (int i = 0; i < b.runs.size(); i++) {
                TextRun r = b.runs.get(i);
                TextRun x = i == b.runs.size() - 1 ? r : new TextRun(r.rect, r.text + " ", r.size, r.bold, r.italic, r.family);
                x.fontName = r.fontName;
                runs.append(runXml(x));
            }
        } else {
            for (int i = 0; i < b.runs.size(); i++) {
                if (i > 0) runs.append("<w:r><w:br/></w:r>");
                runs.append(runXml(b.runs.get(i)));
            }
        }
        String ind = withIndent
                ? "<w:ind w:left=\"" + tw(indent + (hang != null ? hang : 0f)) + "\"" + (hang != null ? " w:hanging=\"" + tw(hang) + "\"" : "") + "/>"
                : (hang != null ? "<w:ind w:left=\"" + tw(hang) + "\" w:hanging=\"" + tw(hang) + "\"/>" : "");
        return "<w:p><w:pPr><w:spacing w:before=\"" + tw(before) + "\" w:after=\"0\" w:line=\"" + tw(lh) + "\" w:lineRule=\"exact\"/>"
                + ind + (jc == null ? "" : jc) + "%SECT%</w:pPr>" + runs + "</w:p>";
    }

    private static int addTextPage(Docx dx, Engine eng, int pg, PageInfo pi, Engine.ObjectInfo oi, List<Table> tables, boolean last) throws IOException {
        java.util.Map<TextRun, Float> hanging = new java.util.IdentityHashMap<>();
        List<TextRun> runs = prepare(pi.runs, hanging);
        // pisahkan teks dalam jadual
        List<TextRun> free = new ArrayList<>();
        for (TextRun r : runs) {
            Table in = null;
            for (Table t : tables) {
                if (r.rect.centerX() >= t.bbox.left - 1f && r.rect.centerX() <= t.bbox.right + 1f && r.rect.centerY() >= t.bbox.top - 1f && r.rect.centerY() <= t.bbox.bottom + 1f) { in = t; break; }
            }
            if (in != null) in.runs.add(r); else free.add(r);
        }
        // blok bullet berdiri sendiri; selebihnya dikumpul biasa
        List<Block> blocks = new ArrayList<>();
        List<TextRun> plain = new ArrayList<>();
        for (TextRun r : free) {
            if (hanging.containsKey(r)) { List<TextRun> one = new ArrayList<>(); one.add(r); blocks.add(new Block(one)); } else plain.add(r);
        }
        blocks.addAll(Engine.groupBlocks(plain));
        List<ImgBox> imgs = eng.analyzeImages(pg);
        List<Item> items = new ArrayList<>();
        for (Block b : blocks) items.add(new Item(b));
        for (ImgBox i : imgs) items.add(new Item(i));
        for (Table t : tables) items.add(new Item(t));
        items.sort((a, b) -> { int c = Float.compare(a.top, b.top); return c != 0 ? c : Float.compare(a.left, b.left); });

        float minL = Float.MAX_VALUE, maxR = 0;
        for (Item it : items) {
            RectF r = it.block != null ? it.block.rect : it.img != null ? it.img.rect : it.table.bbox;
            minL = Math.min(minL, r.left);
            maxR = Math.max(maxR, r.right);
        }
        if (items.isEmpty()) { minL = 36f; maxR = pi.width - 36f; }
        float ml = clamp(minL, 14f, 120f), mr = clamp(pi.width - maxR, 14f, 120f);
        float mt = 36f, mb = 28f;
        float contentW = pi.width - ml - mr;
        String sect = sect(pi.width, pi.height, ml, mr, mt, mb, true);

        List<String> paras = new ArrayList<>();
        float y = mt;
        for (Item it : items) {
            if (it.block != null) {
                Block b = it.block;
                TextRun f = b.first();
                float lh = b.leading() > 0 ? b.leading() : f.size * 1.2f;
                float h = wrapped(b) ? lh * Math.max(1, Math.round(textLen(b) / Math.max(10f, b.rect.width()))) : lh * b.runs.size();
                if (wrapped(b)) h = lh * b.runs.size();
                float before = clamp(b.rect.top - y, 0, 600f);
                float indent = Math.max(0, b.rect.left - ml);
                String jc = null;
                float cx = (b.rect.left + b.rect.right) / 2f;
                if (!hanging.containsKey(f) && b.rect.width() < 0.8f * contentW && Math.abs(cx - pi.width / 2f) < 6f && b.rect.left - ml > 20f) { jc = "<w:jc w:val=\"center\"/>"; indent = 0; }
                paras.add(paragraph(b, before, indent, jc, hanging, true));
                y = Math.max(y, b.rect.top) + h;
            } else if (it.img != null) {
                ImgBox im = it.img;
                float w = Math.min(im.rect.width(), contentW), hh = im.rect.height() * (w / im.rect.width());
                float before = clamp(im.rect.top - y, 0, 600f);
                float indent = Math.max(0, Math.min(im.rect.left - ml, contentW - w));
                boolean photo = !im.image.getColorModel().hasAlpha();
                paras.add("<w:p><w:pPr><w:spacing w:before=\"" + tw(before) + "\" w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/>"
                        + "<w:ind w:left=\"" + tw(indent) + "\"/>%SECT%</w:pPr><w:r>" + drawing(dx, im.image, photo, w, hh) + "</w:r></w:p>");
                y = Math.max(y, im.rect.top) + hh + 4f;
            } else {
                Table t = it.table;
                float gap = clamp(t.bbox.top - y, 0, 600f);
                String pre = gap > 3f ? "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"" + tw(gap) + "\" w:lineRule=\"exact\"/></w:pPr></w:p>" : "";
                paras.add(pre + tableXml(t, ml, hanging) + "<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"20\" w:lineRule=\"exact\"/>%SECT%</w:pPr></w:p>");
                y = Math.max(y, t.bbox.bottom) + 1f;
            }
        }
        if (paras.isEmpty()) paras.add("<w:p><w:pPr>%SECT%</w:pPr></w:p>");
        StringBuilder page = new StringBuilder();
        for (int i = 0; i < paras.size(); i++) {
            String p = paras.get(i);
            p = p.replace("%SECT%", i == paras.size() - 1 && !last ? sect : "");
            page.append(p);
        }
        dx.body.append(page);
        if (last) dx.body.append(sect(pi.width, pi.height, ml, mr, mt, mb, false));
        return imgs.size();
    }

    private static float textLen(Block b) { return 0f; }

    static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static String drawing(Docx dx, BufferedImage img, boolean jpeg, float wPt, float hPt) throws IOException {
        String ext = jpeg ? "jpeg" : "png";
        BufferedImage out = img;
        if (jpeg && img.getType() != BufferedImage.TYPE_INT_RGB && img.getType() != BufferedImage.TYPE_3BYTE_BGR) {
            out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (jpeg) {
            javax.imageio.ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
            javax.imageio.ImageWriteParam prm = w.getDefaultWriteParam();
            prm.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            prm.setCompressionQuality(0.88f);
            try (javax.imageio.stream.ImageOutputStream ios = ImageIO.createImageOutputStream(bo)) {
                w.setOutput(ios);
                w.write(null, new javax.imageio.IIOImage(out, null, null), prm);
            }
            w.dispose();
        } else {
            ImageIO.write(out, "png", bo);
        }
        int n = dx.media.size() + 1;
        String name = "image" + n + "." + ext;
        dx.media.add(new Media(name, bo.toByteArray()));
        long cx = Math.round(wPt * 12700.0), cy = Math.round(hPt * 12700.0);
        int id = dx.docPrId++;
        return "<w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"" + cx + "\" cy=\"" + cy + "\"/>"
                + "<wp:docPr id=\"" + id + "\" name=\"Picture " + id + "\"/><wp:cNvGraphicFramePr/>"
                + "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:nvPicPr><pic:cNvPr id=\"" + id + "\" name=\"" + name + "\"/><pic:cNvPicPr/></pic:nvPicPr>"
                + "<pic:blipFill><a:blip r:embed=\"rIdImg" + n + "\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
                + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>"
                + "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing>";
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') sb.append("&amp;");
            else if (c == '<') sb.append("&lt;");
            else if (c == '>') sb.append("&gt;");
            else if (c == '"') sb.append("&quot;");
            else if (c == 0x9 || c == 0xA || c == 0xD || c >= 0x20 && c <= 0xD7FF || c >= 0xE000 && c <= 0xFFFD) sb.append(c);
            else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) { sb.append(c).append(s.charAt(++i)); }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ tulis zip

    private static void write(File dst, Docx dx) throws IOException {
        boolean png = false, jpeg = false;
        for (Media m : dx.media) { if (m.name.endsWith(".png")) png = true; else jpeg = true; }
        String ns = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
                + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"";
        StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        for (int i = 0; i < dx.media.size(); i++) {
            rels.append("<Relationship Id=\"rIdImg").append(i + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/")
                    .append(dx.media.get(i).name).append("\"/>");
        }
        rels.append("</Relationships>");
        File tmp = new File(dst.getPath() + ".tmp");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            put(z, "[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + (png ? "<Default Extension=\"png\" ContentType=\"image/png\"/>" : "") + (jpeg ? "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" : "")
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                    + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
            put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            put(z, "word/_rels/document.xml.rels", rels.toString());
            put(z, "word/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                    + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:cs=\"Arial\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>"
                    + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                    + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style></w:styles>");
            put(z, "word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document " + ns + "><w:body>" + dx.body + "</w:body></w:document>");
            for (Media m : dx.media) {
                z.putNextEntry(new ZipEntry("word/media/" + m.name));
                z.write(m.data);
                z.closeEntry();
            }
        }
        java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static void put(ZipOutputStream z, String name, String content) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
