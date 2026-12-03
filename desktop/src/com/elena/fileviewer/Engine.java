package com.elena.fileviewer;

import com.elena.fileviewer.Geom.PointF;
import com.elena.fileviewer.Geom.RectF;
import com.elena.fileviewer.Items.*;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetGraphicsStateParameters;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/** Analisis halaman PDF dan penulisan suntingan (teks, imej, bentuk, jadual) ke fail PDF baharu. */
public final class Engine implements AutoCloseable {

    public static final class TextRun {
        public final RectF rect;
        public final String text;
        public final float size;
        public final boolean bold, italic;
        public final int family;
        /** Nama fon PDF asal (mungkin kosong). */
        public String fontName = "";

        TextRun(RectF rect, String text, float size, boolean bold, boolean italic, int family) {
            this.rect = rect; this.text = text; this.size = size; this.bold = bold; this.italic = italic; this.family = family;
        }
    }

    public static final class PageInfo {
        public final float width, height;
        public final List<TextRun> runs;
        public final List<RectF> images;

        PageInfo(float w, float h, List<TextRun> runs, List<RectF> images) { width = w; height = h; this.runs = runs; this.images = images; }
    }

    /** Peta antara koordinat paparan (kiri atas, titik) dan ruang pengguna PDF. */
    public static final class PageXform {
        final int rot;
        final float cx0, cy0, cw, ch;
        public final float dispW, dispH, ax, ay;

        PageXform(int rot, float cx0, float cy0, float cw, float ch) {
            this.rot = rot; this.cx0 = cx0; this.cy0 = cy0; this.cw = cw; this.ch = ch;
            dispW = rot == 90 || rot == 270 ? ch : cw;
            dispH = rot == 90 || rot == 270 ? cw : ch;
            ax = rot == 180 ? -1f : (rot == 90 || rot == 270) ? 0f : 1f;
            ay = rot == 90 ? 1f : rot == 270 ? -1f : 0f;
        }

        float[] toUser(float dx, float dy) {
            float u, v;
            switch (rot) {
                case 90: u = dy; v = dx; break;
                case 180: u = cw - dx; v = dy; break;
                case 270: u = cw - dy; v = ch - dx; break;
                default: u = dx; v = ch - dy;
            }
            return new float[]{cx0 + u, cy0 + v};
        }

        float[] toDisplay(float ux, float uy) {
            float u = ux - cx0, v = uy - cy0;
            switch (rot) {
                case 90: return new float[]{v, u};
                case 180: return new float[]{cw - u, v};
                case 270: return new float[]{ch - v, cw - u};
                default: return new float[]{u, ch - v};
            }
        }
    }

    private PDDocument doc;

    public void open(File file) throws IOException {
        close();
        doc = Pdf.load(file);
    }

    @Override public void close() {
        try { if (doc != null) doc.close(); } catch (Exception ignored) {}
        doc = null;
    }

    static PageXform xform(PDPage page) {
        PDRectangle box = page.getCropBox();
        int rot = ((page.getRotation() % 360) + 360) % 360;
        int r = rot >= 315 || rot < 45 ? 0 : rot < 135 ? 90 : rot < 225 ? 180 : 270;
        return new PageXform(r, box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight());
    }

    /** Saiz paparan (titik) bagi setiap halaman, mengambil kira putaran. */
    public static float[][] pageSizes(PDDocument d) {
        float[][] s = new float[d.getNumberOfPages()][];
        for (int i = 0; i < s.length; i++) {
            PageXform x = xform(d.getPage(i));
            s[i] = new float[]{x.dispW, x.dispH};
        }
        return s;
    }

    // ---------------------------------------------------------------- Analisis

    public PageInfo analyze(int index) {
        if (doc == null) throw new IllegalStateException("PDF not open");
        PDPage page = doc.getPage(index);
        PageXform xf = xform(page);
        List<TextRun> runs;
        try {
            RunCollector st = new RunCollector(xf);
            st.setStartPage(index + 1);
            st.setEndPage(index + 1);
            st.getText(doc);
            runs = st.runs;
        } catch (Exception e) {
            runs = new ArrayList<>();
        }
        List<RectF> imgs;
        try {
            ImageFinder f = new ImageFinder(xf);
            f.processPage(page);
            imgs = f.boxes;
        } catch (Exception e) {
            imgs = new ArrayList<>();
        }
        return new PageInfo(xf.dispW, xf.dispH, runs, imgs);
    }

