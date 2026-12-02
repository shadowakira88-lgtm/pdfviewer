package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Penukar DOCX ke PDF asas: perenggan, gaya, senarai, jadual, imej sebaris. */
public final class DocxToPdf {
    private final PageSink m;
    private Map<String, byte[]> files;
    private Map<String, String> rels;
    private final Map<String, Element> styles = new HashMap<>();
    private Element defRpr;
    private final Map<String, Element> numLvl = new HashMap<>(); // "numId:ilvl" -> lvl
    private final Map<String, int[]> counters = new HashMap<>();
    private float pw = 595.3f, ph = 841.9f, ml = 72, mr = 72, mt = 72, mb = 72;
    private float y;
    private boolean open;

    private DocxToPdf(PageSink m) { this.m = m; }

    public static void convert(byte[] docx, PageSink sink) throws Exception {
        DocxToPdf d = new DocxToPdf(sink);
        d.run(Ooxml.unzip(docx));
    }

    /** Tukar dengan bahagian zip sedia ada + document.xml yang telah disunting (tanpa zip semula). */
    public static void convert(Map<String, byte[]> parts, byte[] documentXml, PageSink sink) throws Exception {
        Map<String, byte[]> f = new HashMap<>(parts);
        f.put("word/document.xml", documentXml);
        new DocxToPdf(sink).run(f);
    }

    /** Indeks perenggan: mesti sepadan dengan DocxEditor.collect. */
    private final Map<Element, Long> ids = new java.util.IdentityHashMap<>();
    private long idCounter;

    private void indexParas(Element parent) {
        if (parent == null) return;
        for (Element e : Ooxml.children(parent, null)) {
            String t = e.getTagName();
            if (t.equals("w:p")) ids.put(e, idCounter++);
            else if (t.equals("w:body") || t.equals("w:tbl") || t.equals("w:tr") || t.equals("w:tc")
                    || t.equals("w:sdt") || t.equals("w:sdtContent")) indexParas(e);
        }
    }

    private static final class PProps {
        String jc; float left, first, before, after, line = 1f; boolean hasLeft, hasFirst;
        float exact; String numId; int ilvl; boolean num;
    }

    private static final class Block {
        TextFlow flow; float x, before, after, size = 11; long id = -1;
    }

    private void run(Map<String, byte[]> parts) throws Exception {
        files = parts;
        Element doc = Ooxml.root(files, "word/document.xml");
        if (doc == null) throw new Exception("Not a valid Word file");
        rels = Ooxml.rels(files, "word/document.xml");
        indexParas(Ooxml.child(doc, "w:body"));
        loadStyles();
        loadNumbering();
        Element body = Ooxml.child(doc, "w:body");
        // saiz halaman
        List<Element> sects = Ooxml.descs(body, "w:sectPr");
        if (!sects.isEmpty()) {
            Element s = sects.get(sects.size() - 1);
            Element sz = Ooxml.child(s, "w:pgSz");
            Element mg = Ooxml.child(s, "w:pgMar");
            if (sz != null) {
                float w = Ooxml.fattr(sz, "w:w", 0) / 20f, h = Ooxml.fattr(sz, "w:h", 0) / 20f;
                if (w > 100 && h > 100) { pw = w; ph = h; }
            }
            if (mg != null) {
                ml = Ooxml.fattr(mg, "w:left", 1440) / 20f; mr = Ooxml.fattr(mg, "w:right", 1440) / 20f;
                mt = Ooxml.fattr(mg, "w:top", 1440) / 20f; mb = Ooxml.fattr(mg, "w:bottom", 1440) / 20f;
            }
        }
        walk(body);
        if (!open && !started) m.newPage(pw, ph);
    }

    private boolean started;

    private void walk(Element parent) {
        for (Element e : Ooxml.children(parent, null)) {
            String t = e.getTagName();
            if (t.equals("w:p")) paragraph(e);
            else if (t.equals("w:tbl")) table(e);
            else if (t.equals("w:sdt")) walk(Ooxml.child(e, "w:sdtContent"));
        }
    }

