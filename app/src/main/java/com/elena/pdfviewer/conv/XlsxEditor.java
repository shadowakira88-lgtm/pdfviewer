package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Penyunting XLSX: ubah nilai/formula sel pada XML helaian (gaya sel dikekalkan). */
public final class XlsxEditor {
    private final Map<String, byte[]> files;
    private final List<String> names = new ArrayList<>();
    private final List<String> paths = new ArrayList<>();
    private final List<String> shared = new ArrayList<>();
    private final List<Sheet> sheets = new ArrayList<>();
    private Document workbook;

    private static final class Sheet {
        Document doc;
        Element data;
        final TreeMap<Integer, Element> rows = new TreeMap<>();
        final HashMap<Long, Element> cells = new HashMap<>();
        int maxRow, maxCol;
        boolean dirty;
    }

    public XlsxEditor(byte[] xlsx) throws Exception {
        files = Ooxml.unzip(xlsx);
        byte[] wb = files.get("xl/workbook.xml");
        if (wb == null) throw new Exception("Not a valid Excel file");
        workbook = Ooxml.dom(wb);
        Map<String, String> rels = Ooxml.rels(files, "xl/workbook.xml");
        Element sh = Ooxml.child(workbook.getDocumentElement(), "sheets");
        for (Element s : Ooxml.children(sh, "sheet")) {
            String p = rels.get(Ooxml.attr(s, "r:id"));
            if (p == null || !files.containsKey(p)) continue;
            names.add(Ooxml.attr(s, "name"));
            paths.add(p);
            sheets.add(null);
        }
        Element sst = Ooxml.root(files, "xl/sharedStrings.xml");
        if (sst != null) for (Element si : Ooxml.children(sst, "si")) {
            StringBuilder sb = new StringBuilder();
            for (Element t : Ooxml.descs(si, "t")) {
                // abaikan teks fonetik (rPh)
                Node par = t.getParentNode();
                if (par instanceof Element && ((Element) par).getTagName().equals("rPh")) continue;
                sb.append(t.getTextContent());
            }
            shared.add(sb.toString());
        }
        if (names.isEmpty()) throw new Exception("This workbook has no sheets");
    }

    public List<String> sheetNames() { return names; }

    private Sheet sheet(int i) throws Exception {
        Sheet s = sheets.get(i);
        if (s != null) return s;
        s = new Sheet();
        s.doc = Ooxml.dom(files.get(paths.get(i)));
        s.data = Ooxml.child(s.doc.getDocumentElement(), "sheetData");
        if (s.data == null) {
            s.data = s.doc.createElement("sheetData");
            s.doc.getDocumentElement().appendChild(s.data);
        }
        int auto = 0;
        for (Element r : Ooxml.children(s.data, "row")) {
            int ri = r.hasAttribute("r") ? (int) Ooxml.fattr(r, "r", 0) : ++auto;
            auto = ri;
            s.rows.put(ri, r);
            int ci = 0;
            for (Element c : Ooxml.children(r, "c")) {
                String ref = Ooxml.attr(c, "r");
                int col = ref == null ? ci + 1 : colIndex(ref);
                ci = col;
                s.cells.put(key(ri, col), c);
                s.maxRow = Math.max(s.maxRow, ri);
                s.maxCol = Math.max(s.maxCol, col);
            }
        }
        sheets.set(i, s);
        return s;
    }

    private static long key(int r, int c) { return (long) r * 100000L + c; }

    /** Baris/lajur guna (berasaskan 1). */
    public int rows(int sheet) throws Exception { return sheet(sheet).maxRow; }
    public int cols(int sheet) throws Exception { return sheet(sheet).maxCol; }

    public static String colName(int c) {
        String s = "";
        while (c > 0) { c--; s = (char) ('A' + c % 26) + s; c /= 26; }
        return s;
    }