    private static final class RunCollector extends PDFTextStripper {
        final PageXform xf;
        final List<TextRun> runs = new ArrayList<>();

        RunCollector(PageXform xf) throws IOException {
            this.xf = xf;
            setSortByPosition(true);
        }

        @Override
        protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
            List<TextPosition> cur = new ArrayList<>();
            List<Float> curX = new ArrayList<>(), curB = new ArrayList<>();
            float prevEnd = 0, prevBase = 0, prevSize = 1;
            for (TextPosition tp : textPositions) {
                Matrix m = tp.getTextMatrix();
                float[] d = xf.toDisplay(m.getTranslateX(), m.getTranslateY());
                float dx = d[0], dy = d[1];
                float w = tp.getWidthDirAdj();
                float sz = tp.getFontSizeInPt() > 0.5f ? tp.getFontSizeInPt() : 10f;
                if (!cur.isEmpty()) {
                    float gap = dx - prevEnd;
                    if (Math.abs(dy - prevBase) > 0.5f * prevSize || gap > 0.9f * prevSize || gap < -1.5f * prevSize) {
                        addRun(cur, curX, curB);
                        cur = new ArrayList<>();
                        curX = new ArrayList<>();
                        curB = new ArrayList<>();
                    }
                }
                cur.add(tp); curX.add(dx); curB.add(dy);
                prevEnd = dx + w; prevBase = dy; prevSize = sz;
            }
            if (!cur.isEmpty()) addRun(cur, curX, curB);
        }

