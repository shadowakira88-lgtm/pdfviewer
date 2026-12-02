package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Penyunting DOCX: ubah teks perenggan, tambah/padam perenggan, tebal/condong. */
public final class DocxEditor {
    public static final class Para {
        public Element el;
        public String text, orig;
        public boolean inTable;
        Para(Element e, String t, boolean tb) { el = e; text = t; orig = t; inTable = tb; }
    }

    private final Map<String, byte[]> files;
    private final Document doc;
    public final List<Para> paras = new ArrayList<>();

    public DocxEditor(byte[] docx) throws Exception {
        files = Ooxml.unzip(docx);
        byte[] d = files.get("word/document.xml");
        if (d == null) throw new Exception("Not a valid Word file");
        doc = Ooxml.dom(d);
        collect(doc.getDocumentElement());
    }

    private void collect(Element parent) {
        for (Element e : OoxmlEdit.childEls(parent)) {
            String t = e.getTagName();
            if (t.equals("w:p")) paras.add(new Para(e, textOf(e), insideTable(e)));
            else if (t.equals("w:body") || t.equals("w:tbl") || t.equals("w:tr") || t.equals("w:tc") || t.equals("w:sdt")
                    || t.equals("w:sdtContent")) collect(e);
        }
    }

    private static boolean insideTable(Element e) {
        for (Node n = e.getParentNode(); n instanceof Element; n = n.getParentNode()) {
            if (((Element) n).getTagName().equals("w:tc")) return true;
        }
        return false;
    }

    private static String textOf(Element p) {
        StringBuilder sb = new StringBuilder();
        walkText(p, sb);
        return sb.toString();
    }

    private static void walkText(Element e, StringBuilder sb) {
        for (Element c : OoxmlEdit.childEls(e)) {
            String t = c.getTagName();
            if (t.equals("w:t")) sb.append(c.getTextContent());
            else if (t.equals("w:tab")) sb.append('\t');
            else if (t.equals("w:br") || t.equals("w:cr")) {
                if (!"page".equals(c.getAttribute("w:type"))) sb.append('\n');
            } else if (t.equals("w:r") || t.equals("w:hyperlink") || t.equals("w:smartTag") || t.equals("w:ins")) walkText(c, sb);
        }
    }

    private static List<Element> runs(Element p) {
        List<Element> out = new ArrayList<>();
        for (Element c : OoxmlEdit.childEls(p)) {
            String t = c.getTagName();
            if (t.equals("w:r")) out.add(c);
            else if (t.equals("w:hyperlink") || t.equals("w:smartTag") || t.equals("w:ins")) out.addAll(runs(c));
        }
        return out;
    }

    private static boolean hasDrawing(Element r) {
        for (Element c : OoxmlEdit.childEls(r)) {
            String t = c.getTagName();
            if (t.equals("w:drawing") || t.equals("w:pict") || t.equals("w:object")) return true;
        }
        return false;
    }

