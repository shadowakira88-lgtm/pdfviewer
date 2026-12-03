package com.elena.fileviewer;

import com.elena.fileviewer.Geom.PointF;
import com.elena.fileviewer.Geom.RectF;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Item suntingan. Semua koordinat dalam "titik halaman" (1/72 inci), asal di kiri atas halaman
 * seperti yang dipaparkan (putaran halaman sudah diambil kira).
 */
public final class Items {
    private Items() {}

    public enum ShapeKind { RECT, ELLIPSE, LINE, ARROW }

    public static abstract class Item {
        public int page;

        protected Item(int page) { this.page = page; }

        public abstract RectF bounds();

        public abstract void setBounds(RectF r);

        public abstract void move(float dx, float dy);

        public abstract Item copy();
    }

    static void remap(PointF p, RectF old, RectF nw) {
        float ow = old.width() < 0.01f ? 1f : old.width();
        float oh = old.height() < 0.01f ? 1f : old.height();
        p.x = nw.left + (p.x - old.left) / ow * nw.width();
        p.y = nw.top + (p.y - old.top) / oh * nw.height();
    }

    public static final class TextItem extends Item {
        public float x, y, size;
        public String text;
        public int color, coverColor, family;
        public boolean bold, italic;
        /** Kawasan teks asal yang perlu ditutup (null jika teks baharu). */
        public RectF cover;
        /** Jarak antara baris (0 = lalai 1.2 x saiz). */
        public float leading;
        // keadaan asal (untuk teks yang diambil daripada PDF): jika tidak berubah, tidak perlu ditulis semula
        String origText;
        float origX, origY, origSize, origLeading;
        boolean origBold, origItalic;
        int origFamily;

        /** Tandakan keadaan semasa sebagai asal. */
        public void markOriginal() {
            origText = text; origX = x; origY = y; origSize = size; origLeading = leading;
            origBold = bold; origItalic = italic; origFamily = family;
        }

        /** Teks PDF asal yang belum diubah apa-apa. */
        public boolean untouched() {
            return cover != null && origText != null && text.equals(origText) && x == origX && y == origY && size == origSize
                    && leading == origLeading && bold == origBold && italic == origItalic && family == origFamily;
        }

        public TextItem(int page, float x, float y, String text, float size, int color, boolean bold, boolean italic,
                        int family, RectF cover, int coverColor) {
            super(page);
            this.x = x; this.y = y; this.text = text; this.size = size; this.color = color;
            this.bold = bold; this.italic = italic; this.family = family; this.cover = cover; this.coverColor = coverColor;
        }

        public float lineHeight() { return leading > 0f ? leading : size * 1.2f; }

        public float baseline(int i) { return y + size * 0.95f + i * lineHeight(); }

        public String[] lines() { return text.split("\n", -1); }

        public float textWidth() {
            float w = 0;
            for (String l : lines()) w = Math.max(w, Fonts.measure(l, family, bold, italic, size));
            return w;
        }

        @Override public RectF bounds() {
            float w = Math.max(textWidth(), size * 0.6f);
            return new RectF(x, y, x + w, y + lines().length * lineHeight());
        }

        @Override public void setBounds(RectF r) {
            RectF old = bounds();
            float k = old.height() < 0.01f ? 1f : r.height() / old.height();
            size = Math.max(4f, Math.min(300f, size * k));
            x = r.left;
            y = r.top;
        }

        @Override public void move(float dx, float dy) { x += dx; y += dy; }

        @Override public Item copy() {
            TextItem c = new TextItem(page, x, y, text, size, color, bold, italic, family, cover == null ? null : new RectF(cover), coverColor);
            c.leading = leading;
            c.origText = origText; c.origX = origX; c.origY = origY; c.origSize = origSize; c.origLeading = origLeading;
            c.origBold = origBold; c.origItalic = origItalic; c.origFamily = origFamily;
            return c;
        }
    }

    public static final class ImageItem extends Item {
        public RectF rect;
        public BufferedImage image;
        public RectF cover;
        public int coverColor;
        public boolean photo, hidden, replaced;
        /** Kawasan yang dikumpulkan (group) sebagai satu gambar. */
        public boolean isGroup;

        public ImageItem(int page, RectF rect, BufferedImage image, RectF cover, int coverColor, boolean photo) {
            super(page);
            this.rect = rect; this.image = image; this.cover = cover; this.coverColor = coverColor; this.photo = photo;
        }

        /** Imej asal yang belum diubah: tidak perlu ditulis semula ke PDF. */
        public boolean untouched() {
            if (cover == null) return false;
            return !hidden && !replaced && Math.abs(cover.left - rect.left) < 0.01f && Math.abs(cover.top - rect.top) < 0.01f
                    && Math.abs(cover.right - rect.right) < 0.01f && Math.abs(cover.bottom - rect.bottom) < 0.01f;
        }

