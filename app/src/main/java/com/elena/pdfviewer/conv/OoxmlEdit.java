package com.elena.pdfviewer.conv;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Pembantu bersama untuk menyunting DOCX / XLSX terus pada XML (format asal dikekalkan). */
final class OoxmlEdit {
    private OoxmlEdit() {}

    static byte[] serialize(Document d) throws Exception {
        d.setXmlStandalone(true);
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        t.setOutputProperty(OutputKeys.INDENT, "no");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        t.transform(new DOMSource(d), new StreamResult(bo));
        return bo.toByteArray();
    }

    /** Tulis semula zip asal dengan bahagian yang diganti. */
    static byte[] rezip(Map<String, byte[]> files, Map<String, byte[]> replace) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                byte[] data = replace.containsKey(e.getKey()) ? replace.get(e.getKey()) : e.getValue();
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(data);
                z.closeEntry();
            }
        }
        return bo.toByteArray();
    }

    static Element el(Document d, String tag) { return d.createElement(tag); }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static List<Element> childEls(Element p) {
        List<Element> out = new ArrayList<>();
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element) out.add((Element) n);
        return out;
    }
}