    private void ensurePage() {
        if (!open) { m.newPage(pw, ph); open = true; started = true; y = mt; }
    }

    // ---------- gaya ----------

    private void loadStyles() throws Exception {
        Element r = Ooxml.root(files, "word/styles.xml");
        if (r == null) return;
        Element dd = Ooxml.child(r, "w:docDefaults");
        if (dd != null) defRpr = Ooxml.child(Ooxml.child(dd, "w:rPrDefault"), "w:rPr");
        for (Element s : Ooxml.children(r, "w:style")) {
            String id = Ooxml.attr(s, "w:styleId");
            if (id != null) styles.put(id, s);
        }
    }

    private List<Element> chain(String id) {
        List<Element> out = new ArrayList<>();
        int guard = 0;
        while (id != null && styles.containsKey(id) && guard++ < 12) {
            Element s = styles.get(id);
            out.add(0, s);
            Element b = Ooxml.child(s, "w:basedOn");
            id = b == null ? null : Ooxml.attr(b, "w:val");
        }
        return out;
    }

    private static boolean on(Element e) {
        String v = Ooxml.attr(e, "w:val");
        return v == null || !(v.equals("0") || v.equals("false") || v.equals("none"));
    }

    private void applyRpr(Element rPr, TextFlow.Run r) {
        if (rPr == null) return;
        Element e;
        if ((e = Ooxml.child(rPr, "w:b")) != null) r.bold = on(e);
        if ((e = Ooxml.child(rPr, "w:i")) != null) r.italic = on(e);
        if ((e = Ooxml.child(rPr, "w:u")) != null) r.underline = on(e);
        if ((e = Ooxml.child(rPr, "w:strike")) != null) r.strike = on(e);
        if ((e = Ooxml.child(rPr, "w:sz")) != null) r.size = Ooxml.fattr(e, "w:val", 22) / 2f;
        if ((e = Ooxml.child(rPr, "w:color")) != null) {
            Integer c = Ooxml.hexColor(Ooxml.attr(e, "w:val"));
            if (c != null) r.color = c;
        }
        if ((e = Ooxml.child(rPr, "w:vertAlign")) != null) {
            String v = Ooxml.attr(e, "w:val");
            if ("superscript".equals(v)) { r.rise = r.size * 0.35f; r.size *= 0.7f; }
            else if ("subscript".equals(v)) { r.rise = -r.size * 0.15f; r.size *= 0.7f; }
        }
        if ((e = Ooxml.child(rPr, "w:rFonts")) != null) {
            String f = Ooxml.attr(e, "w:ascii");
            if (f != null) {
                String l = f.toLowerCase();
                if (l.contains("courier") || l.contains("consolas") || l.contains("mono")) r.family = PageSink.MONO;
                else if (l.contains("times") || l.contains("georgia") || l.contains("cambria") || l.contains("garamond")
                        || l.contains("serif") && !l.contains("sans")) r.family = PageSink.SERIF;
                else r.family = PageSink.SANS;
            }
        }
    }

