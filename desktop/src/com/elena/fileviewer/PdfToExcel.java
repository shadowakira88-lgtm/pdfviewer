package com.elena.fileviewer;

import com.elena.fileviewer.Engine.Block;
import com.elena.fileviewer.Engine.TextRun;
import com.elena.fileviewer.PdfExtract.Page;
import com.elena.fileviewer.PdfToWord.Result;
import com.elena.fileviewer.PdfToWord.Table;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;

/** Tukar PDF kepada Excel (.xlsx): satu helaian bagi setiap halaman; jadual bergaris jadi sel, teks disusun ikut baris/lajur. */
public final class PdfToExcel {
    private PdfToExcel() {}

    private static final class Cell {
        String text;
        boolean bold, border;
    }

    private static final class Line {
        float top, bottom, size;
        final List<float[]> pos = new ArrayList<>(); // {left, right}
        final List<Cell> cells = new ArrayList<>();
    }

    private static final class Sheet {
        final String name;
        final TreeMap<Integer, TreeMap<Integer, Cell>> rows = new TreeMap<>();
        int maxCol;
        Sheet(String n) { name = n; }
    }

    public static Result convert(File src, File dst, List<Integer> pages, PdfToWord.Progress progress) throws Exception {
        Result res = new Result();
        List<Sheet> sheets = new ArrayList<>();
        try (Engine eng = new Engine()) {
            eng.open(src);
            int total = pages.size();
            for (int k = 0; k < total; k++) {
                int pg = pages.get(k);
                if (progress != null) progress.update(k, total);
                Page p = PdfExtract.load(eng, pg, false);
                Sheet sh = new Sheet("Page " + (pg + 1));
                build(sh, p);
                if (sh.rows.isEmpty()) res.empty.add(pg + 1);
                if (p.drawing) res.pictured.add(pg + 1);
                res.tables += p.tables.size();
                sheets.add(sh);
                res.pages++;
            }
            if (progress != null) progress.update(total, total);
        }
        write(dst, sheets);
        return res;
    }

    // ------------------------------------------------------------------ bina helaian

