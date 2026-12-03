package com.elena.fileviewer;

/** Segi empat & titik boleh ubah (sepadan dengan RectF/PointF Android) supaya logik enjin kekal sama. */
public final class Geom {
    private Geom() {}

    public static final class RectF {
        public float left, top, right, bottom;

        public RectF() {}

        public RectF(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }

        public RectF(RectF o) { set(o); }

        public void set(RectF o) { left = o.left; top = o.top; right = o.right; bottom = o.bottom; }

        public float width() { return right - left; }

        public float height() { return bottom - top; }

        public float centerX() { return (left + right) / 2f; }

        public float centerY() { return (top + bottom) / 2f; }

        public void offset(float dx, float dy) { left += dx; right += dx; top += dy; bottom += dy; }

        public boolean contains(float x, float y) { return x >= left && x <= right && y >= top && y <= bottom; }

        public void sort() {
            if (left > right) { float t = left; left = right; right = t; }
            if (top > bottom) { float t = top; top = bottom; bottom = t; }
        }

        public java.awt.geom.Rectangle2D.Float toAwt() { return new java.awt.geom.Rectangle2D.Float(left, top, width(), height()); }
    }

    public static final class PointF {
        public float x, y;

        public PointF() {}

        public PointF(float x, float y) { this.x = x; this.y = y; }

        public void offset(float dx, float dy) { x += dx; y += dy; }
    }

    public static int alpha(int c) { return (c >>> 24) & 0xFF; }

    public static int red(int c) { return (c >> 16) & 0xFF; }

    public static int green(int c) { return (c >> 8) & 0xFF; }

    public static int blue(int c) { return c & 0xFF; }

    public static int rgb(int r, int g, int b) { return 0xFF000000 | (r << 16) | (g << 8) | b; }

    public static final int BLACK = 0xFF000000, WHITE = 0xFFFFFFFF;
}