    private void applyPpr(Element pPr, PProps p) {
        if (pPr == null) return;
        Element e;
        if ((e = Ooxml.child(pPr, "w:jc")) != null) p.jc = Ooxml.attr(e, "w:val");
        if ((e = Ooxml.child(pPr, "w:ind")) != null) {
            if (e.hasAttribute("w:left")) { p.left = Ooxml.fattr(e, "w:left", 0) / 20f; p.hasLeft = true; }
            else if (e.hasAttribute("w:start")) { p.left = Ooxml.fattr(e, "w:start", 0) / 20f; p.hasLeft = true; }
            if (e.hasAttribute("w:firstLine")) { p.first = Ooxml.fattr(e, "w:firstLine", 0) / 20f; p.hasFirst = true; }
            if (e.hasAttribute("w:hanging")) { p.first = -Ooxml.fattr(e, "w:hanging", 0) / 20f; p.hasFirst = true; }
        }
        if ((e = Ooxml.child(pPr, "w:spacing")) != null) {
            if (e.hasAttribute("w:before")) p.before = Ooxml.fattr(e, "w:before", 0) / 20f;
            if (e.hasAttribute("w:after")) p.after = Ooxml.fattr(e, "w:after", 0) / 20f;
            if (e.hasAttribute("w:line")) {
                float v = Ooxml.fattr(e, "w:line", 240);
                String rule = Ooxml.attr(e, "w:lineRule");
                if ("exact".equals(rule) || "atLeast".equals(rule)) { p.exact = "exact".equals(rule) ? v / 20f : 0; }
                else p.line = v / 240f;
            }
        }
        if ((e = Ooxml.child(pPr, "w:numPr")) != null) {
            Element id = Ooxml.child(e, "w:numId");
            Element lv = Ooxml.child(e, "w:ilvl");
            if (id != null) {
                String nid = Ooxml.attr(id, "w:val");
                if (nid != null && !nid.equals("0")) {
                    p.numId = nid; p.num = true;
                    p.ilvl = lv == null ? 0 : (int) Ooxml.fattr(lv, "w:val", 0);
                } else p.num = false;
            }
        }
    }

    // ---------- penomboran ----------

    private final Map<String, String> numToAbs = new HashMap<>();

    private void loadNumbering() throws Exception {
        Element r = Ooxml.root(files, "word/numbering.xml");
        if (r == null) return;
        Map<String, Element> abs = new HashMap<>();
        for (Element a : Ooxml.children(r, "w:abstractNum")) abs.put(Ooxml.attr(a, "w:abstractNumId"), a);
        for (Element n : Ooxml.children(r, "w:num")) {
            String nid = Ooxml.attr(n, "w:numId");
            Element an = Ooxml.child(n, "w:abstractNumId");
            if (nid == null || an == null) continue;
            String aid = Ooxml.attr(an, "w:val");
            numToAbs.put(nid, aid);
            Element a = abs.get(aid);
            if (a == null) continue;
            for (Element l : Ooxml.children(a, "w:lvl")) numLvl.put(nid + ":" + Ooxml.attr(l, "w:ilvl"), l);
        }
    }

    private String marker(PProps p) {
        Element l = numLvl.get(p.numId + ":" + p.ilvl);
        if (l == null) return "•";
        Element fmt = Ooxml.child(l, "w:numFmt");
        String f = fmt == null ? "decimal" : Ooxml.attr(fmt, "w:val");
        if ("bullet".equals(f) || "none".equals(f)) return "•";
        int[] c = counters.computeIfAbsent(p.numId, k -> new int[10]);
        String key = p.numId;
        c[p.ilvl]++;
        for (int i = p.ilvl + 1; i < 10; i++) c[i] = 0;
        Element lt = Ooxml.child(l, "w:lvlText");
        String txt = lt == null ? "%" + (p.ilvl + 1) + "." : Ooxml.attr(lt, "w:val");
        if (txt == null) txt = "%" + (p.ilvl + 1) + ".";
        for (int i = 0; i < 9; i++) {
            if (txt.contains("%" + (i + 1))) {
                txt = txt.replace("%" + (i + 1), fmtNum(c[i], i == p.ilvl ? f : "decimal"));
            }
        }
        return txt;
    }

