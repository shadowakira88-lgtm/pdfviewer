package com.elena.pdfviewer.conv;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Penulis DOCX / XLSX / PPTX minimum (tanpa pustaka luar). */
public final class OoxmlWriters {
    private OoxmlWriters() {}

    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') b.append("&amp;");
            else if (c == '<') b.append("&lt;");
            else if (c == '>') b.append("&gt;");
            else if (c == '"') b.append("&quot;");
            else if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') { /* aksara kawalan tidak sah dalam XML */ }
            else if (c == 0xFFFE || c == 0xFFFF) { }
            else b.append(c);
        }
        return b.toString();
    }

    private static final class Zip {
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        final ZipOutputStream z = new ZipOutputStream(bo);
        void put(String name, String content) throws Exception { put(name, content.getBytes(StandardCharsets.UTF_8)); }
        void put(String name, byte[] data) throws Exception {
            z.putNextEntry(new ZipEntry(name)); z.write(data); z.closeEntry();
        }
        byte[] done() throws Exception { z.close(); return bo.toByteArray(); }
    }

    private static String face(int family) {
        return family == 1 ? "Times New Roman" : family == 2 ? "Courier New" : "Arial";
    }

    // ------------------------------------------------------------------ DOCX

    private static final class Para { List<PdfModel.Line> lines = new ArrayList<>(); }

    public static byte[] docx(PdfModel model) throws Exception {
        Zip zip = new Zip();
        zip.put("[Content_Types].xml", XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
        zip.put("_rels/.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
        float pw = 595, ph = 842;
        if (!model.pages.isEmpty()) { pw = model.pages.get(0).w; ph = model.pages.get(0).h; }
        float minX = Float.MAX_VALUE;
        for (PdfModel.Page p : model.pages) for (PdfModel.Line l : p.lines) minX = Math.min(minX, l.x());
        if (minX == Float.MAX_VALUE) minX = 36;
        float margin = Math.max(18, Math.min(minX, 100));
        StringBuilder b = new StringBuilder();
        b.append(XML).append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
        boolean first = true;
        for (PdfModel.Page p : model.pages) {
            float maxR = 0;
            for (PdfModel.Line l : p.lines) maxR = Math.max(maxR, l.right());
            List<Para> paras = new ArrayList<>();
            Para cur = null;
            PdfModel.Line prev = null;
            for (PdfModel.Line l : p.lines) {
                boolean join = false;
                if (cur != null && prev != null) {
                    float gap = l.y - prev.y;
                    join = gap > 0 && gap < prev.size() * 1.7f && Math.abs(l.x() - prev.x()) < 6
                            && prev.right() > maxR - p.w * 0.12f && Math.abs(l.size() - prev.size()) < 1.5f;
                }
                if (!join) { cur = new Para(); paras.add(cur); }
                cur.lines.add(l);
                prev = l;
            }
            if (paras.isEmpty()) paras.add(new Para());
            boolean firstOnPage = true;
            for (Para pa : paras) {
                b.append("<w:p><w:pPr>");
                if (!first && firstOnPage) b.append("<w:pageBreakBefore/>");
                firstOnPage = false;
                b.append("<w:spacing w:before=\"0\" w:after=\"80\"/>");
                if (!pa.lines.isEmpty()) {
                    float ind = pa.lines.get(0).x() - margin;
                    if (ind > 8) b.append("<w:ind w:left=\"").append((int) (ind * 20)).append("\"/>");
                }
                b.append("</w:pPr>");
                for (int li = 0; li < pa.lines.size(); li++) {
                    PdfModel.Line l = pa.lines.get(li);
                    for (int si = 0; si < l.segs.size(); si++) {
                        PdfModel.Seg s = l.segs.get(si);
                        b.append("<w:r><w:rPr><w:rFonts w:ascii=\"").append(face(s.family)).append("\" w:hAnsi=\"").append(face(s.family)).append("\"/>");
                        if (s.bold) b.append("<w:b/>");
                        if (s.italic) b.append("<w:i/>");
                        b.append("<w:sz w:val=\"").append(Math.max(2, Math.round(s.size * 2))).append("\"/></w:rPr>");
                        String t = s.text;
                        boolean lastSeg = si == l.segs.size() - 1;
                        if (si > 0) {
                            PdfModel.Seg pv = l.segs.get(si - 1);
                            float gap = s.x - (pv.x + pv.w);
                            if (gap > s.size * 3f) t = "    " + t;
                            else if (gap > s.size * 0.12f) t = " " + t;
                        }
                        if (lastSeg && li < pa.lines.size() - 1) t = t + " ";
                        b.append("<w:t xml:space=\"preserve\">").append(esc(t)).append("</w:t></w:r>");
                    }
                }
                b.append("</w:p>");
                first = false;
            }
        }
        b.append("<w:sectPr><w:pgSz w:w=\"").append((int) (pw * 20)).append("\" w:h=\"").append((int) (ph * 20))
                .append("\"/><w:pgMar w:top=\"").append((int) (margin * 20)).append("\" w:right=\"").append((int) (margin * 20))
                .append("\" w:bottom=\"").append((int) (margin * 20)).append("\" w:left=\"").append((int) (margin * 20))
                .append("\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>");
        zip.put("word/document.xml", b.toString());
        return zip.done();
    }

    // ------------------------------------------------------------------ XLSX

    private static final Pattern NUM = Pattern.compile("^-?(0|[1-9]\\d{0,14})(\\.\\d+)?$");

    private static String colName(int i) {
        String s = "";
        i++;
        while (i > 0) { i--; s = (char) ('A' + i % 26) + s; i /= 26; }
        return s;
    }

    public static byte[] xlsx(PdfModel model) throws Exception {
        Zip zip = new Zip();
        int n = Math.max(1, model.pages.size());
        StringBuilder ct = new StringBuilder(XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        StringBuilder sheets = new StringBuilder(), rels = new StringBuilder();
        for (int i = 1; i <= n; i++) {
            ct.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            sheets.append("<sheet name=\"Page ").append(i).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
            rels.append("<Relationship Id=\"rId").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        }
        rels.append("<Relationship Id=\"rId").append(n + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        ct.append("</Types>");
        zip.put("[Content_Types].xml", ct.toString());
        zip.put("_rels/.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
        zip.put("xl/workbook.xml", XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"
                + sheets + "</sheets></workbook>");
        zip.put("xl/_rels/workbook.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + rels + "</Relationships>");
        zip.put("xl/styles.xml", XML + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "</styleSheet>");
        for (int i = 0; i < n; i++) {
            PdfModel.Page p = i < model.pages.size() ? model.pages.get(i) : new PdfModel.Page();
            // kelompokkan x kepada lajur
            List<Float> xs = new ArrayList<>();
            for (PdfModel.Line l : p.lines) for (PdfModel.Seg s : l.segs) xs.add(s.x);
            java.util.Collections.sort(xs);
            List<Float> anchors = new ArrayList<>();
            for (float x : xs) if (anchors.isEmpty() || x - anchors.get(anchors.size() - 1) > 8) anchors.add(x);
            StringBuilder sd = new StringBuilder();
            int row = 0;
            for (PdfModel.Line l : p.lines) {
                row++;
                sd.append("<row r=\"").append(row).append("\">");
                int lastCol = -1;
                // gabungkan segmen yang rapat menjadi satu sel
                List<PdfModel.Seg> cells = new ArrayList<>();
                List<StringBuilder> texts = new ArrayList<>();
                PdfModel.Seg prevSeg = null;
                for (PdfModel.Seg s : l.segs) {
                    if (prevSeg != null && s.x - (prevSeg.x + prevSeg.w) < s.size * 1.2f) {
                        texts.get(texts.size() - 1).append(' ').append(s.text.trim());
                    } else {
                        cells.add(s);
                        texts.add(new StringBuilder(s.text.trim()));
                    }
                    prevSeg = s;
                }
                for (int ci = 0; ci < cells.size(); ci++) {
                    PdfModel.Seg s = cells.get(ci);
                    int col = 0;
                    float best = Float.MAX_VALUE;
                    for (int a2 = 0; a2 < anchors.size(); a2++) {
                        float d = Math.abs(anchors.get(a2) - s.x);
                        if (d < best) { best = d; col = a2; }
                    }
                    if (col <= lastCol) col = lastCol + 1;
                    lastCol = col;
                    String ref = colName(col) + row;
                    String t = texts.get(ci).toString();
                    if (NUM.matcher(t).matches() && t.length() < 16) {
                        sd.append("<c r=\"").append(ref).append("\"><v>").append(t).append("</v></c>");
                    } else {
                        sd.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"").append(s.bold ? " s=\"1\"" : "")
                                .append("><is><t xml:space=\"preserve\">").append(esc(t)).append("</t></is></c>");
                    }
                }
                sd.append("</row>");
            }
            zip.put("xl/worksheets/sheet" + (i + 1) + ".xml", XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<cols><col min=\"1\" max=\"" + Math.max(1, anchors.size()) + "\" width=\"22\" customWidth=\"1\"/></cols>"
                    + "<sheetData>" + sd + "</sheetData></worksheet>");
        }
        return zip.done();
    }

    // ------------------------------------------------------------------ PPTX

    private static final String NS_P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
            + "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";

    private static final String THEME = XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Office\"><a:themeElements>"
            + "<a:clrScheme name=\"Office\"><a:dk1><a:srgbClr val=\"000000\"/></a:dk1><a:lt1><a:srgbClr val=\"FFFFFF\"/></a:lt1>"
            + "<a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2>"
            + "<a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1><a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2>"
            + "<a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3><a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4>"
            + "<a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5><a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6>"
            + "<a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink><a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme>"
            + "<a:fontScheme name=\"Office\"><a:majorFont><a:latin typeface=\"Arial\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>"
            + "<a:minorFont><a:latin typeface=\"Arial\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>"
            + "<a:fmtScheme name=\"Office\"><a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst>"
            + "<a:lnStyleLst><a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"19050\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln></a:lnStyleLst>"
            + "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>"
            + "<a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme>"
            + "</a:themeElements></a:theme>";

    private static final String EMPTY_TREE = "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
            + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr></p:spTree></p:cSld>";

    private static long emu(float pt) { return Math.round(pt * 12700.0); }

    public static byte[] pptx(PdfModel model) throws Exception {
        Zip zip = new Zip();
        int n = Math.max(1, model.pages.size());
        float pw = 720, ph = 540;
        if (!model.pages.isEmpty()) { pw = model.pages.get(0).w; ph = model.pages.get(0).h; }
        StringBuilder ct = new StringBuilder(XML + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>"
                + "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>"
                + "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>"
                + "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>"
                + "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>");
        StringBuilder ids = new StringBuilder(), prels = new StringBuilder();
        prels.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>");
        for (int i = 1; i <= n; i++) {
            ct.append("<Override PartName=\"/ppt/slides/slide").append(i).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>");
            ids.append("<p:sldId id=\"").append(255 + i).append("\" r:id=\"rId").append(i + 1).append("\"/>");
            prels.append("<Relationship Id=\"rId").append(i + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide").append(i).append(".xml\"/>");
        }
        ct.append("</Types>");
        zip.put("[Content_Types].xml", ct.toString());
        zip.put("_rels/.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>");
        zip.put("ppt/presentation.xml", XML + "<p:presentation " + NS_P + "><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>"
                + "<p:sldIdLst>" + ids + "</p:sldIdLst><p:sldSz cx=\"" + emu(pw) + "\" cy=\"" + emu(ph) + "\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
        zip.put("ppt/_rels/presentation.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + prels + "</Relationships>");
        zip.put("ppt/slideMasters/slideMaster1.xml", XML + "<p:sldMaster " + NS_P + ">" + EMPTY_TREE
                + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                + "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>");
        zip.put("ppt/slideMasters/_rels/slideMaster1.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/></Relationships>");
        zip.put("ppt/slideLayouts/slideLayout1.xml", XML + "<p:sldLayout " + NS_P + " type=\"blank\">" + EMPTY_TREE + "</p:sldLayout>");
        zip.put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>");
        zip.put("ppt/theme/theme1.xml", THEME);
        for (int i = 0; i < n; i++) {
            PdfModel.Page p = i < model.pages.size() ? model.pages.get(i) : new PdfModel.Page();
            StringBuilder sp = new StringBuilder();
            int id = 2;
            String rel = XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>";
            if (p.image != null) {
                zip.put("ppt/media/image" + (i + 1) + ".jpg", p.image);
                rel += "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/image" + (i + 1) + ".jpg\"/>";
                sp.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(id++).append("\" name=\"Page\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr>"
                        + "<p:blipFill><a:blip r:embed=\"rId2\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>"
                        + "<p:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(emu(pw)).append("\" cy=\"").append(emu(ph))
                        .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>");
            }
            rel += "</Relationships>";
            for (PdfModel.Line l : p.lines) {
                float w = l.right() - l.x() + 24;
                sp.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id++).append("\" name=\"Text\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>"
                        + "<p:spPr><a:xfrm><a:off x=\"").append(emu(l.x() - 3.6f)).append("\" y=\"").append(emu(l.y - 1.8f))
                        .append("\"/><a:ext cx=\"").append(emu(w)).append("\" cy=\"").append(emu(l.size() * 1.25f + 3.6f))
                        .append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>"
                        + "<p:txBody><a:bodyPr wrap=\"none\" lIns=\"45720\" tIns=\"22860\" rIns=\"45720\" bIns=\"22860\"><a:noAutofit/></a:bodyPr><a:lstStyle/><a:p>");
                float cursor = l.x();
                for (PdfModel.Seg s : l.segs) {
                    String t = s.text;
                    if (s.x - cursor > s.size * 0.8f && cursor > l.x()) {
                        int spaces = Math.max(1, Math.round((s.x - cursor) / (s.size * 0.3f)));
                        StringBuilder pad = new StringBuilder();
                        for (int k = 0; k < Math.min(spaces, 60); k++) pad.append(' ');
                        t = pad + t;
                    }
                    cursor = s.x + s.w;
                    sp.append("<a:r><a:rPr lang=\"en-US\" sz=\"").append(Math.max(100, Math.round(s.size * 100))).append("\"")
                            .append(s.bold ? " b=\"1\"" : "").append(s.italic ? " i=\"1\"" : "").append(" dirty=\"0\">"
                            + "<a:solidFill><a:srgbClr val=\"000000\"/></a:solidFill><a:latin typeface=\"").append(face(s.family)).append("\"/></a:rPr>"
                            + "<a:t>").append(esc(t)).append("</a:t></a:r>");
                }
                sp.append("</a:p></p:txBody></p:sp>");
            }
            zip.put("ppt/slides/slide" + (i + 1) + ".xml", XML + "<p:sld " + NS_P + "><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                    + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                    + sp + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
            zip.put("ppt/slides/_rels/slide" + (i + 1) + ".xml.rels", rel);
        }
        return zip.done();
    }
}
