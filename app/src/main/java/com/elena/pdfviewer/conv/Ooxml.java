package com.elena.pdfviewer.conv;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Pembantu zip/XML/hubungan untuk fail OOXML (docx, xlsx, pptx). */
public final class Ooxml {
    private Ooxml() {}

    public static Map<String, byte[]> unzip(byte[] data) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) bo.write(buf, 0, n);
                m.put(e.getName(), bo.toByteArray());
            }
        }
        return m;
    }

    public static Document dom(byte[] data) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(false);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { }
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(data));
    }

    public static Element root(Map<String, byte[]> files, String path) throws Exception {
        byte[] d = files.get(path);
        if (d == null) return null;
        return dom(d).getDocumentElement();
    }

    public static Element child(Element p, String tag) {
        if (p == null) return null;
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && ((Element) n).getTagName().equals(tag)) return (Element) n;
        }
        return null;
    }

    public static List<Element> children(Element p, String tag) {
        List<Element> out = new ArrayList<>();
        if (p == null) return out;
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && (tag == null || ((Element) n).getTagName().equals(tag))) out.add((Element) n);
        }
        return out;
    }

    public static Element desc(Element p, String tag) {
        if (p == null) return null;
        NodeList l = p.getElementsByTagName(tag);
        return l.getLength() > 0 ? (Element) l.item(0) : null;
    }

    public static List<Element> descs(Element p, String tag) {
        List<Element> out = new ArrayList<>();
        if (p == null) return out;
        NodeList l = p.getElementsByTagName(tag);
        for (int i = 0; i < l.getLength(); i++) out.add((Element) l.item(i));
        return out;
    }

    public static String attr(Element e, String name) {
        return e != null && e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    public static float fattr(Element e, String name, float def) {
        String s = attr(e, name);
        if (s == null) return def;
        try { return Float.parseFloat(s); } catch (Exception ex) { return def; }
    }

    public static String text(Element e) {
        return e == null ? "" : e.getTextContent();
    }

    /** id -> laluan penuh bahagian sasaran bagi fail hubungan sesuatu bahagian. */
    public static Map<String, String> rels(Map<String, byte[]> files, String part) {
        Map<String, String> out = new HashMap<>();
        int slash = part.lastIndexOf('/');
        String dir = slash >= 0 ? part.substring(0, slash + 1) : "";
        String name = slash >= 0 ? part.substring(slash + 1) : part;
        byte[] d = files.get(dir + "_rels/" + name + ".rels");
        if (d == null) return out;
        try {
            Element r = dom(d).getDocumentElement();
            for (Element e : children(r, "Relationship")) {
                String id = attr(e, "Id");
                String t = attr(e, "Target");
                if (id == null || t == null) continue;
                if ("External".equals(attr(e, "TargetMode"))) continue;
                out.put(id, resolve(dir, t));
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static String resolve(String dir, String target) {
        String full = target.startsWith("/") ? target.substring(1) : dir + target;
        List<String> parts = new ArrayList<>();
        for (String s : full.split("/")) {
            if (s.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); }
            else if (!s.equals(".") && !s.isEmpty()) parts.add(s);
        }
        return String.join("/", parts);
    }

    public static Integer hexColor(String s) {
        if (s == null || s.length() != 6) return null;
        try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (Exception e) { return null; }
    }
}