    private static void build(Sheet sh, Page p) {
        // 1. baris teks bebas
        List<TextRun> runs = new ArrayList<>(p.free);
        runs.sort((a, b) -> { int c = Float.compare(Engine.base(a), Engine.base(b)); return c != 0 ? c : Float.compare(a.rect.left, b.rect.left); });
        List<List<TextRun>> lines = new ArrayList<>();
        List<TextRun> cur = null;
        float curBase = 0;
        for (TextRun r : runs) {
            float b = Engine.base(r);
            if (cur == null || Math.abs(b - curBase) > 0.5f * r.size) { cur = new ArrayList<>(); lines.add(cur); curBase = b; }
            cur.add(r);
        }
        List<Line> ls = new ArrayList<>();
        for (List<TextRun> l : lines) {
            l.sort((a, b) -> Float.compare(a.rect.left, b.rect.left));
            Line ln = new Line();
            ln.top = Float.MAX_VALUE; ln.bottom = 0;
            TextRun prev = null;
            StringBuilder sb = null;
            boolean bold = false;
            float left = 0, right = 0;
            for (TextRun r : l) {
                ln.top = Math.min(ln.top, r.rect.top); ln.bottom = Math.max(ln.bottom, r.rect.bottom); ln.size = Math.max(ln.size, r.size);
                String t = r.text.replace('\t', ' ').trim();
                if (t.isEmpty()) continue;
                if (prev != null && r.rect.left - prev.rect.right < 0.6f * Math.max(r.size, prev.size)) {
                    float gap = r.rect.left - prev.rect.right;
                    sb.append(gap > 0.15f * r.size ? " " : "").append(t);
                    right = r.rect.right;
                    bold &= r.bold;
                } else {
                    if (sb != null) addCell(ln, sb, bold, left, right);
                    sb = new StringBuilder(t);
                    bold = r.bold; left = r.rect.left; right = r.rect.right;
                }
                prev = r;
            }
            if (sb != null) addCell(ln, sb, bold, left, right);
            if (!ln.cells.isEmpty()) ls.add(ln);
        }
        // 2. lajur: kelompokkan kedudukan kiri
        List<Float> lefts = new ArrayList<>();
        for (Line ln : ls) for (float[] ps : ln.pos) lefts.add(ps[0]);
        Collections.sort(lefts);
        List<Float> cols = new ArrayList<>();
        float prevLeft = -1e9f;
        for (float f : lefts) { if (f - prevLeft > 10f) cols.add(f); prevLeft = f; }

        // 3. susun item mengikut kedudukan menegak
        List<Object> items = new ArrayList<>();
        items.addAll(ls);
        items.addAll(p.tables);
        items.sort((a, b) -> Float.compare(topOf(a), topOf(b)));
        int row = 1;
        float lastBottom = -1;
        float lastSize = 12;
        for (Object it : items) {
            float top = topOf(it);
            if (lastBottom >= 0 && top - lastBottom > 1.8f * lastSize) row++;
            if (it instanceof Line) {
                Line ln = (Line) it;
                TreeMap<Integer, Cell> r = sh.rows.computeIfAbsent(row, x -> new TreeMap<>());
                int minNext = 0;
                for (int i = 0; i < ln.cells.size(); i++) {
                    int c = colIndex(cols, ln.pos.get(i)[0]);
                    if (c < minNext) c = minNext;
                    r.put(c, ln.cells.get(i));
                    minNext = c + 1;
                    sh.maxCol = Math.max(sh.maxCol, c);
                }
                row++;
                lastBottom = ln.bottom; lastSize = ln.size;
            } else {
                Table t = (Table) it;
                int nr = t.ys.length - 1, nc = t.xs.length - 1;
                java.util.List<List<List<TextRun>>> grid = new ArrayList<>();
                for (int r = 0; r < nr; r++) { List<List<TextRun>> g = new ArrayList<>(); for (int c = 0; c < nc; c++) g.add(new ArrayList<>()); grid.add(g); }
                for (TextRun r : t.runs) grid.get(PdfToWord.idx(t.ys, r.rect.centerY())).get(PdfToWord.idx(t.xs, r.rect.centerX())).add(r);
                for (int r = 0; r < nr; r++) {
                    TreeMap<Integer, Cell> rr = sh.rows.computeIfAbsent(row, x -> new TreeMap<>());
                    for (int c = 0; c < nc; c++) {
                        Cell cell = new Cell();
                        cell.border = true;
                        StringBuilder sb = new StringBuilder();
                        boolean all = !grid.get(r).get(c).isEmpty();
                        for (Block b : Engine.groupBlocks(grid.get(r).get(c))) {
                            for (TextRun tr : b.runs) { if (sb.length() > 0) sb.append(' '); sb.append(tr.text.replace('\t', ' ').trim()); all &= tr.bold; }
                        }
                        cell.text = sb.toString();
                        cell.bold = all;
                        rr.put(c, cell);
                    }
                    sh.maxCol = Math.max(sh.maxCol, nc - 1);
                    row++;
                }
                lastBottom = t.bbox.bottom; lastSize = 12;
            }
        }
    }

    private static void addCell(Line ln, StringBuilder sb, boolean bold, float left, float right) {
        Cell c = new Cell();
        c.text = sb.toString();
        c.bold = bold;
        ln.cells.add(c);
        ln.pos.add(new float[]{left, right});
    }

    private static float topOf(Object o) { return o instanceof Line ? ((Line) o).top : ((Table) o).bbox.top; }

    private static int colIndex(List<Float> cols, float left) {
        int best = 0;
        for (int i = 0; i < cols.size(); i++) if (left >= cols.get(i) - 10f) best = i;
        return best;
    }

    // ------------------------------------------------------------------ XML

