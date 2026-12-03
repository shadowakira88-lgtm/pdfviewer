package com.elena.fileviewer;

import com.elena.fileviewer.Engine.Block;
import com.elena.fileviewer.Engine.ImgBox;
import com.elena.fileviewer.Engine.TextRun;
import com.elena.fileviewer.Geom.RectF;
import com.elena.fileviewer.PdfExtract.Page;
import com.elena.fileviewer.PdfToWord.Result;
import com.elena.fileviewer.PdfToWord.Table;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Tukar PDF kepada PowerPoint (.pptx): satu slaid bagi setiap halaman, kotak teks/gambar/jadual diletak pada kedudukan asal. */
public final class PdfToPptx {
    private PdfToPptx() {}

    private static final String H = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
    private static final String NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";

    private static final class Media { final String name; final byte[] data; Media(String n, byte[] d) { name = n; data = d; } }

    private static final class Slide {
        final StringBuilder shapes = new StringBuilder();
        final List<Integer> mediaIdx = new ArrayList<>();  // rId(i+2) -> media
        int nextId = 2;
    }

    private static long emu(double pt) { return Math.round(pt * 12700.0); }

    public static Result convert(File src, File dst, List<Integer> pages, PdfToWord.Progress progress) throws Exception {
        Result res = new Result();
        List<Slide> slides = new ArrayList<>();
        List<Media> media = new ArrayList<>();
        long cx = 0, cy = 0;
        try (Engine eng = new Engine(); PDDocument rdoc = Pdf.load(src)) {
            eng.open(src);
            PDFRenderer renderer = new PDFRenderer(rdoc);
            int total = pages.size();
            double slideW = 0, slideH = 0;
            for (int k = 0; k < total; k++) {
                int pg = pages.get(k);
                if (progress != null) progress.update(k, total);
                Page p = PdfExtract.load(eng, pg, true);
                if (k == 0) { slideW = p.w; slideH = p.h; cx = emu(p.w); cy = emu(p.h); }
                double sc = Math.min(slideW / p.w, slideH / p.h);
                double ox = (slideW - p.w * sc) / 2, oy = (slideH - p.h * sc) / 2;
                Slide s = new Slide();
                if (p.drawing) {
                    BufferedImage img = renderer.renderImage(pg, 2.0f, ImageType.RGB);
                    pic(s, media, img, true, ox, oy, p.w * sc, p.h * sc);
                    res.pictured.add(pg + 1);
                    res.images++;
                } else {
                    for (ImgBox im : p.images) {
                        pic(s, media, im.image, !im.image.getColorModel().hasAlpha(), ox + im.rect.left * sc, oy + im.rect.top * sc, im.rect.width() * sc, im.rect.height() * sc);
                        res.images++;
                    }
                    for (Table t : p.tables) { table(s, t, ox, oy, sc, p); res.tables++; }
                    for (Block b : p.blocks) textBox(s, b, ox, oy, sc, p);
                    if (p.info.runs.isEmpty() && p.images.isEmpty()) res.empty.add(pg + 1);
                }
                slides.add(s);
                res.pages++;
            }
            if (progress != null) progress.update(total, total);
        }
        write(dst, slides, media, cx, cy);
        return res;
    }

    private static void pic(Slide s, List<Media> media, BufferedImage img, boolean jpeg, double x, double y, double w, double h) throws IOException {
        byte[] data = PdfExtract.encode(img, jpeg);
        String name = "image" + (media.size() + 1) + (jpeg ? ".jpeg" : ".png");
        media.add(new Media(name, data));
        s.mediaIdx.add(media.size() - 1);
        int rid = s.mediaIdx.size() + 1;   // rId1 = layout
        int id = s.nextId++;
        s.shapes.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(id).append("\" name=\"Picture ").append(id).append("\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>")
                .append("<p:blipFill><a:blip r:embed=\"rId").append(rid).append("\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                .append("<p:spPr><a:xfrm><a:off x=\"").append(emu(x)).append("\" y=\"").append(emu(y)).append("\"/><a:ext cx=\"").append(emu(w)).append("\" cy=\"").append(emu(h)).append("\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>");
    }