        private void addRun(List<TextPosition> ps, List<Float> xs, List<Float> bs) {
            StringBuilder sb = new StringBuilder();
            float left = xs.get(0), right = xs.get(0), size = 0, prevEnd = xs.get(0);
            for (int i = 0; i < ps.size(); i++) {
                TextPosition tp = ps.get(i);
                float gap = xs.get(i) - prevEnd;
                String u = tp.getUnicode() == null ? "" : tp.getUnicode();
                if (i > 0 && gap > 0.12f * Math.max(1f, tp.getFontSizeInPt()) && !sb.toString().endsWith(" ") && !u.startsWith(" ")) sb.append(' ');
                sb.append(u);
                right = Math.max(right, xs.get(i) + tp.getWidthDirAdj());
                size = Math.max(size, tp.getFontSizeInPt());
                prevEnd = xs.get(i) + tp.getWidthDirAdj();
                if (xs.get(i) < left) left = xs.get(i);
            }
            String text = sb.toString().replaceAll("\\s+$", "");
            if (text.trim().isEmpty()) return;
            if (size < 1f) size = 10f;
            float base = bs.get(0);
            String fname = ps.get(0).getFont() == null || ps.get(0).getFont().getName() == null ? "" : ps.get(0).getFont().getName().toLowerCase();
            boolean bold = fname.contains("bold") || fname.contains("black") || fname.contains("heavy");
            boolean italic = fname.contains("italic") || fname.contains("oblique");
            int family;
            if (fname.contains("courier") || fname.contains("mono") || fname.contains("consol")) family = 2;
            else if (fname.contains("times") || (fname.contains("serif") && !fname.contains("sans")) || fname.contains("georgia")
                    || fname.contains("garamond") || fname.contains("palatino") || fname.contains("minion") || fname.contains("cambria")) family = 1;
            else family = 0;
            // PDF CAD/lukisan kadangkala melaporkan saiz fon salah (matriks teks pelik): semak dengan lebar sebenar
            float w1 = Fonts.measure(text, family, bold, italic, 1f);
            float runW = right - left;
            if (w1 > 0.01f && runW > 1f) {
                float widthSize = runW / w1;
                if (size > widthSize * 2f || size < widthSize * 0.5f) size = widthSize;
            }
            size = Math.max(2f, Math.min(size, 200f));
            RectF rect = new RectF(left, base - size * 0.95f, Math.max(right, left + 1f), base + size * 0.25f);
            TextRun tr = new TextRun(rect, text, size, bold, italic, family);
            tr.fontName = ps.get(0).getFont() == null || ps.get(0).getFont().getName() == null ? "" : ps.get(0).getFont().getName();
            runs.add(tr);
        }
    }

    private static final class ImageFinder extends PDFStreamEngine {
        final PageXform xf;
        final List<RectF> boxes = new ArrayList<>();
        final List<PDImageXObject> objects = new ArrayList<>();

        ImageFinder(PageXform xf) {
            this.xf = xf;
            addOperator(new Concatenate());
            addOperator(new DrawObject());
            addOperator(new SetGraphicsStateParameters());
            addOperator(new Save());
            addOperator(new Restore());
            addOperator(new SetMatrix());
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if ("Do".equals(operator.getName())) {
                COSName objName = (COSName) operands.get(0);
                PDXObject xobj = getResources().getXObject(objName);
                if (xobj instanceof PDImageXObject) {
                    Matrix m = getGraphicsState().getCurrentTransformationMatrix();
                    float a = m.getValue(0, 0), b = m.getValue(0, 1), c = m.getValue(1, 0), d = m.getValue(1, 1);
                    float e = m.getValue(2, 0), f = m.getValue(2, 1);
                    float[] xsU = {e, a + e, c + e, a + c + e};
                    float[] ysU = {f, b + f, d + f, b + d + f};
                    float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, bt = -Float.MAX_VALUE;
                    for (int i = 0; i < 4; i++) {
                        float[] p = xf.toDisplay(xsU[i], ysU[i]);
                        l = Math.min(l, p[0]); r = Math.max(r, p[0]);
                        t = Math.min(t, p[1]); bt = Math.max(bt, p[1]);
                    }
                    if (r - l > 4f && bt - t > 4f) { boxes.add(new RectF(l, t, r, bt)); objects.add((PDImageXObject) xobj); }
                } else if (xobj instanceof PDFormXObject) {
                    showForm((PDFormXObject) xobj);
                }
            } else {
                super.processOperator(operator, operands);
            }
        }
    }



    /** Gambar pada halaman beserta kedudukannya (untuk penukaran ke Word). */
    public static final class ImgBox {
        public final RectF rect;
        public final java.awt.image.BufferedImage image;

        ImgBox(RectF rect, java.awt.image.BufferedImage image) { this.rect = rect; this.image = image; }
    }

    public List<ImgBox> analyzeImages(int index) {
        if (doc == null) throw new IllegalStateException("PDF not open");
        List<ImgBox> out = new ArrayList<>();
        try {
            PDPage page = doc.getPage(index);
            ImageFinder f = new ImageFinder(xform(page));
            f.processPage(page);
            for (int i = 0; i < f.boxes.size(); i++) {
                try {
                    java.awt.image.BufferedImage bi = f.objects.get(i).getImage();
                    if (bi != null) out.add(new ImgBox(f.boxes.get(i), bi));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------------------------------------------------------------- Objek vektor & blok teks (mod Advanced)

    /** Kotak objek vektor pada halaman: kumpulan (form XObject) dan laluan tunggal (garis, segi empat, lengkung). */
    public static final class ObjectInfo {
        public final List<RectF> groups = new ArrayList<>();
        public final List<RectF> paths = new ArrayList<>();
    }

    public ObjectInfo analyzeObjects(int index) {
        if (doc == null) throw new IllegalStateException("PDF not open");
        ObjectInfo out = new ObjectInfo();
        try {
            PDPage page = doc.getPage(index);
            ObjectFinder f = new ObjectFinder(page, xform(page), out);
            f.processPage(page);
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static final class ObjectFinder extends PDFGraphicsStreamEngine {
        final PageXform xf;
        final ObjectInfo out;
        final float pageW, pageH;
        float minX, minY, maxX, maxY;
        boolean has;
        java.awt.geom.Point2D cur = new java.awt.geom.Point2D.Float();

        ObjectFinder(PDPage page, PageXform xf, ObjectInfo out) {
            super(page);
            this.xf = xf;
            this.out = out;
            this.pageW = xf.dispW;
            this.pageH = xf.dispH;
            reset();
        }

        private void reset() { has = false; minX = minY = Float.MAX_VALUE; maxX = maxY = -Float.MAX_VALUE; }

        private void add(double x, double y) {
            float[] d = xf.toDisplay((float) x, (float) y);
            minX = Math.min(minX, d[0]); maxX = Math.max(maxX, d[0]);
            minY = Math.min(minY, d[1]); maxY = Math.max(maxY, d[1]);
            has = true;
        }

        private boolean tooBig(float w, float h) { return w > 0.4f * pageW && h > 0.4f * pageH; }

        private void finish(boolean stroke) {
            if (!has) return;
            float pad = 0f;
            if (stroke) {
                Matrix m = getGraphicsState().getCurrentTransformationMatrix();
                pad = Math.max(0.4f, getGraphicsState().getLineWidth() * Math.abs(m.getScalingFactorX()) / 2f);
            }
            float l = minX - pad, t = minY - pad, r = maxX + pad, b = maxY + pad;
            if (r - l < 40000f && !tooBig(r - l, b - t) && r > -50 && l < pageW + 50 && b > -50 && t < pageH + 50) out.paths.add(new RectF(l, t, r, b));
            reset();
        }

        @Override public void showForm(PDFormXObject form) throws IOException {
            try {
                PDRectangle bb = form.getBBox();
                if (bb != null) {
                    Matrix m = form.getMatrix().multiply(getGraphicsState().getCurrentTransformationMatrix());
                    float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
                    float[][] c = {{bb.getLowerLeftX(), bb.getLowerLeftY()}, {bb.getUpperRightX(), bb.getLowerLeftY()},
                            {bb.getUpperRightX(), bb.getUpperRightY()}, {bb.getLowerLeftX(), bb.getUpperRightY()}};
                    for (float[] p : c) {
                        java.awt.geom.Point2D.Float q = m.transformPoint(p[0], p[1]);
                        float[] d = xf.toDisplay(q.x, q.y);
                        l = Math.min(l, d[0]); r = Math.max(r, d[0]); t = Math.min(t, d[1]); b = Math.max(b, d[1]);
                    }
                    if (r - l > 4f && b - t > 4f && !tooBig(r - l, b - t) && r > 0 && l < pageW && b > 0 && t < pageH) out.groups.add(new RectF(l, t, r, b));
                }
            } catch (Throwable ignored) {
            }
            super.showForm(form);
        }

        @Override public void appendRectangle(java.awt.geom.Point2D p0, java.awt.geom.Point2D p1, java.awt.geom.Point2D p2, java.awt.geom.Point2D p3) {
            add(p0.getX(), p0.getY()); add(p1.getX(), p1.getY()); add(p2.getX(), p2.getY()); add(p3.getX(), p3.getY());
        }

        @Override public void drawImage(PDImage pdImage) { }

        @Override public void clip(int windingRule) { }

        @Override public void moveTo(float x, float y) { add(x, y); cur = new java.awt.geom.Point2D.Float(x, y); }

        @Override public void lineTo(float x, float y) { add(x, y); cur = new java.awt.geom.Point2D.Float(x, y); }

        @Override public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            add(x1, y1); add(x2, y2); add(x3, y3); cur = new java.awt.geom.Point2D.Float(x3, y3);
        }

        @Override public java.awt.geom.Point2D getCurrentPoint() { return cur; }

        @Override public void closePath() { }

        @Override public void endPath() { reset(); }

        @Override public void strokePath() { finish(true); }

        @Override public void fillPath(int windingRule) { finish(false); }

        @Override public void fillAndStrokePath(int windingRule) { finish(true); }

        @Override public void shadingFill(COSName shadingName) { }
    }

    /** Blok teks: beberapa baris bersebelahan dengan fon yang sama, dikumpulkan sebagai satu perenggan. */
    public static final class Block {
        public final List<TextRun> runs = new ArrayList<>();
        public final RectF rect;

        Block(List<TextRun> rs) {
            runs.addAll(rs);
            RectF r = new RectF(rs.get(0).rect);
            for (TextRun t : rs) {
                r.left = Math.min(r.left, t.rect.left); r.top = Math.min(r.top, t.rect.top);
                r.right = Math.max(r.right, t.rect.right); r.bottom = Math.max(r.bottom, t.rect.bottom);
            }
            rect = r;
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.size(); i++) { if (i > 0) sb.append('\n'); sb.append(runs.get(i).text); }
            return sb.toString();
        }

        public TextRun first() { return runs.get(0); }

        /** Baris-baris hampir sama panjang = satu perenggan yang dibungkus (boleh disusun semula). */
        public boolean isWrapped() {
            if (runs.size() < 2) return false;
            float max = 0;
            for (TextRun r : runs) max = Math.max(max, r.rect.width());
            for (int i = 0; i < runs.size() - 1; i++) if (runs.get(i).rect.width() < 0.8f * max) return false;
            return true;
        }

        /** Teks untuk suntingan: perenggan dibungkus digabung dengan ruang, selainnya kekal baris asal. */
        public String editText() {
            if (!isWrapped()) return text();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.size(); i++) { if (i > 0) sb.append(' '); sb.append(runs.get(i).text.trim()); }
            return sb.toString();
        }

        /** Jarak garis dasar antara baris (median), 0 jika satu baris. */
        public float leading() {
            if (runs.size() < 2) return 0f;
            float[] d = new float[runs.size() - 1];
            for (int i = 1; i < runs.size(); i++) d[i - 1] = base(runs.get(i)) - base(runs.get(i - 1));
            java.util.Arrays.sort(d);
            return d[d.length / 2];
        }
    }

    static float base(TextRun r) { return r.rect.top + r.size * 0.95f; }

    public static List<Block> groupBlocks(List<TextRun> runs) {
        List<TextRun> sorted = new ArrayList<>(runs);
        sorted.sort((a, b) -> { int c = Float.compare(base(a), base(b)); return c != 0 ? c : Float.compare(a.rect.left, b.rect.left); });
        List<List<TextRun>> groups = new ArrayList<>();
        for (TextRun r : sorted) {
            List<TextRun> best = null;
            float bestD = Float.MAX_VALUE;
            for (List<TextRun> g : groups) {
                TextRun l = g.get(g.size() - 1);
                float dy = base(r) - base(l);
                if (dy < 0.6f * r.size || dy > 2.3f * r.size) continue;
                if (Math.abs(l.size - r.size) > 0.15f * r.size || l.bold != r.bold || l.italic != r.italic || l.family != r.family) continue;
                boolean overlapX = r.rect.left <= l.rect.right && r.rect.right >= l.rect.left;
                boolean alignedLeft = Math.abs(r.rect.left - g.get(0).rect.left) <= 0.8f * r.size || Math.abs(r.rect.left - l.rect.left) <= 0.8f * r.size;
                if (!overlapX && !alignedLeft) continue;
                // jangan sambung jika baris-baris berselang-seli (jarak tidak sekata)
                if (g.size() >= 2) {
                    float prev = base(l) - base(g.get(g.size() - 2));
                    if (Math.abs(dy - prev) > 0.6f * r.size) continue;
                }
                if (dy < bestD) { bestD = dy; best = g; }
            }
            if (best == null) { best = new ArrayList<>(); groups.add(best); }
            best.add(r);
        }
        List<Block> out = new ArrayList<>();
        for (List<TextRun> g : groups) out.add(new Block(g));
        return out;
    }

    // ---------------------------------------------------------------- Terapkan suntingan

    private static PDFont loadFont(PDDocument d, Map<String, PDFont> cache, String fontName, int family, boolean bold, boolean italic) throws IOException {
        java.io.File sys = Fonts.systemFile(fontName, bold, italic);
        if (sys != null) {
            String k = "sys:" + sys.getPath();
            PDFont f = cache.get(k);
            if (f == null) {
                try {
                    f = PDType0Font.load(d, sys);
                    cache.put(k, f);
                } catch (Throwable ex) {
                    f = null;
                }
            }
            if (f != null) return f;
        }
        return loadFont(d, cache, family, bold, italic);
    }

    private static PDFont loadFont(PDDocument d, Map<String, PDFont> cache, int family, boolean bold, boolean italic) throws IOException {
        String path = Fonts.resourcePath(family, bold, italic);
        PDFont f = cache.get(path);
        if (f == null) {
            try (InputStream in = Fonts.open(family, bold, italic)) {
                f = PDType0Font.load(d, in);
            }
            cache.put(path, f);
        }
        return f;
    }

    private static String safe(PDFont font, String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\t') { sb.append("    "); continue; }
            try {
                font.encode(String.valueOf(ch));
                sb.append(ch);
            } catch (Exception e) {
                sb.append('?');
            }
        }
        return sb.toString();
    }

    private static void poly(PDPageContentStream cs, PageXform xf, List<PointF> pts) throws IOException {
        for (int i = 0; i < pts.size(); i++) {
            float[] u = xf.toUser(pts.get(i).x, pts.get(i).y);
            if (i == 0) cs.moveTo(u[0], u[1]); else cs.lineTo(u[0], u[1]);
        }
    }

    private static List<PointF> rotPts(List<PointF> pts, RectF b, float rot) {
        if (rot == 0f) return pts;
        List<PointF> o = new ArrayList<>();
        for (PointF p : pts) { float[] q = Items.rotPoint(p.x, p.y, b.centerX(), b.centerY(), rot); o.add(new PointF(q[0], q[1])); }
        return o;
    }

    private static List<PointF> rectPts(RectF r) {
        List<PointF> l = new ArrayList<>();
        l.add(new PointF(r.left, r.top)); l.add(new PointF(r.right, r.top));
        l.add(new PointF(r.right, r.bottom)); l.add(new PointF(r.left, r.bottom));
        return l;
    }

    private static void setFill(PDPageContentStream cs, int argb) throws IOException {
        cs.setNonStrokingColor(Geom.red(argb), Geom.green(argb), Geom.blue(argb));
        int a = Geom.alpha(argb);
        if (a < 255) {
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(a / 255f);
            cs.setGraphicsStateParameters(gs);
        }
    }

    private static void setStroke(PDPageContentStream cs, int argb, float width) throws IOException {
        cs.setStrokingColor(Geom.red(argb), Geom.green(argb), Geom.blue(argb));
        cs.setLineWidth(width);
        cs.setLineCapStyle(1);
        cs.setLineJoinStyle(1);
        int a = Geom.alpha(argb);
        if (a < 255) {
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setStrokingAlphaConstant(a / 255f);
            cs.setGraphicsStateParameters(gs);
        }
    }

    private static void fillRect(PDPageContentStream cs, PageXform xf, RectF r, int argb) throws IOException {
        cs.saveGraphicsState();
        setFill(cs, argb | 0xFF000000);
        poly(cs, xf, rectPts(r));
        cs.closePath();
        cs.fill();
        cs.restoreGraphicsState();
    }

    private static List<PointF> ellipsePts(RectF r) {
        float cx = r.centerX(), cy = r.centerY(), rx = r.width() / 2f, ry = r.height() / 2f;
        List<PointF> l = new ArrayList<>();
        for (int i = 0; i < 72; i++) {
            double t = 2.0 * Math.PI * i / 72.0;
            l.add(new PointF(cx + rx * (float) Math.cos(t), cy + ry * (float) Math.sin(t)));
        }
        return l;
    }

    public void applyEdits(File src, File dst, List<Item> items) throws IOException {
        if (items.isEmpty()) {
            Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        try (PDDocument d = Pdf.load(src)) {
            Map<String, PDFont> fonts = new HashMap<>();
            Map<Integer, List<Item>> byPage = new LinkedHashMap<>();
            for (Item it : items) byPage.computeIfAbsent(it.page, k -> new ArrayList<>()).add(it);
            for (Map.Entry<Integer, List<Item>> e : byPage.entrySet()) {
                int pi = e.getKey();
                if (pi < 0 || pi >= d.getNumberOfPages()) continue;
                PDPage page = d.getPage(pi);
                PageXform xf = xform(page);
                try (PDPageContentStream cs = new PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    for (Item item : e.getValue()) {
                        if (item instanceof TextItem && ((TextItem) item).cover != null) fillRect(cs, xf, ((TextItem) item).cover, ((TextItem) item).coverColor);
                        else if (item instanceof ImageItem && ((ImageItem) item).cover != null) fillRect(cs, xf, ((ImageItem) item).cover, ((ImageItem) item).coverColor);
                    }
                    for (Item item : e.getValue()) {
                        cs.saveGraphicsState();
                        try {
                            drawItem(d, cs, xf, fonts, item);
                        } finally {
                            cs.restoreGraphicsState();
                        }
                    }
                }
            }
            d.save(dst);
        }
    }

    private static void drawItem(PDDocument d, PDPageContentStream cs, PageXform xf, Map<String, PDFont> fonts, Item item) throws IOException {
        if (item instanceof TextItem) {
            TextItem t = (TextItem) item;
            RectF tb = t.bounds();
            drawText(d, cs, xf, fonts, t.fontName, t.family, t.bold, t.italic, t.size, t.color, t.x, t.y, t.lines(), t.lineHeight(), t.rot, tb.centerX(), tb.centerY());
        } else if (item instanceof ImageItem) {
            ImageItem im = (ImageItem) item;
            if (im.hidden) return;
            PDImageXObject img = im.photo ? JPEGFactory.createFromImage(d, toRgb(im.image), 0.88f) : LosslessFactory.createFromImage(d, im.image);
            RectF r = im.rect;
            float w = r.width(), h = r.height();
            float bx = r.left, by = r.bottom;
            if (im.rot != 0f) { float[] q = Items.rotPoint(bx, by, r.centerX(), r.centerY(), im.rot); bx = q[0]; by = q[1]; }
            double ang = Math.toRadians(im.rot);
            float c = (float) Math.cos(ang), s = (float) Math.sin(ang);
            float[] xa = userVec(xf, c, s), ya = userVec(xf, s, -c);
            float[] e = xf.toUser(bx, by);
            cs.drawImage(img, new Matrix(xa[0] * w, xa[1] * w, ya[0] * h, ya[1] * h, e[0], e[1]));
        } else if (item instanceof ShapeItem) {
            drawShape(cs, xf, (ShapeItem) item);
        } else if (item instanceof InkItem) {
            InkItem ink = (InkItem) item;
            if (ink.pts.isEmpty()) return;
            setStroke(cs, ink.color, ink.width);
            if (ink.pts.size() == 1) {
                PointF p = ink.pts.get(0);
                List<PointF> two = new ArrayList<>();
                two.add(p);
                two.add(new PointF(p.x + 0.01f, p.y));
                poly(cs, xf, two);
            } else {
                poly(cs, xf, ink.pts);
            }
            cs.stroke();
        } else if (item instanceof TableItem) {
            drawTable(d, cs, xf, fonts, (TableItem) item);
        }
    }

    /** JPEG tidak menyokong alfa: lukis pada latar putih. */
    private static java.awt.image.BufferedImage toRgb(java.awt.image.BufferedImage src) {
        if (src.getType() == java.awt.image.BufferedImage.TYPE_INT_RGB || src.getType() == java.awt.image.BufferedImage.TYPE_3BYTE_BGR) return src;
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(src.getWidth(), src.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = out.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    /** Vektor arah dalam ruang pengguna PDF bagi vektor paparan (vx,vy). */
    private static float[] userVec(PageXform xf, float vx, float vy) {
        float[] a = xf.toUser(0, 0), b = xf.toUser(vx, vy);
        return new float[]{b[0] - a[0], b[1] - a[1]};
    }

    private static void drawText(PDDocument d, PDPageContentStream cs, PageXform xf, Map<String, PDFont> fonts, String fontName, int family, boolean bold,
                                 boolean italic, float size, int color, float x, float y, String[] lines, float lh, float rot, float pivX, float pivY) throws IOException {
        PDFont font = loadFont(d, fonts, fontName, family, bold, italic);
        double ang = Math.toRadians(rot);
        float c = (float) Math.cos(ang), s = (float) Math.sin(ang);
        float[] xa = userVec(xf, c, s), ya = userVec(xf, s, -c);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().isEmpty()) continue;
            float bx = x, by = y + size * 0.95f + i * lh;
            if (rot != 0f) { float[] q = Items.rotPoint(bx, by, pivX, pivY, rot); bx = q[0]; by = q[1]; }
            float[] u = xf.toUser(bx, by);
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(Geom.red(color), Geom.green(color), Geom.blue(color));
            cs.setTextMatrix(new Matrix(xa[0], xa[1], ya[0], ya[1], u[0], u[1]));
            cs.showText(safe(font, lines[i]));
            cs.endText();
        }
    }

    private static void drawShape(PDPageContentStream cs, PageXform xf, ShapeItem s) throws IOException {
        RectF b = s.bounds();
        boolean hasFill = s.fill != 0 && (s.kind == ShapeKind.RECT || s.kind == ShapeKind.ELLIPSE);
        boolean hasStroke = s.color != 0 && s.width > 0f;
        switch (s.kind) {
            case RECT:
            case ELLIPSE: {
                if (!hasFill && !hasStroke) return;
                if (hasFill) setFill(cs, s.fill);
                if (hasStroke) setStroke(cs, s.color, s.width);
                poly(cs, xf, rotPts(s.kind == ShapeKind.RECT ? rectPts(b) : ellipsePts(b), b, s.rot));
                cs.closePath();
                if (hasFill && hasStroke) cs.fillAndStroke(); else if (hasFill) cs.fill(); else cs.stroke();
                break;
            }
            case LINE: {
                if (!hasStroke) return;
                setStroke(cs, s.color, s.width);
                List<PointF> l = new ArrayList<>();
                l.add(s.p1); l.add(s.p2);
                poly(cs, xf, l);
                cs.stroke();
                break;
            }
            case ARROW: {
                if (!hasStroke) return;
                setStroke(cs, s.color, s.width);
                PointF[] h = s.headPoints();
                List<PointF> l = new ArrayList<>();
                l.add(s.p1); l.add(s.p2);
                poly(cs, xf, l);
                cs.stroke();
                List<PointF> hd = new ArrayList<>();
                hd.add(h[0]); hd.add(s.p2); hd.add(h[1]);
                poly(cs, xf, hd);
                cs.stroke();
                break;
            }
        }
    }

    private static void drawTable(PDDocument d, PDPageContentStream cs, PageXform xf, Map<String, PDFont> fonts, TableItem t) throws IOException {
        RectF r = t.rect;
        float cw = r.width() / t.cols, rh = r.height() / t.rows;
        setStroke(cs, t.lineColor, 0.8f);
        for (int i = 0; i <= t.rows; i++) {
            float y = r.top + i * rh;
            List<PointF> l = new ArrayList<>();
            l.add(new PointF(r.left, y)); l.add(new PointF(r.right, y));
            poly(cs, xf, l);
            cs.stroke();
        }
        for (int j = 0; j <= t.cols; j++) {
            float x = r.left + j * cw;
            List<PointF> l = new ArrayList<>();
            l.add(new PointF(x, r.top)); l.add(new PointF(x, r.bottom));
            poly(cs, xf, l);
            cs.stroke();
        }
        for (int i = 0; i < t.rows; i++) {
            for (int j = 0; j < t.cols; j++) {
                String txt = t.cells[i][j];
                if (txt == null || txt.trim().isEmpty()) continue;
                RectF cell = new RectF(r.left + j * cw, r.top + i * rh, r.left + (j + 1) * cw, r.top + (i + 1) * rh);
                cs.saveGraphicsState();
                poly(cs, xf, rectPts(cell));
                cs.closePath();
                cs.clip();
                drawText(d, cs, xf, fonts, "", t.family, false, false, t.size, t.textColor, cell.left + 3f, cell.top + (rh - t.size * 1.2f) / 2f, txt.split("\n", -1), t.size * 1.2f, 0f, 0f, 0f);
                cs.restoreGraphicsState();
            }
        }
    }
}