        @Override public RectF bounds() { return new RectF(rect); }

        @Override public void setBounds(RectF r) { rect.set(r); }

        @Override public void move(float dx, float dy) { rect.offset(dx, dy); }

        @Override public Item copy() {
            ImageItem c = new ImageItem(page, new RectF(rect), image, cover == null ? null : new RectF(cover), coverColor, photo);
            c.hidden = hidden;
            c.replaced = replaced;
            c.isGroup = isGroup;
            return c;
        }
    }

    public static final class ShapeItem extends Item {
        public ShapeKind kind;
        public PointF p1, p2;
        public int color, fill;
        public float width;

        public ShapeItem(int page, ShapeKind kind, PointF p1, PointF p2, int color, float width, int fill) {
            super(page);
            this.kind = kind; this.p1 = p1; this.p2 = p2; this.color = color; this.width = width; this.fill = fill;
        }

        @Override public RectF bounds() {
            return new RectF(Math.min(p1.x, p2.x), Math.min(p1.y, p2.y), Math.max(p1.x, p2.x), Math.max(p1.y, p2.y));
        }

        @Override public void setBounds(RectF r) {
            RectF old = bounds();
            remap(p1, old, r);
            remap(p2, old, r);
        }

        @Override public void move(float dx, float dy) { p1.offset(dx, dy); p2.offset(dx, dy); }

        @Override public Item copy() {
            return new ShapeItem(page, kind, new PointF(p1.x, p1.y), new PointF(p2.x, p2.y), color, width, fill);
        }

        /** Dua titik hujung kepala anak panah. */
        public PointF[] headPoints() {
            double ang = Math.atan2(p2.y - p1.y, p2.x - p1.x);
            float len = Math.max(8f, width * 4f);
            double a1 = ang + Math.PI - 0.45, a2 = ang + Math.PI + 0.45;
            return new PointF[]{
                    new PointF(p2.x + len * (float) Math.cos(a1), p2.y + len * (float) Math.sin(a1)),
                    new PointF(p2.x + len * (float) Math.cos(a2), p2.y + len * (float) Math.sin(a2))};
        }
    }

    public static final class InkItem extends Item {
        public final List<PointF> pts;
        public int color;
        public float width;

        public InkItem(int page, List<PointF> pts, int color, float width) {
            super(page);
            this.pts = pts; this.color = color; this.width = width;
        }

        @Override public RectF bounds() {
            if (pts.isEmpty()) return new RectF();
            float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (PointF p : pts) { l = Math.min(l, p.x); t = Math.min(t, p.y); r = Math.max(r, p.x); b = Math.max(b, p.y); }
            return new RectF(l, t, r, b);
        }

        @Override public void setBounds(RectF r) {
            RectF old = bounds();
            for (PointF p : pts) remap(p, old, r);
        }

        @Override public void move(float dx, float dy) { for (PointF p : pts) p.offset(dx, dy); }

        @Override public Item copy() {
            List<PointF> c = new ArrayList<>();
            for (PointF p : pts) c.add(new PointF(p.x, p.y));
            return new InkItem(page, c, color, width);
        }
    }

    public static final class TableItem extends Item {
        public RectF rect;
        public int rows, cols, lineColor, textColor, family;
        public String[][] cells;
        public float size;

        public TableItem(int page, RectF rect, int rows, int cols, String[][] cells, float size, int lineColor, int textColor, int family) {
            super(page);
            this.rect = rect; this.rows = rows; this.cols = cols; this.cells = cells; this.size = size;
            this.lineColor = lineColor; this.textColor = textColor; this.family = family;
        }

        @Override public RectF bounds() { return new RectF(rect); }

        @Override public void setBounds(RectF r) { rect.set(r); }

        @Override public void move(float dx, float dy) { rect.offset(dx, dy); }

        @Override public Item copy() {
            String[][] c = new String[rows][cols];
            for (int r = 0; r < rows; r++) for (int k = 0; k < cols; k++) c[r][k] = cells[r][k];
            return new TableItem(page, new RectF(rect), rows, cols, c, size, lineColor, textColor, family);
        }

        public void resize(int newRows, int newCols) {
            String[][] n = new String[newRows][newCols];
            for (int r = 0; r < newRows; r++)
                for (int c = 0; c < newCols; c++) n[r][c] = r < rows && c < cols ? cells[r][c] : "";
            cells = n;
            rows = newRows;
            cols = newCols;
        }
    }
}
