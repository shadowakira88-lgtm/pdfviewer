package com.elena.fileviewer;

import com.elena.fileviewer.Engine.Block;
import com.elena.fileviewer.Engine.ImgBox;
import com.elena.fileviewer.Engine.PageInfo;
import com.elena.fileviewer.Engine.TextRun;
import com.elena.fileviewer.Geom.RectF;
import com.elena.fileviewer.PdfToWord.Table;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** Model halaman yang dikongsi oleh penukar Excel dan PowerPoint. */
final class PdfExtract {
    private PdfExtract() {}

    static final class Page {
        float w, h;
        boolean drawing;
        PageInfo info;
        final List<Table> tables = new ArrayList<>();
        final List<Block> blocks = new ArrayList<>();   // teks di luar jadual
        final List<TextRun> free = new ArrayList<>();
        final List<ImgBox> images = new ArrayList<>();
        final Map<TextRun, Float> hanging = new IdentityHashMap<>();
    }

    static Page load(Engine eng, int pg, boolean withImages) throws IOException {
        Page p = new Page();
        PageInfo pi = eng.analyze(pg);
        Engine.ObjectInfo oi = eng.analyzeObjects(pg);
        p.info = pi;
        p.w = pi.width;
        p.h = pi.height;
        p.tables.addAll(PdfToWord.detectTables(oi.paths, pi.width, pi.height));
        int other = 0;
        for (RectF q : oi.paths) {
            boolean in = false;
            for (Table t : p.tables) if (q.centerX() >= t.bbox.left - 3 && q.centerX() <= t.bbox.right + 3 && q.centerY() >= t.bbox.top - 3 && q.centerY() <= t.bbox.bottom + 3) { in = true; break; }
            if (!in) other++;
        }
        p.drawing = other > PdfToWord.DRAWING_PATHS;
        List<TextRun> runs = PdfToWord.prepare(pi.runs, p.hanging);
        for (TextRun r : runs) {
            Table in = null;
            for (Table t : p.tables) {
                if (r.rect.centerX() >= t.bbox.left - 1f && r.rect.centerX() <= t.bbox.right + 1f && r.rect.centerY() >= t.bbox.top - 1f && r.rect.centerY() <= t.bbox.bottom + 1f) { in = t; break; }
            }
            if (in != null) in.runs.add(r); else p.free.add(r);
        }
        List<TextRun> plain = new ArrayList<>();
        for (TextRun r : p.free) {
            if (p.hanging.containsKey(r)) { List<TextRun> one = new ArrayList<>(); one.add(r); p.blocks.add(new Block(one)); } else plain.add(r);
        }
        p.blocks.addAll(Engine.groupBlocks(plain));
        if (withImages) p.images.addAll(eng.analyzeImages(pg));
        return p;
    }

    static boolean isDrawingOnly(Page p) { return p.drawing; }

    /** JPEG (foto) atau PNG (ada lutsinar). */
    static byte[] encode(BufferedImage img, boolean jpeg) throws IOException {
        BufferedImage out = img;
        if (jpeg && img.getType() != BufferedImage.TYPE_INT_RGB && img.getType() != BufferedImage.TYPE_3BYTE_BGR) {
            out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (jpeg) {
            javax.imageio.ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
            javax.imageio.ImageWriteParam prm = w.getDefaultWriteParam();
            prm.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            prm.setCompressionQuality(0.88f);
            try (javax.imageio.stream.ImageOutputStream ios = ImageIO.createImageOutputStream(bo)) {
                w.setOutput(ios);
                w.write(null, new javax.imageio.IIOImage(out, null, null), prm);
            }
            w.dispose();
        } else ImageIO.write(out, "png", bo);
        return bo.toByteArray();
    }
}
