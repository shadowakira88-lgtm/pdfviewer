package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/** Penukar XLSX ke PDF asas: setiap helaian dipaparkan sebagai grid yang dipecah ikut halaman. */
public final class XlsxToPdf {
    private XlsxToPdf() {}

    private static final class Cell { String text; boolean num; boolean bold; int fill; int col; }

    /** ID sel untuk hit(): helaian, baris, lajur (berasaskan 1; helaian berasaskan 0). */
    public static long cellId(int sheet, int row, int col) { return ((long) sheet << 40) | ((long) row << 16) | col; }
    public static int idSheet(long id) { return (int) (id >> 40); }
    public static int idRow(long id) { return (int) ((id >> 16) & 0xFFFFFF); }
    public static int idCol(long id) { return (int) (id & 0xFFFF); }

    public static void convert(byte[] xlsx, PageSink m) throws Exception {
        Map<String, byte[]> files = Ooxml.unzip(xlsx);
        Element wb = Ooxml.root(files, "xl/workbook.xml");
        if (wb == null) throw new Exception("Not a valid Excel file");
        Map<String, String> wrels = Ooxml.rels(files, "xl/workbook.xml");
        List<String> shared = new ArrayList<>();
        Element sst = Ooxml.root(files, "xl/sharedStrings.xml");
        if (sst != null) for (Element si : Ooxml.children(sst, "si")) {
            StringBuilder sb = new StringBuilder();
            for (Element t : Ooxml.descs(si, "t")) sb.append(t.getTextContent());
            shared.add(sb.toString());
        }
        // gaya sel: tebal + warna isi
        List<Boolean> fontBold = new ArrayList<>();
        List<Integer> fills = new ArrayList<>();
        List<int[]> xfs = new ArrayList<>(); // fontId, fillId
        Element st = Ooxml.root(files, "xl/styles.xml");
        if (st != null) {
            Element fo = Ooxml.child(st, "fonts");
            for (Element f : Ooxml.children(fo, "font")) fontBold.add(Ooxml.child(f, "b") != null);
            Element fl = Ooxml.child(st, "fills");
            for (Element f : Ooxml.children(fl, "fill")) {
                Element pf = Ooxml.child(f, "patternFill");
                Element fg = Ooxml.child(pf, "fgColor");
                Integer c = fg == null ? null : Ooxml.hexColor(tail6(Ooxml.attr(fg, "rgb")));
                fills.add("solid".equals(Ooxml.attr(pf, "patternType")) && c != null ? c : 0);
            }
            Element cx = Ooxml.child(st, "cellXfs");
            for (Element x : Ooxml.children(cx, "xf"))
                xfs.add(new int[]{(int) Ooxml.fattr(x, "fontId", 0), (int) Ooxml.fattr(x, "fillId", 0)});
        }
        Element sheets = Ooxml.child(wb, "sheets");
        boolean any = false;
        int sheetIdx = -1;
        for (Element sh : Ooxml.children(sheets, "sheet")) {
            String path = wrels.get(Ooxml.attr(sh, "r:id"));
            if (path == null || !files.containsKey(path)) continue;
            sheetIdx++;
            Element ws = Ooxml.root(files, path);
            if (ws == null) continue;
            if (drawSheet(m, ws, shared, fontBold, fills, xfs, sheetIdx)) any = true;
        }
        if (!any) m.newPage(595.3f, 841.9f);
    }

    private static String tail6(String s) { return s == null ? null : s.length() >= 6 ? s.substring(s.length() - 6) : s; }