    private static String colName(int c) {
        StringBuilder s = new StringBuilder();
        for (int n = c + 1; n > 0; n = (n - 1) / 26) s.insert(0, (char) ('A' + (n - 1) % 26));
        return s.toString();
    }

    private static boolean isNumber(String t) {
        String s = t.trim().replace(",", "");
        if (s.isEmpty() || s.length() > 15 || !s.matches("-?\\d+(\\.\\d+)?")) return false;
        String d = s.startsWith("-") ? s.substring(1) : s;
        return !(d.length() > 1 && d.startsWith("0") && !d.startsWith("0."));
    }

    private static String sheetXml(Sheet sh) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        int cols = sh.maxCol + 1;
        double[] w = new double[cols];
        for (java.util.Map.Entry<Integer, TreeMap<Integer, Cell>> r : sh.rows.entrySet())
            for (java.util.Map.Entry<Integer, Cell> c : r.getValue().entrySet()) w[c.getKey()] = Math.max(w[c.getKey()], Math.min(60, c.getValue().text.length() * 1.15 + 2));
        if (!sh.rows.isEmpty()) {
            sb.append("<cols>");
            for (int i = 0; i < cols; i++) sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(String.format(java.util.Locale.ROOT, "%.1f", Math.max(8, w[i]))).append("\" customWidth=\"1\"/>");
            sb.append("</cols>");
        }
        sb.append("<sheetData>");
        for (java.util.Map.Entry<Integer, TreeMap<Integer, Cell>> r : sh.rows.entrySet()) {
            sb.append("<row r=\"").append(r.getKey()).append("\">");
            for (java.util.Map.Entry<Integer, Cell> e : r.getValue().entrySet()) {
                Cell c = e.getValue();
                int style = (c.border ? 2 : 0) + (c.bold ? 1 : 0);
                String ref = colName(e.getKey()) + r.getKey();
                if (c.text.isEmpty()) sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\"/>");
                else if (isNumber(c.text)) sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\"><v>").append(c.text.trim().replace(",", "")).append("</v></c>");
                else sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(PdfToWord.esc(c.text)).append("</t></is></c>");
            }
            sb.append("</row>");
        }
        sb.append("</sheetData></worksheet>");
        return sb.toString();
    }

    private static void write(File dst, List<Sheet> sheets) throws IOException {
        String H = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
        File tmp = new File(dst.getPath() + ".tmp");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            StringBuilder ct = new StringBuilder(H + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                    + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
            StringBuilder wb = new StringBuilder(H + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
            StringBuilder rels = new StringBuilder(H + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
            for (int i = 0; i < sheets.size(); i++) {
                int n = i + 1;
                ct.append("<Override PartName=\"/xl/worksheets/sheet").append(n).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                wb.append("<sheet name=\"").append(PdfToWord.esc(sheets.get(i).name)).append("\" sheetId=\"").append(n).append("\" r:id=\"rId").append(n).append("\"/>");
                rels.append("<Relationship Id=\"rId").append(n).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(n).append(".xml\"/>");
            }
            ct.append("</Types>");
            wb.append("</sheets></workbook>");
            rels.append("<Relationship Id=\"rIdSt\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
            PdfToWord.put(z, "[Content_Types].xml", ct.toString());
            PdfToWord.put(z, "_rels/.rels", H + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            PdfToWord.put(z, "xl/workbook.xml", wb.toString());
            PdfToWord.put(z, "xl/_rels/workbook.xml.rels", rels.toString());
            PdfToWord.put(z, "xl/styles.xml", H + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                    + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                    + "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>"
                    + "<border><left style=\"thin\"><color auto=\"1\"/></left><right style=\"thin\"><color auto=\"1\"/></right><top style=\"thin\"><color auto=\"1\"/></top><bottom style=\"thin\"><color auto=\"1\"/></bottom><diagonal/></border></borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"4\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\"/></cellXfs>"
                    + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>");
            for (int i = 0; i < sheets.size(); i++) PdfToWord.put(z, "xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(sheets.get(i)));
        }
        java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
