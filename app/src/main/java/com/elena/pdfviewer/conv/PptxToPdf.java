package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Element;

/** Penukar PPTX ke PDF asas: satu halaman setiap slaid; bentuk, teks, gambar, jadual. */
public final class PptxToPdf {
    private final PageSink m;
    private Map<String, byte[]> files;
    private Map<String, String> srels;
    private Element layout, master;
    private float sw, sh;

    private PptxToPdf(PageSink m) { this.m = m; }

    public static void convert(byte[] pptx, PageSink sink) throws Exception {
        new PptxToPdf(sink).run(pptx);
    }

    private void run(byte[] pptx) throws Exception {
        files = Ooxml.unzip(pptx);
        Element pres = Ooxml.root(files, "ppt/presentation.xml");
        if (pres == null) throw new Exception("Not a valid PowerPoint file");
        Map<String, String> prels = Ooxml.rels(files, "ppt/presentation.xml");
        Element sz = Ooxml.child(pres, "p:sldSz");
        sw = Ooxml.fattr(sz, "cx", 9144000) / 12700f;
        sh = Ooxml.fattr(sz, "cy", 6858000) / 12700f;
        Element ids = Ooxml.child(pres, "p:sldIdLst");
        boolean any = false;
        for (Element id : Ooxml.children(ids, "p:sldId")) {
            String path = prels.get(Ooxml.attr(id, "r:id"));
            if (path == null) continue;
            slide(path);
            any = true;
        }
        if (!any) m.newPage(sw, sh);
    }

    private static int color(Element holder, int def) {
        if (holder == null) return def;
        Element sf = Ooxml.child(holder, "a:solidFill");
        if (sf == null) return def;
        Element c = Ooxml.child(sf, "a:srgbClr");
        if (c != null) { Integer v = Ooxml.hexColor(Ooxml.attr(c, "val")); if (v != null) return v; }
        Element s = Ooxml.child(sf, "a:schemeClr");
        if (s != null) {
            String v = Ooxml.attr(s, "val");
            if (v == null) return def;
            switch (v) {
                case "tx1": case "dk1": return 0xFF000000;
                case "bg1": case "lt1": return 0xFFFFFFFF;
                case "tx2": case "dk2": return 0xFF44546A;
                case "bg2": case "lt2": return 0xFFE7E6E6;
                case "accent1": return 0xFF4472C4;
                case "accent2": return 0xFFED7D31;
                case "accent3": return 0xFFA5A5A5;
                case "accent4": return 0xFFFFC000;
                case "accent5": return 0xFF5B9BD5;
                case "accent6": return 0xFF70AD47;
                default: return def;
            }
        }
        return def;
    }

    private void slide(String path) throws Exception {
        Element root = Ooxml.root(files, path);
        srels = Ooxml.rels(files, path);
        layout = null; master = null;
        for (String t : srels.values()) {
            if (t.contains("slideLayouts/")) {
                layout = Ooxml.root(files, t);
                Map<String, String> lr = Ooxml.rels(files, t);
                for (String mt : lr.values()) if (mt.contains("slideMasters/")) master = Ooxml.root(files, mt);
            }
        }
        m.newPage(sw, sh);
        // latar
        Element cSld = Ooxml.child(root, "p:cSld");
        Element bg = Ooxml.child(cSld, "p:bg");
        int bgc = 0xFFFFFFFF;
        if (bg != null) bgc = color(Ooxml.child(bg, "p:bgPr"), 0xFFFFFFFF);
        else if (master != null) {
            Element mb = Ooxml.child(Ooxml.child(master, "p:cSld"), "p:bg");
            if (mb != null) bgc = color(Ooxml.child(mb, "p:bgPr"), 0xFFFFFFFF);
        }
        m.rect(0, 0, sw, sh, bgc, 0, 0);
        shapes(Ooxml.child(cSld, "p:spTree"));
    }

    private void shapes(Element tree) throws Exception {
        if (tree == null) return;
        for (Element e : Ooxml.children(tree, null)) {
            switch (e.getTagName()) {
                case "p:sp": sp(e); break;
                case "p:pic": pic(e); break;
                case "p:grpSp": shapes(e); break;
                case "p:graphicFrame": frame(e); break;
                default: break;
            }
        }
    }