    private static boolean drawSheet(PageSink m, Element ws, List<String> shared, List<Boolean> fontBold,
                                     List<Integer> fills, List<int[]> xfs, int sheetIdx) {
        Element sd = Ooxml.child(ws, "sheetData");
        if (sd == null) return false;
        Map<Integer, Float> colW = new HashMap<>();
        Element cols = Ooxml.child(ws, "cols");
        for (Element c : Ooxml.children(cols, "col")) {
            int mn = (int) Ooxml.fattr(c, "min", 1), mx = (int) Ooxml.fattr(c, "max", mn);
            float w = Ooxml.fattr(c, "width", 8.43f) * 5.6f;
            for (int i = mn; i <= Math.min(mx, mn + 200); i++) colW.put(i, w);
        }
        float defCol = 8.43f * 5.6f;
        List<List<Cell>> rows = new ArrayList<>();
        List<Float> rowH = new ArrayList<>();
        List<Integer> rowNo = new ArrayList<>();
        int maxCol = 0;
        int autoRow = 0;
        for (Element r : Ooxml.children(sd, "row")) {
            int rn = r.hasAttribute("r") ? (int) Ooxml.fattr(r, "r", 0) : autoRow + 1;
            autoRow = rn;
            rowNo.add(rn);
            List<Cell> cells = new ArrayList<>();
            int idx = 0;
            for (Element c : Ooxml.children(r, "c")) {
                String ref = Ooxml.attr(c, "r");
                int col = ref == null ? idx + 1 : colIndex(ref);
                idx = col;
                String t = Ooxml.attr(c, "t");
                String v = Ooxml.text(Ooxml.child(c, "v"));
                String text;
                boolean num = false;
                if ("s".equals(t)) {
                    int k = parse(v);
                    text = k >= 0 && k < shared.size() ? shared.get(k) : "";
                } else if ("inlineStr".equals(t)) {
                    text = Ooxml.text(Ooxml.child(c, "is"));
                } else if ("b".equals(t)) {
                    text = "1".equals(v) ? "TRUE" : "FALSE";
                } else {
                    text = v;
                    num = !"str".equals(t) && !"e".equals(t) && v.length() > 0;
                    if (num) text = niceNum(v);
                }
                if (text == null || text.isEmpty()) {
                    // sel kosong tetapi mungkin berwarna
                }
                Cell ce = new Cell();
                ce.text = text == null ? "" : text; ce.num = num; ce.col = col;
                int s = (int) Ooxml.fattr(c, "s", 0);
                if (s >= 0 && s < xfs.size()) {
                    int[] xf = xfs.get(s);
                    ce.bold = xf[0] < fontBold.size() && fontBold.get(xf[0]);
                    ce.fill = xf[1] < fills.size() ? fills.get(xf[1]) : 0;
                }
                cells.add(ce);
                maxCol = Math.max(maxCol, col);
            }
            rows.add(cells);
            rowH.add(Ooxml.fattr(r, "ht", 15f));
        }
        if (rows.isEmpty()) return false;
        float pw = 841.9f, ph = 595.3f, mg = 28;
        // pecahkan lajur ke kumpulan halaman
        List<int[]> groups = new ArrayList<>();
        float acc = 0; int start = 1;
        for (int c = 1; c <= maxCol; c++) {
            float w = colW.containsKey(c) ? colW.get(c) : defCol;
            if (acc + w > pw - 2 * mg && c > start) { groups.add(new int[]{start, c - 1}); start = c; acc = 0; }
            acc += w;
        }
        groups.add(new int[]{start, maxCol});
        float fs = 9f;
        for (int[] g : groups) {
            int ri = 0;
            while (ri < rows.size()) {
                m.newPage(pw, ph);
                float y = mg;
                // kira x lajur
                Map<Integer, Float> cx = new HashMap<>();
                float x = mg;
                for (int c = g[0]; c <= g[1]; c++) { cx.put(c, x); x += colW.containsKey(c) ? colW.get(c) : defCol; }
                while (ri < rows.size()) {
                    float h = Math.max(rowH.get(ri), 12f);
                    if (y + h > ph - mg && y > mg) break;
                    for (Cell ce : rows.get(ri)) {
                        if (ce.col < g[0] || ce.col > g[1]) continue;
                        float w = colW.containsKey(ce.col) ? colW.get(ce.col) : defCol;
                        float px = cx.get(ce.col);
                        if (ce.fill != 0) m.rect(px, y, w, h, ce.fill, 0, 0);
                    }
                    for (int c = g[0]; c <= g[1]; c++) {
                        float w = colW.containsKey(c) ? colW.get(c) : defCol;
                        m.rect(cx.get(c), y, w, h, 0, 0xFFD0D0D0, 0.4f);
                        m.hit(cellId(sheetIdx, rowNo.get(ri), c), cx.get(c), y, w, h, fs);
                    }
                    for (Cell ce : rows.get(ri)) {
                        if (ce.col < g[0] || ce.col > g[1] || ce.text.isEmpty()) continue;
                        float w = colW.containsKey(ce.col) ? colW.get(ce.col) : defCol;
                        float px = cx.get(ce.col);
                        String s = ce.text.replace('\n', ' ');
                        float tw = m.measure(s, fs, ce.bold, false, PageSink.SANS);
                        float tx = ce.num ? px + w - 2 - tw : px + 2;
                        m.clip(px, y, w, h);
                        m.text(s, Math.max(px + 1, tx), y + h - Math.max(2.5f, (h - fs) / 2f + 1.5f), fs, ce.bold, false, PageSink.SANS, 0xFF000000, false, false);
                        m.unclip();
                    }
                    y += h;
                    ri++;
                }
            }
        }
        return true;
    }

    private static int parse(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return -1; } }

    private static String niceNum(String v) {
        try {
            double d = Double.parseDouble(v);
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            String s = String.format(java.util.Locale.ROOT, "%.10g", d);
            if (s.contains("e")) return v;
            if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
            return s;
        } catch (Exception e) { return v; }
    }

    private static int colIndex(String ref) {
        int n = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch >= 'A' && ch <= 'Z') n = n * 26 + (ch - 'A' + 1); else break;
        }
        return Math.max(n, 1);
    }
}