    private void applyText(Para p) {
        Element para = p.el;
        List<Element> rs = runs(para);
        Element host = null;
        for (Element r : rs) {
            for (Element c : OoxmlEdit.childEls(r)) {
                String t = c.getTagName();
                if (t.equals("w:t") || t.equals("w:tab") || (t.equals("w:br") && !"page".equals(c.getAttribute("w:type"))) || t.equals("w:cr"))
                    r.removeChild(c);
            }
            if (host == null && !hasDrawing(r)) host = r;
        }
        if (host == null) {
            host = doc.createElement("w:r");
            para.appendChild(host);
        }
        String[] lines = p.text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) host.appendChild(doc.createElement("w:br"));
            String[] tabs = lines[i].split("\t", -1);
            for (int k = 0; k < tabs.length; k++) {
                if (k > 0) host.appendChild(doc.createElement("w:tab"));
                if (!tabs[k].isEmpty()) {
                    Element t = doc.createElement("w:t");
                    t.setAttribute("xml:space", "preserve");
                    t.setTextContent(tabs[k]);
                    host.appendChild(t);
                }
            }
        }
    }

    /** Sisipkan perenggan kosong selepas p (gaya perenggan disalin). Pulangkan indeks baharu. */
    public int insertAfter(int index) {
        Para p = paras.get(index);
        Element np = doc.createElement("w:p");
        Element ppr = null;
        for (Element c : OoxmlEdit.childEls(p.el)) if (c.getTagName().equals("w:pPr")) ppr = c;
        if (ppr != null) {
            Element copy = (Element) ppr.cloneNode(true);
            // buang sectPr/numPr supaya perenggan baharu tidak mewarisi pecahan seksyen
            for (Element c : OoxmlEdit.childEls(copy)) if (c.getTagName().equals("w:sectPr")) copy.removeChild(c);
            np.appendChild(copy);
        }
        Element r = doc.createElement("w:r");
        List<Element> rs = runs(p.el);
        if (!rs.isEmpty()) {
            for (Element c : OoxmlEdit.childEls(rs.get(0))) if (c.getTagName().equals("w:rPr")) r.appendChild(c.cloneNode(true));
        }
        np.appendChild(r);
        Node parent = p.el.getParentNode();
        parent.insertBefore(np, p.el.getNextSibling());
        Para n = new Para(np, "", p.inTable);
        paras.add(index + 1, n);
        return index + 1;
    }

    /** Padam perenggan; pulangkan false jika ia satu-satunya dalam sel jadual (teks dikosongkan sahaja). */
    public boolean delete(int index) {
        Para p = paras.get(index);
        Node parent = p.el.getParentNode();
        if (parent instanceof Element && ((Element) parent).getTagName().equals("w:tc")) {
            int count = 0;
            for (Element c : OoxmlEdit.childEls((Element) parent)) if (c.getTagName().equals("w:p")) count++;
            if (count <= 1) { p.text = ""; return false; }
        }
        parent.removeChild(p.el);
        paras.remove(index);
        return true;
    }

    private static Element rPr(Document d, Element r) {
        for (Element c : OoxmlEdit.childEls(r)) if (c.getTagName().equals("w:rPr")) return c;
        Element rp = d.createElement("w:rPr");
        r.insertBefore(rp, r.getFirstChild());
        return rp;
    }

    public boolean isOn(int index, String tag) {
        for (Element r : runs(paras.get(index).el)) {
            for (Element c : OoxmlEdit.childEls(r)) if (c.getTagName().equals("w:rPr"))
                for (Element f : OoxmlEdit.childEls(c)) if (f.getTagName().equals(tag)) {
                    String v = f.getAttribute("w:val");
                    return !(v.equals("0") || v.equals("false"));
                }
        }
        return false;
    }

    /** tag = "w:b" atau "w:i" atau "w:u"; menyalakan/mematikan pada semua larian dalam perenggan. */
    public void toggle(int index, String tag) {
        boolean on = !isOn(index, tag);
        Para p = paras.get(index);
        List<Element> rs = runs(p.el);
        if (rs.isEmpty()) {
            Element r = doc.createElement("w:r");
            p.el.appendChild(r);
            rs.add(r);
        }
        for (Element r : rs) {
            Element rp = rPr(doc, r);
            Element found = null;
            for (Element f : OoxmlEdit.childEls(rp)) if (f.getTagName().equals(tag)) found = f;
            if (on) {
                if (found == null) {
                    found = doc.createElement(tag);
                    if (tag.equals("w:u")) found.setAttribute("w:val", "single");
                    rp.appendChild(found);
                } else if (found.hasAttribute("w:val")) found.setAttribute("w:val", tag.equals("w:u") ? "single" : "1");
            } else if (found != null) rp.removeChild(found);
        }
    }

    /** document.xml semasa (perubahan teks dikenakan). */
    public byte[] snapshotXml() throws Exception {
        for (Para p : paras) if (!p.text.equals(p.orig)) { applyText(p); p.orig = p.text; }
        return OoxmlEdit.serialize(doc);
    }

    /** Bahagian zip asal (imej, gaya...). Jangan diubah. */
    public Map<String, byte[]> parts() { return files; }

    public byte[] save() throws Exception {
        Map<String, byte[]> rep = new HashMap<>();
        rep.put("word/document.xml", snapshotXml());
        return OoxmlEdit.rezip(files, rep);
    }
}