    private static String rpr(TextRun r, double sc) {
        String font = PdfToWord.esc(PdfToWord.fontOf(r));
        int sz = Math.max(100, (int) Math.round(r.size * sc * 100));
        return "<a:rPr lang=\"en-US\" sz=\"" + sz + "\"" + (r.bold ? " b=\"1\"" : "") + (r.italic ? " i=\"1\"" : "") + " dirty=\"0\"><a:latin typeface=\"" + font + "\"/><a:cs typeface=\"" + font + "\"/></a:rPr>";
    }

    private static String para(List<TextRun> line, double sc, double leadPt) {
        StringBuilder sb = new StringBuilder("<a:p><a:pPr marL=\"0\" indent=\"0\"><a:lnSpc><a:spcPts val=\"").append(Math.max(600, (int) Math.round(leadPt * sc * 100))).append("\"/></a:lnSpc><a:spcBef><a:spcPts val=\"0\"/></a:spcBef><a:buNone/></a:pPr>");
        for (TextRun r : line) sb.append("<a:r>").append(rpr(r, sc)).append("<a:t>").append(PdfToWord.esc(r.text.replace('\t', ' ').replace("  ", " "))).append("</a:t></a:r>");
        return sb.append("</a:p>").toString();
    }

    private static void textBox(Slide s, Block b, double ox, double oy, double sc, Page p) {
        TextRun f = b.first();
        double lead = b.leading() > 0 ? b.leading() : f.size * 1.2f;
        StringBuilder paras = new StringBuilder();
        for (TextRun r : b.runs) { List<TextRun> one = new ArrayList<>(); one.add(r); paras.append(para(one, sc, lead)); }
        double w = b.rect.width() * sc + 4, h = Math.max(b.rect.height(), lead * b.runs.size()) * sc;
        int id = s.nextId++;
        s.shapes.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Text ").append(id).append("\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>")
                .append("<p:spPr><a:xfrm><a:off x=\"").append(emu(ox + b.rect.left * sc)).append("\" y=\"").append(emu(oy + b.rect.top * sc - (lead - f.size) * sc / 2)).append("\"/>")
                .append("<a:ext cx=\"").append(emu(w)).append("\" cy=\"").append(emu(h)).append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>")
                .append("<p:txBody><a:bodyPr wrap=\"none\" lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\" rtlCol=\"0\" anchor=\"t\"><a:noAutofit/></a:bodyPr><a:lstStyle/>")
                .append(paras).append("</p:txBody></p:sp>");
    }

    private static String ln(String tag) {
        return "<a:" + tag + " w=\"6350\" cap=\"flat\" cmpd=\"sng\"><a:solidFill><a:srgbClr val=\"000000\"/></a:solidFill><a:prstDash val=\"solid\"/></a:" + tag + ">";
    }