    private static String fmtNum(int n, String f) {
        if (n <= 0) n = 1;
        if ("lowerLetter".equals(f) || "upperLetter".equals(f)) {
            String s = "";
            int k = n;
            while (k > 0) { k--; s = (char) ('a' + k % 26) + s; k /= 26; }
            return "upperLetter".equals(f) ? s.toUpperCase() : s;
        }
        if ("lowerRoman".equals(f) || "upperRoman".equals(f)) {
            int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
            String[] r = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
            StringBuilder sb = new StringBuilder();
            int k = n;
            for (int i = 0; i < v.length; i++) while (k >= v[i]) { sb.append(r[i]); k -= v[i]; }
            return "upperRoman".equals(f) ? sb.toString().toUpperCase() : sb.toString();
        }
        return String.valueOf(n);
    }

    // ---------- perenggan ----------

    private Block makeBlock(Element p, float areaW) {
        Element pPr = Ooxml.child(p, "w:pPr");
        PProps pp = new PProps();
        TextFlow.Run base = new TextFlow.Run();
        base.size = 11;
        applyRpr(defRpr, base);
        String sid = null;
        if (pPr != null) {
            Element ps = Ooxml.child(pPr, "w:pStyle");
            if (ps != null) sid = Ooxml.attr(ps, "w:val");
        }
        if (sid == null && styles.containsKey("Normal")) sid = "Normal";
        for (Element s : chain(sid)) {
            applyPpr(Ooxml.child(s, "w:pPr"), pp);
            applyRpr(Ooxml.child(s, "w:rPr"), base);
        }
        applyPpr(pPr, pp);
        if (pPr != null) applyRpr(Ooxml.child(pPr, "w:rPr"), base);

        List<TextFlow.Run> runs = new ArrayList<>();
        TextFlow.Run empty = base.copy();
        runs.add(empty);
        if (pp.num) {
            Element lv = numLvl.get(pp.numId + ":" + pp.ilvl);
            if (lv != null) {
                PProps t = new PProps();
                applyPpr(Ooxml.child(lv, "w:pPr"), t);
                if (!pp.hasLeft && t.hasLeft) { pp.left = t.left; pp.hasLeft = true; }
                if (!pp.hasFirst && t.hasFirst) { pp.first = t.first; pp.hasFirst = true; }
            }
            if (!pp.hasLeft) { pp.left = 36 * (pp.ilvl + 1); pp.hasLeft = true; }
            if (!pp.hasFirst) { pp.first = -18; pp.hasFirst = true; }
            TextFlow.Run mk = base.copy();
            mk.text = marker(pp);
            runs.add(mk);
            TextFlow.Run tab = base.copy();
            tab.tab = true;
            runs.add(tab);
        }
        collect(p, base, runs, areaW - pp.left);
        Block b = new Block();
        Long bid = ids.get(p);
        b.id = bid == null ? -1 : bid;
        b.size = base.size;
        b.x = pp.left;
        b.before = pp.before;
        b.after = pp.after;
        float width = areaW - pp.left;
        b.flow = TextFlow.layout(m, runs, width, pp.first, pp.line, pp.exact, 36f, pp.jc == null ? "left" : normJc(pp.jc));
        return b;
    }

    private static String normJc(String j) {
        if ("both".equals(j) || "distribute".equals(j)) return "justify";
        if ("end".equals(j)) return "right";
        if ("start".equals(j)) return "left";
        return j;
    }