    private static int colIndex(String ref) {
        int n = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch >= 'A' && ch <= 'Z') n = n * 26 + (ch - 'A' + 1); else break;
        }
        return Math.max(n, 1);
    }

    /** Teks paparan sel (row/col berasaskan 1). Formula dipaparkan sebagai =... */
    public String get(int sheet, int row, int col) throws Exception {
        Element c = sheet(sheet).cells.get(key(row, col));
        if (c == null) return "";
        Element f = Ooxml.child(c, "f");
        if (f != null && !Ooxml.text(f).isEmpty()) return "=" + Ooxml.text(f);
        String t = Ooxml.attr(c, "t");
        if ("s".equals(t)) {
            try {
                int k = Integer.parseInt(Ooxml.text(Ooxml.child(c, "v")).trim());
                return k >= 0 && k < shared.size() ? shared.get(k) : "";
            } catch (Exception e) { return ""; }
        }
        if ("inlineStr".equals(t)) return Ooxml.text(Ooxml.child(c, "is"));
        if ("b".equals(t)) return "1".equals(Ooxml.text(Ooxml.child(c, "v")).trim()) ? "TRUE" : "FALSE";
        return Ooxml.text(Ooxml.child(c, "v"));
    }

    public void set(int sheet, int row, int col, String text) throws Exception {
        Sheet s = sheet(sheet);
        Element c = s.cells.get(key(row, col));
        if (c == null) {
            if (text.isEmpty()) return;
            c = createCell(s, row, col);
        }
        for (Element ch : OoxmlEdit.childEls(c)) c.removeChild(ch);
        c.removeAttribute("t");
        if (!text.isEmpty()) {
            Document d = s.doc;
            if (text.startsWith("=") && text.length() > 1) {
                Element f = d.createElement("f");
                f.setTextContent(text.substring(1));
                c.appendChild(f);
                markRecalc();
            } else if (isNumber(text)) {
                Element v = d.createElement("v");
                v.setTextContent(text.trim());
                c.appendChild(v);
            } else {
                c.setAttribute("t", "inlineStr");
                Element is = d.createElement("is");
                Element t = d.createElement("t");
                t.setAttribute("xml:space", "preserve");
                t.setTextContent(text);
                is.appendChild(t);
                c.appendChild(is);
            }
        }
        s.dirty = true;
        s.maxRow = Math.max(s.maxRow, text.isEmpty() ? s.maxRow : row);
        s.maxCol = Math.max(s.maxCol, text.isEmpty() ? s.maxCol : col);
    }

    private static boolean isNumber(String t) {
        t = t.trim();
        if (t.isEmpty() || t.length() > 15) return false;
        if (t.length() > 1 && t.charAt(0) == '0' && t.charAt(1) != '.') return false; // kekalkan sifar awalan sebagai teks
        try { Double.parseDouble(t); return !t.endsWith("d") && !t.endsWith("f") && !t.equalsIgnoreCase("nan") && !t.toLowerCase().contains("inf"); }
        catch (Exception e) { return false; }
    }

    private Element createCell(Sheet s, int row, int col) {
        Element r = s.rows.get(row);
        if (r == null) {
            r = s.doc.createElement("row");
            r.setAttribute("r", String.valueOf(row));
            Map.Entry<Integer, Element> after = s.rows.higherEntry(row);
            if (after != null) s.data.insertBefore(r, after.getValue()); else s.data.appendChild(r);
            s.rows.put(row, r);
        }
        r.removeAttribute("spans");
        Element c = s.doc.createElement("c");
        c.setAttribute("r", colName(col) + row);
        Element before = null;
        for (Element ex : Ooxml.children(r, "c")) {
            String ref = Ooxml.attr(ex, "r");
            if (ref != null && colIndex(ref) > col) { before = ex; break; }
        }
        if (before != null) r.insertBefore(c, before); else r.appendChild(c);
        s.cells.put(key(row, col), c);
        return c;
    }

    private void markRecalc() {
        Element root = workbook.getDocumentElement();
        Element cp = Ooxml.child(root, "calcPr");
        if (cp == null) {
            cp = workbook.createElement("calcPr");
            root.appendChild(cp);
        }
        cp.setAttribute("fullCalcOnLoad", "1");
    }

    public byte[] save() throws Exception {
        Map<String, byte[]> rep = new HashMap<>();
        for (int i = 0; i < sheets.size(); i++) {
            Sheet s = sheets.get(i);
            if (s != null && s.dirty) rep.put(paths.get(i), OoxmlEdit.serialize(s.doc));
        }
        if (!rep.isEmpty()) rep.put("xl/workbook.xml", OoxmlEdit.serialize(workbook));
        // formula yang cache nilainya lapuk: buang calcChain supaya Excel membinanya semula
        if (!rep.isEmpty() && files.containsKey("xl/calcChain.xml")) {
            Map<String, byte[]> f2 = new java.util.LinkedHashMap<>(files);
            f2.remove("xl/calcChain.xml");
            byte[] ct = f2.get("[Content_Types].xml");
            if (ct != null) {
                String s = new String(ct, java.nio.charset.StandardCharsets.UTF_8)
                        .replaceAll("<Override[^>]*calcChain[^>]*/>", "");
                rep.put("[Content_Types].xml", s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            byte[] rels = f2.get("xl/_rels/workbook.xml.rels");
            if (rels != null) {
                String s = new String(rels, java.nio.charset.StandardCharsets.UTF_8)
                        .replaceAll("<Relationship[^>]*calcChain[^>]*/>", "");
                rep.put("xl/_rels/workbook.xml.rels", s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return OoxmlEdit.rezip(f2, rep);
        }
        return OoxmlEdit.rezip(files, rep);
    }
}