    private static void table(Slide s, Table t, double ox, double oy, double sc, Page p) {
        int nr = t.ys.length - 1, nc = t.xs.length - 1;
        List<List<List<TextRun>>> grid = new ArrayList<>();
        for (int r = 0; r < nr; r++) { List<List<TextRun>> g = new ArrayList<>(); for (int c = 0; c < nc; c++) g.add(new ArrayList<>()); grid.add(g); }
        for (TextRun r : t.runs) grid.get(PdfToWord.idx(t.ys, r.rect.centerY())).get(PdfToWord.idx(t.xs, r.rect.centerX())).add(r);
        int id = s.nextId++;
        StringBuilder sb = new StringBuilder("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"" + id + "\" name=\"Table " + id + "\"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>");
        sb.append("<p:xfrm><a:off x=\"").append(emu(ox + t.bbox.left * sc)).append("\" y=\"").append(emu(oy + t.bbox.top * sc)).append("\"/><a:ext cx=\"").append(emu(t.bbox.width() * sc)).append("\" cy=\"").append(emu(t.bbox.height() * sc)).append("\"/></p:xfrm>");
        sb.append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr/><a:tblGrid>");
        for (int c = 0; c < nc; c++) sb.append("<a:gridCol w=\"").append(emu((t.xs[c + 1] - t.xs[c]) * sc)).append("\"/>");
        sb.append("</a:tblGrid>");
        for (int r = 0; r < nr; r++) {
            sb.append("<a:tr h=\"").append(emu((t.ys[r + 1] - t.ys[r]) * sc)).append("\">");
            for (int c = 0; c < nc; c++) {
                List<TextRun> rs = grid.get(r).get(c);
                sb.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>");
                if (rs.isEmpty()) sb.append("<a:p><a:endParaRPr lang=\"en-US\" sz=\"800\"/></a:p>");
                for (Block b : Engine.groupBlocks(rs)) {
                    double lead = b.leading() > 0 ? b.leading() : b.first().size * 1.2f;
                    for (TextRun run : b.runs) { List<TextRun> one = new ArrayList<>(); one.add(run); sb.append(para(one, sc, lead)); }
                }
                sb.append("</a:txBody><a:tcPr marL=\"45720\" marR=\"45720\" marT=\"0\" marB=\"0\" anchor=\"ctr\">")
                        .append(ln("lnL")).append(ln("lnR")).append(ln("lnT")).append(ln("lnB")).append("<a:noFill/></a:tcPr></a:tc>");
            }
            sb.append("</a:tr>");
        }
        sb.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>");
        s.shapes.append(sb);
    }

    // ------------------------------------------------------------------ pakej

    private static String theme() {
        StringBuilder fill = new StringBuilder("<a:fillStyleLst>");
        for (int i = 0; i < 3; i++) fill.append("<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>");
        fill.append("</a:fillStyleLst><a:lnStyleLst>");
        for (int i = 0; i < 3; i++) fill.append("<a:ln w=\"").append(6350 + i * 6350).append("\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln>");
        fill.append("</a:lnStyleLst><a:effectStyleLst>");
        for (int i = 0; i < 3; i++) fill.append("<a:effectStyle><a:effectLst/></a:effectStyle>");
        fill.append("</a:effectStyleLst><a:bgFillStyleLst>");
        for (int i = 0; i < 3; i++) fill.append("<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>");
        fill.append("</a:bgFillStyleLst>");
        return H + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"File Viewer\"><a:themeElements>"
                + "<a:clrScheme name=\"FV\"><a:dk1><a:srgbClr val=\"000000\"/></a:dk1><a:lt1><a:srgbClr val=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"1F3A5F\"/></a:dk2><a:lt2><a:srgbClr val=\"EEF3F9\"/></a:lt2>"
                + "<a:accent1><a:srgbClr val=\"1565C0\"/></a:accent1><a:accent2><a:srgbClr val=\"2E7D32\"/></a:accent2><a:accent3><a:srgbClr val=\"E65100\"/></a:accent3><a:accent4><a:srgbClr val=\"6A1B9A\"/></a:accent4>"
                + "<a:accent5><a:srgbClr val=\"00838F\"/></a:accent5><a:accent6><a:srgbClr val=\"C62828\"/></a:accent6><a:hlink><a:srgbClr val=\"1565C0\"/></a:hlink><a:folHlink><a:srgbClr val=\"6A1B9A\"/></a:folHlink></a:clrScheme>"
                + "<a:fontScheme name=\"FV\"><a:majorFont><a:latin typeface=\"Arial\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin typeface=\"Arial\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>"
                + "<a:fmtScheme name=\"FV\">" + fill + "</a:fmtScheme></a:themeElements></a:theme>";
    }

    private static final String EMPTY_TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>";