    private void collect(Element parent, TextFlow.Run base, List<TextFlow.Run> out, float maxW) {
        for (Element c : Ooxml.children(parent, null)) {
            String t = c.getTagName();
            if (t.equals("w:r")) {
                TextFlow.Run r = base.copy();
                Element rPr = Ooxml.child(c, "w:rPr");
                if (rPr != null) {
                    Element rs = Ooxml.child(rPr, "w:rStyle");
                    if (rs != null) for (Element s : chain(Ooxml.attr(rs, "w:val"))) applyRpr(Ooxml.child(s, "w:rPr"), r);
                    applyRpr(rPr, r);
                }
                for (Element x : Ooxml.children(c, null)) {
                    String xt = x.getTagName();
                    if (xt.equals("w:t")) {
                        TextFlow.Run tr = r.copy();
                        tr.text = x.getTextContent();
                        out.add(tr);
                    } else if (xt.equals("w:tab")) {
                        TextFlow.Run tr = r.copy(); tr.tab = true; out.add(tr);
                    } else if (xt.equals("w:br") || xt.equals("w:cr")) {
                        TextFlow.Run tr = r.copy();
                        if ("page".equals(Ooxml.attr(x, "w:type"))) tr.pageBreak = true; else tr.lineBreak = true;
                        out.add(tr);
                    } else if (xt.equals("w:drawing") || xt.equals("w:pict")) {
                        TextFlow.Run im = image(x, maxW, r);
                        if (im != null) out.add(im);
                    }
                }
            } else if (t.equals("w:hyperlink") || t.equals("w:smartTag") || t.equals("w:ins") || t.equals("w:sdt")) {
                Element inner = t.equals("w:sdt") ? Ooxml.child(c, "w:sdtContent") : c;
                if (inner != null) {
                    TextFlow.Run b2 = base.copy();
                    if (t.equals("w:hyperlink")) { b2.color = 0xFF0563C1; b2.underline = true; }
                    collect(inner, b2, out, maxW);
                }
            }
        }
    }

    private TextFlow.Run image(Element drawing, float maxW, TextFlow.Run base) {
        Element blip = Ooxml.desc(drawing, "a:blip");
        if (blip == null) return null;
        String id = Ooxml.attr(blip, "r:embed");
        String path = id == null ? null : rels.get(id);
        byte[] data = path == null ? null : files.get(path);
        if (data == null || m.imageSize(data) == null) return null;
        Element ext = Ooxml.desc(drawing, "wp:extent");
        float w = ext == null ? 200 : Ooxml.fattr(ext, "cx", 2540000) / 12700f;
        float h = ext == null ? 150 : Ooxml.fattr(ext, "cy", 1905000) / 12700f;
        if (w > maxW && maxW > 10) { h = h * maxW / w; w = maxW; }
        TextFlow.Run r = base.copy();
        r.image = data; r.imgW = w; r.imgH = h;
        return r;
    }

    private void paragraph(Element p) {
        float areaW = pw - ml - mr;
        Block b = makeBlock(p, areaW);
        place(b);
    }

    private void place(Block b) {
        ensurePage();
        if (y > mt + 0.1f) y += b.before;
        TextFlow f = b.flow;
        for (int i = 0; i < f.lineCount(); i++) {
            float h = f.lineHeight(i);
            if (y + h > ph - mb && y > mt + 0.1f) { open = false; ensurePage(); }
            f.drawLine(m, i, ml + b.x, y);
            if (b.id >= 0) m.hit(b.id, ml + b.x, y, pw - ml - mr - b.x, h, b.size);
            y += h;
            if (f.pageBreakAfter(i)) { open = false; ensurePage(); }
        }
        y += b.after;
    }

    // ---------- jadual ----------

