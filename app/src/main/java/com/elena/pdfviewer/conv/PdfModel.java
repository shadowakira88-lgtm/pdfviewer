package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.List;

/** Model teks hasil analisis PDF; dipakai oleh penulis Word/Excel/PowerPoint. */
public final class PdfModel {
    public static final class Seg {
        public float x, w, size;
        public String text;
        public boolean bold, italic;
        public int family;
        public Seg(float x, float w, float size, String text, boolean bold, boolean italic, int family) {
            this.x = x; this.w = w; this.size = size; this.text = text; this.bold = bold; this.italic = italic; this.family = family;
        }
    }

    public static final class Line {
        public float y, h;
        public final List<Seg> segs = new ArrayList<>();
        public float x() { return segs.isEmpty() ? 0 : segs.get(0).x; }
        public float right() { Seg s = segs.get(segs.size() - 1); return s.x + s.w; }
        public float size() { float m = 0; for (Seg s : segs) m = Math.max(m, s.size); return m; }
    }

    public static final class Page {
        public float w, h;
        public final List<Line> lines = new ArrayList<>();
        /** JPEG halaman (untuk halaman tanpa teks, mis. imbasan). */
        public byte[] image;
    }

    public final List<Page> pages = new ArrayList<>();
}