    private static void write(File dst, List<Slide> slides, List<Media> media, long cx, long cy) throws IOException {
        boolean png = false, jpeg = false;
        for (Media m : media) { if (m.name.endsWith(".png")) png = true; else jpeg = true; }
        String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        String RELS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">";
        File tmp = new File(dst.getPath() + ".tmp");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            StringBuilder ct = new StringBuilder(H + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + (png ? "<Default Extension=\"png\" ContentType=\"image/png\"/>" : "") + (jpeg ? "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" : "")
                    + "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>"
                    + "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>"
                    + "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>"
                    + "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>");
            StringBuilder sldIds = new StringBuilder(), prels = new StringBuilder(H + RELS
                    + "<Relationship Id=\"rId1\" Type=\"" + R + "/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"" + R + "/theme\" Target=\"theme/theme1.xml\"/>");
            for (int i = 0; i < slides.size(); i++) {
                int n = i + 1;
                ct.append("<Override PartName=\"/ppt/slides/slide").append(n).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>");
                sldIds.append("<p:sldId id=\"").append(255 + n).append("\" r:id=\"rId").append(n + 2).append("\"/>");
                prels.append("<Relationship Id=\"rId").append(n + 2).append("\" Type=\"").append(R).append("/slide\" Target=\"slides/slide").append(n).append(".xml\"/>");
            }
            ct.append("</Types>");
            prels.append("</Relationships>");
            PdfToWord.put(z, "[Content_Types].xml", ct.toString());
            PdfToWord.put(z, "_rels/.rels", H + RELS + "<Relationship Id=\"rId1\" Type=\"" + R + "/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>");
            PdfToWord.put(z, "ppt/presentation.xml", H + "<p:presentation " + NS + "><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>"
                    + "<p:sldIdLst>" + sldIds + "</p:sldIdLst><p:sldSz cx=\"" + cx + "\" cy=\"" + cy + "\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
            PdfToWord.put(z, "ppt/_rels/presentation.xml.rels", prels.toString());
            PdfToWord.put(z, "ppt/theme/theme1.xml", theme());
            PdfToWord.put(z, "ppt/slideMasters/slideMaster1.xml", H + "<p:sldMaster " + NS + "><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree>" + EMPTY_TREE + "</p:spTree></p:cSld>"
                    + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                    + "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>"
                    + "<p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>");
            PdfToWord.put(z, "ppt/slideMasters/_rels/slideMaster1.xml.rels", H + RELS
                    + "<Relationship Id=\"rId1\" Type=\"" + R + "/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"" + R + "/theme\" Target=\"../theme/theme1.xml\"/></Relationships>");
            PdfToWord.put(z, "ppt/slideLayouts/slideLayout1.xml", H + "<p:sldLayout " + NS + " type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\"><p:spTree>" + EMPTY_TREE + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>");
            PdfToWord.put(z, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", H + RELS + "<Relationship Id=\"rId1\" Type=\"" + R + "/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>");
            for (int i = 0; i < slides.size(); i++) {
                Slide s = slides.get(i);
                PdfToWord.put(z, "ppt/slides/slide" + (i + 1) + ".xml", H + "<p:sld " + NS + "><p:cSld><p:spTree>" + EMPTY_TREE + s.shapes + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
                StringBuilder sr = new StringBuilder(H + RELS + "<Relationship Id=\"rId1\" Type=\"" + R + "/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>");
                for (int k = 0; k < s.mediaIdx.size(); k++) sr.append("<Relationship Id=\"rId").append(k + 2).append("\" Type=\"").append(R).append("/image\" Target=\"../media/").append(media.get(s.mediaIdx.get(k)).name).append("\"/>");
                PdfToWord.put(z, "ppt/slides/_rels/slide" + (i + 1) + ".xml.rels", sr.append("</Relationships>").toString());
            }
            for (Media m : media) { z.putNextEntry(new ZipEntry("ppt/media/" + m.name)); z.write(m.data); z.closeEntry(); }
        }
        java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