    private void table(Element tbl) {
        float areaW = pw - ml - mr;
        List<Float> grid = new ArrayList<>();
        Element g = Ooxml.child(tbl, "w:tblGrid");
        for (Element c : Ooxml.children(g, "w:gridCol")) grid.add(Ooxml.fattr(c, "w:w", 1000) / 20f);
        float total = 0;
        for (float f : grid) total += f;
        if (grid.isEmpty()) {
            int n = 1;
            for (Element r : Ooxml.children(tbl, "w:tr")) n = Math.max(n, Ooxml.children(r, "w:tc").size());
            for (int i = 0; i < n; i++) grid.add(areaW / n);
            total = areaW;
        }
        float scale = total > areaW ? areaW / total : 1f;
        Element tp = Ooxml.child(tbl, "w:tblPr");
        boolean borders = Ooxml.child(tp, "w:tblBorders") != null;
        Element ts = Ooxml.child(tp, "w:tblStyle");
        if (ts != null) {
            String sid = Ooxml.attr(ts, "w:val");
            if (sid != null && (sid.contains("Grid") || sid.contains("Table") && !sid.equals("TableNormal"))) {
                for (Element s : chain(sid)) if (Ooxml.desc(Ooxml.child(s, "w:tblPr"), "w:insideH") != null
                        || Ooxml.desc(s, "w:tblBorders") != null) borders = true;
            }
        }
        float pad = 5.4f, vpad = 2.5f;
        ensurePage();
        for (Element tr : Ooxml.children(tbl, "w:tr")) {
            List<Element> cells = Ooxml.children(tr, "w:tc");
            List<List<Block>> cellBlocks = new ArrayList<>();
            List<float[]> geo = new ArrayList<>(); // x, w
            List<Integer> fills = new ArrayList<>();
            float rowH = 0, x = 0;
            int col = 0;
            for (Element tc : cells) {
                Element tcPr = Ooxml.child(tc, "w:tcPr");
                int span = 1;
                Element gs = Ooxml.child(tcPr, "w:gridSpan");
                if (gs != null) span = Math.max(1, (int) Ooxml.fattr(gs, "w:val", 1));
                float w = 0;
                for (int i = 0; i < span && col + i < grid.size(); i++) w += grid.get(col + i) * scale;
                if (w <= 0) w = 40;
                Element sh = Ooxml.child(tcPr, "w:shd");
                Integer fill = sh == null ? null : Ooxml.hexColor(Ooxml.attr(sh, "w:fill"));
                fills.add(fill == null ? 0 : fill);
                List<Block> bl = new ArrayList<>();
                float h = 0;
                for (Element p : Ooxml.children(tc, "w:p")) {
                    Block b = makeBlock(p, w - 2 * pad);
                    bl.add(b);
                    h += b.before + b.flow.height + b.after;
                }
                for (Element nt : Ooxml.children(tc, "w:tbl")) {
                    // jadual bersarang: ambil teks sahaja sebagai perenggan
                    Element fake = nt;
                    for (Element p2 : Ooxml.descs(fake, "w:p")) {
                        Block b = makeBlock(p2, w - 2 * pad);
                        bl.add(b);
                        h += b.before + b.flow.height + b.after;
                    }
                }
                cellBlocks.add(bl);
                geo.add(new float[]{x, w});
                rowH = Math.max(rowH, h + 2 * vpad);
                x += w;
                col += span;
            }
            Element trPr = Ooxml.child(tr, "w:trPr");
            Element th = Ooxml.child(trPr, "w:trHeight");
            if (th != null) rowH = Math.max(rowH, Ooxml.fattr(th, "w:val", 0) / 20f);
            rowH = Math.min(rowH, ph - mt - mb);
            if (y + rowH > ph - mb && y > mt + 0.1f) { open = false; ensurePage(); }
            for (int i = 0; i < cellBlocks.size(); i++) {
                float cx = ml + geo.get(i)[0], cw = geo.get(i)[1];
                if (fills.get(i) != 0) m.rect(cx, y, cw, rowH, fills.get(i), 0, 0);
                if (borders) m.rect(cx, y, cw, rowH, 0, 0xFF000000, 0.5f);
                float cy = y + vpad;
                m.clip(cx, y, cw, rowH);
                for (Block b : cellBlocks.get(i)) {
                    cy += b.before;
                    for (int k = 0; k < b.flow.lineCount(); k++) {
                        b.flow.drawLine(m, k, cx + pad + b.x, cy);
                        if (b.id >= 0) m.hit(b.id, cx + pad + b.x, cy, Math.max(10f, cw - 2 * pad - b.x), b.flow.lineHeight(k), b.size);
                        cy += b.flow.lineHeight(k);
                    }
                    cy += b.after;
                }
                m.unclip();
            }
            y += rowH;
        }
        y += 6;
    }
}