    private float[] xfrm(Element holder) {
        Element x = Ooxml.child(holder, "a:xfrm");
        if (x == null) x = Ooxml.child(holder, "p:xfrm");
        if (x == null) return null;
        Element off = Ooxml.child(x, "a:off"), ext = Ooxml.child(x, "a:ext");
        if (off == null || ext == null) return null;
        return new float[]{Ooxml.fattr(off, "x", 0) / 12700f, Ooxml.fattr(off, "y", 0) / 12700f,
                Ooxml.fattr(ext, "cx", 0) / 12700f, Ooxml.fattr(ext, "cy", 0) / 12700f};
    }

    private Element findPh(Element tree, Element ph) {
        if (tree == null || ph == null) return null;
        String idx = Ooxml.attr(ph, "idx"), type = Ooxml.attr(ph, "type");
        for (Element s : Ooxml.children(Ooxml.child(tree, "p:cSld") != null ? Ooxml.child(Ooxml.child(tree, "p:cSld"), "p:spTree") : tree, "p:sp")) {
            Element ph2 = Ooxml.desc(Ooxml.child(s, "p:nvSpPr"), "p:ph");
            if (ph2 == null) continue;
            String i2 = Ooxml.attr(ph2, "idx"), t2 = Ooxml.attr(ph2, "type");
            if (idx != null && idx.equals(i2)) return s;
            if (idx == null && type != null && type.equals(t2)) return s;
            if (type == null && idx == null && t2 == null) return s;
        }
        // jenis tajuk/badan padanan longgar
        if (type != null && (type.equals("ctrTitle") || type.equals("title")))
            for (Element s : Ooxml.children(Ooxml.child(Ooxml.child(tree, "p:cSld"), "p:spTree"), "p:sp")) {
                Element ph2 = Ooxml.desc(Ooxml.child(s, "p:nvSpPr"), "p:ph");
                if (ph2 != null && ("title".equals(Ooxml.attr(ph2, "type")) || "ctrTitle".equals(Ooxml.attr(ph2, "type")))) return s;
            }
        return null;
    }

    private void sp(Element s) {
        Element spPr = Ooxml.child(s, "p:spPr");
        Element ph = Ooxml.desc(Ooxml.child(s, "p:nvSpPr"), "p:ph");
        float[] b = xfrm(spPr);
        if (b == null && ph != null) {
            Element l = findPh(layout, ph);
            if (l != null) b = xfrm(Ooxml.child(l, "p:spPr"));
            if (b == null) {
                Element mm = findPh(master, ph);
                if (mm != null) b = xfrm(Ooxml.child(mm, "p:spPr"));
            }
        }
        if (b == null) return;
        Element geom = Ooxml.child(spPr, "a:prstGeom");
        String prst = geom == null ? "rect" : Ooxml.attr(geom, "prst");
        int fill = Ooxml.child(spPr, "a:solidFill") != null ? color(spPr, 0) : 0;
        Element ln = Ooxml.child(spPr, "a:ln");
        int stroke = ln != null && Ooxml.child(ln, "a:solidFill") != null ? color(ln, 0xFF000000) : 0;
        float lw = ln == null ? 1 : Ooxml.fattr(ln, "w", 12700) / 12700f;
        if ("line".equals(prst) || "straightConnector1".equals(prst)) {
            m.line(b[0], b[1], b[0] + b[2], b[1] + b[3], lw, stroke != 0 ? stroke : 0xFF000000);
        } else if ("ellipse".equals(prst)) {
            m.ellipse(b[0], b[1], b[2], b[3], fill, stroke, lw);
        } else if (fill != 0 || stroke != 0) {
            m.rect(b[0], b[1], b[2], b[3], fill, stroke, lw);
        }
        Element tx = Ooxml.child(s, "p:txBody");
        if (tx != null) text(tx, b, ph);
    }

    private float styleSize(Element ph, int lvl) {
        if (master == null) return 18;
        Element ts = Ooxml.child(master, "p:txStyles");
        if (ts == null) return 18;
        String type = ph == null ? null : Ooxml.attr(ph, "type");
        boolean title = "title".equals(type) || "ctrTitle".equals(type);
        Element st = Ooxml.child(ts, title ? "p:titleStyle" : ph != null ? "p:bodyStyle" : "p:otherStyle");
        Element l = Ooxml.child(st, "a:lvl" + (lvl + 1) + "pPr");
        Element d = Ooxml.child(l, "a:defRPr");
        return d == null ? (title ? 40 : 18) : Ooxml.fattr(d, "sz", 1800) / 100f;
    }

    private void text(Element tx, float[] b, Element ph) {
        Element bp = Ooxml.child(tx, "a:bodyPr");
        float li = Ooxml.fattr(bp, "lIns", 91440) / 12700f, ri = Ooxml.fattr(bp, "rIns", 91440) / 12700f;
        float ti = Ooxml.fattr(bp, "tIns", 45720) / 12700f, bi = Ooxml.fattr(bp, "bIns", 45720) / 12700f;
        String anchor = bp == null ? null : Ooxml.attr(bp, "anchor");
        float w = b[2] - li - ri;
        String type = ph == null ? null : Ooxml.attr(ph, "type");
        boolean title = "title".equals(type) || "ctrTitle".equals(type);
        if (anchor == null && (title)) anchor = "ctr";
        float scale = 1f;
        List<TextFlow> flows = null;
        List<float[]> sp = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            flows = new ArrayList<>();
            sp = new ArrayList<>();
            float total = 0;
            for (Element p : Ooxml.children(tx, "a:p")) {
                Element pPr = Ooxml.child(p, "a:pPr");
                int lvl = (int) Ooxml.fattr(pPr, "lvl", 0);
                float def = styleSize(ph, lvl) * scale;
                String algn = pPr == null ? null : Ooxml.attr(pPr, "algn");
                if (algn == null && ("ctrTitle".equals(type) || "subTitle".equals(type))) algn = "ctr";
                float marL = pPr != null && pPr.hasAttribute("marL") ? Ooxml.fattr(pPr, "marL", 0) / 12700f : (ph != null && !title ? 18f * (lvl + 1) : 0);
                float indent = pPr != null && pPr.hasAttribute("indent") ? Ooxml.fattr(pPr, "indent", 0) / 12700f : (ph != null && !title ? -18f : 0);
                boolean bullet = pPr != null && Ooxml.child(pPr, "a:buChar") != null
                        || pPr == null && ph != null && !title && !"subTitle".equals(type);
                List<TextFlow.Run> runs = new ArrayList<>();
                TextFlow.Run base = new TextFlow.Run();
                base.size = def;
                base.bold = title && false;
                Element defR = Ooxml.child(pPr, "a:defRPr");
                if (defR != null && defR.hasAttribute("sz")) base.size = Ooxml.fattr(defR, "sz", 1800) / 100f * scale;
                runs.add(base.copy());
                if (bullet) {
                    TextFlow.Run mk = base.copy(); mk.text = "•"; runs.add(mk);
                    TextFlow.Run tb = base.copy(); tb.tab = true; runs.add(tb);
                } else { marL = Math.max(marL + Math.min(indent, 0), 0); indent = 0; }
                for (Element c : Ooxml.children(p, null)) {
                    if (c.getTagName().equals("a:r")) {
                        TextFlow.Run r = base.copy();
                        Element rp = Ooxml.child(c, "a:rPr");
                        if (rp != null) {
                            if (rp.hasAttribute("sz")) r.size = Ooxml.fattr(rp, "sz", 1800) / 100f * scale;
                            if (rp.hasAttribute("b")) r.bold = "1".equals(rp.getAttribute("b"));
                            if (rp.hasAttribute("i")) r.italic = "1".equals(rp.getAttribute("i"));
                            if (rp.hasAttribute("u")) r.underline = !"none".equals(rp.getAttribute("u"));
                            if (rp.hasAttribute("strike")) r.strike = !"noStrike".equals(rp.getAttribute("strike"));
                            r.color = color(rp, 0xFF000000);
                            Element lat = Ooxml.child(rp, "a:latin");
                            String face = lat == null ? null : Ooxml.attr(lat, "typeface");
                            if (face != null) {
                                String lf = face.toLowerCase();
                                if (lf.contains("courier") || lf.contains("consolas")) r.family = PageSink.MONO;
                                else if (lf.contains("times") || lf.contains("georgia") || lf.contains("cambria")) r.family = PageSink.SERIF;
                            }
                        }
                        r.text = Ooxml.text(Ooxml.child(c, "a:t"));
                        runs.add(r);
                    } else if (c.getTagName().equals("a:br")) {
                        TextFlow.Run r = base.copy(); r.lineBreak = true; runs.add(r);
                    }
                }
                TextFlow f = TextFlow.layout(m, runs, w - marL, indent, 1.0f, 0, 36f, algn == null ? "left" : algn.equals("ctr") ? "center" : algn.equals("r") ? "right" : algn.equals("just") ? "justify" : "left");
                float spcBef = 0;
                Element sb = Ooxml.child(pPr, "a:spcBef");
                Element sp1 = Ooxml.child(sb, "a:spcPts");
                if (sp1 != null) spcBef = Ooxml.fattr(sp1, "val", 0) / 100f;
                else if (ph != null && !title) spcBef = def * 0.2f;
                flows.add(f);
                sp.add(new float[]{marL, spcBef});
                total += f.height + spcBef;
            }
            if (total <= b[3] - ti - bi + 2 || scale < 0.4f) {
                float y = b[1] + ti;
                if ("ctr".equals(anchor)) y = b[1] + Math.max(ti, (b[3] - total) / 2f);
                else if ("b".equals(anchor)) y = b[1] + Math.max(ti, b[3] - bi - total);
                for (int i = 0; i < flows.size(); i++) {
                    TextFlow f = flows.get(i);
                    y += sp.get(i)[1];
                    for (int k = 0; k < f.lineCount(); k++) {
                        f.drawLine(m, k, b[0] + li + sp.get(i)[0], y);
                        y += f.lineHeight(k);
                    }
                }
                return;
            }
            scale *= 0.85f;
        }
    }

    private void pic(Element p) {
        Element bf = Ooxml.child(p, "p:blipFill");
        Element blip = Ooxml.child(bf, "a:blip");
        float[] b = xfrm(Ooxml.child(p, "p:spPr"));
        if (blip == null || b == null) return;
        String path = srels.get(Ooxml.attr(blip, "r:embed"));
        byte[] d = path == null ? null : files.get(path);
        if (d == null || m.imageSize(d) == null) return;
        m.image(d, b[0], b[1], b[2], b[3]);
    }

    private void frame(Element gf) {
        float[] b = xfrm(gf);
        Element tbl = Ooxml.desc(gf, "a:tbl");
        if (b == null || tbl == null) {
            if (b != null && tbl == null) { /* carta/objek lain: dilangkau */ }
            return;
        }
        Element g = Ooxml.child(tbl, "a:tblGrid");
        List<Float> cw = new ArrayList<>();
        float tot = 0;
        for (Element c : Ooxml.children(g, "a:gridCol")) { float w = Ooxml.fattr(c, "w", 914400) / 12700f; cw.add(w); tot += w; }
        float k = tot > 0 ? b[2] / tot : 1;
        float y = b[1];
        for (Element tr : Ooxml.children(tbl, "a:tr")) {
            float h = Ooxml.fattr(tr, "h", 370840) / 12700f;
            float x = b[0];
            int ci = 0;
            for (Element tc : Ooxml.children(tr, "a:tc")) {
                float w = (ci < cw.size() ? cw.get(ci) : 80) * k;
                Element tcPr = Ooxml.child(tc, "a:tcPr");
                int fill = color(tcPr, 0);
                m.rect(x, y, w, h, fill, 0xFF808080, 0.5f);
                Element tx = Ooxml.child(tc, "a:txBody");
                if (tx != null) {
                    m.clip(x, y, w, h);
                    textCell(tx, x + 4, y + 2, w - 8, h - 4);
                    m.unclip();
                }
                x += w; ci++;
            }
            y += h;
        }
    }

    private void textCell(Element tx, float x, float y, float w, float h) {
        float cy = y;
        for (Element p : Ooxml.children(tx, "a:p")) {
            List<TextFlow.Run> runs = new ArrayList<>();
            TextFlow.Run base = new TextFlow.Run();
            base.size = 14;
            runs.add(base.copy());
            for (Element r : Ooxml.children(p, "a:r")) {
                TextFlow.Run t = base.copy();
                Element rp = Ooxml.child(r, "a:rPr");
                if (rp != null) {
                    if (rp.hasAttribute("sz")) t.size = Ooxml.fattr(rp, "sz", 1400) / 100f;
                    t.bold = "1".equals(rp.getAttribute("b"));
                    t.color = color(rp, 0xFF000000);
                }
                t.text = Ooxml.text(Ooxml.child(r, "a:t"));
                runs.add(t);
            }
            TextFlow f = TextFlow.layout(m, runs, w, 0, 1f, 0, 36f, "left");
            for (int i = 0; i < f.lineCount(); i++) { f.drawLine(m, i, x, cy); cy += f.lineHeight(i); }
        }
    }
}
