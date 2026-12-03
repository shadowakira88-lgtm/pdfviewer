package com.elena.fileviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.LookupOp;
import java.awt.image.ShortLookupTable;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Paparan dokumen PDF bergulung selanjar: render halaman secara malas, zoom, putar, mod malam. */
public final class DocView extends JComponent implements Scrollable {
    private static final int GAP = 14, MARGIN = 16;
    private static final long CACHE_PIXELS = 80_000_000L;
    private static final int MAX_RENDER_PIXELS = 16_000_000;

    private PDDocument doc;
    private PDFRenderer renderer;
    private float[][] sizes = new float[0][];
    private int[] baseRot = new int[0];
    private int rotAdd;
    private float zoom = 1f; // 1.0 = 96 dpi
    private boolean night;
    private int[] top = new int[0], pw = new int[0], ph = new int[0];
    private int totalW, totalH;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pdf-render");
        t.setDaemon(true);
        return t;
    });
    private final Object docLock = new Object();
    private long generation;

    private static final class Entry {
        final BufferedImage img;
        final float scale;

        Entry(BufferedImage img, float scale) { this.img = img; this.scale = scale; }
    }

    private final LinkedHashMap<Integer, Entry> cache = new LinkedHashMap<>(16, 0.75f, true);
    private long cachePixels;
    private final Set<String> pending = new HashSet<>();

    /** Dilukis di atas halaman (suntingan). */
    public Consumer<Graphics2D> overlay;
    public Runnable onLayoutChanged;
    public Runnable onZoomChanged;

    public DocView() {
        setOpaque(true);
        setFocusable(true);
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { repaint(); if (onLayoutChanged != null) onLayoutChanged.run(); }
        });
        addMouseWheelListener(e -> {
            if ((e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                float f = e.getPreciseWheelRotation() < 0 ? 1.1f : 1 / 1.1f;
                setZoom(zoom * f, e.getPoint());
                e.consume();
            } else {
                Container p = getParent();
                if (p != null && p.getParent() instanceof JScrollPane) {
                    ((JScrollPane) p.getParent()).dispatchEvent(SwingUtilities.convertMouseEvent(this, e, p.getParent()));
                }
            }
        });
        // seret untuk menggulung (mod baca)
        MouseAdapter pan = new MouseAdapter() {
            Point last;

            @Override public void mousePressed(MouseEvent e) {
                // mod baca: butang kiri; mod edit: butang tengah (roda) sahaja
                if (panEnabled && SwingUtilities.isLeftMouseButton(e) || SwingUtilities.isMiddleMouseButton(e)) {
                    last = e.getLocationOnScreen();
                    setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                }
            }

            @Override public void mouseDragged(MouseEvent e) {
                if (last == null || !(getParent() instanceof JViewport)) return;
                Point now = e.getLocationOnScreen();
                JViewport vp = (JViewport) getParent();
                Point p = vp.getViewPosition();
                p.translate(last.x - now.x, last.y - now.y);
                p.x = Math.max(0, Math.min(Math.max(0, getWidth() - vp.getWidth()), p.x));
                p.y = Math.max(0, Math.min(Math.max(0, getHeight() - vp.getHeight()), p.y));
                vp.setViewPosition(p);
                last = now;
            }

            @Override public void mouseReleased(MouseEvent e) { if (last != null) { last = null; setCursor(Cursor.getDefaultCursor()); } }
        };
        addMouseListener(pan);
        addMouseMotionListener(pan);
    }

    public boolean panEnabled = true;

    // ---------------------------------------------------------------- Dokumen

    public boolean hasDoc() { return doc != null; }

    public PDDocument document() { return doc; }

    public int pageCount() { return sizes.length; }

    public void setDocument(PDDocument d) {
        synchronized (docLock) {
            closeDoc();
            doc = d;
            renderer = new PDFRenderer(d);
            baseRot = new int[d.getNumberOfPages()];
            for (int i = 0; i < baseRot.length; i++) baseRot[i] = d.getPage(i).getRotation();
            rotAdd = 0;
        }
        flush();
        recomputeSizes();
        relayout();
    }

    private void closeDoc() {
        try { if (doc != null) doc.close(); } catch (IOException ignored) {}
        doc = null;
        renderer = null;
    }

    public void close() {
        synchronized (docLock) { closeDoc(); }
        flush();
        sizes = new float[0][];
        relayout();
    }

    private void flush() {
        generation++;
        cache.clear();
        cachePixels = 0;
        pending.clear();
    }

    private void recomputeSizes() {
        synchronized (docLock) {
            sizes = doc == null ? new float[0][] : Engine.pageSizes(doc);
        }
    }

    /** Render satu halaman (untuk mengambil sampel warna). Panggil dari benang bukan-UI jika boleh. */
    public BufferedImage renderPage(int page, float pxPerPoint) {
        synchronized (docLock) {
            if (renderer == null || page < 0 || page >= doc.getNumberOfPages()) return null;
            try {
                return renderer.renderImage(page, pxPerPoint * 72f / 72f * 1f, ImageType.RGB);
            } catch (Exception e) {
                return null;
            }
        }
    }

    /** Render hanya satu kawasan halaman (unit titik, koordinat paparan). Hasil: imej dengan skala 'scale' piksel/titik. */
    public BufferedImage renderRegion(int page, float l, float t, float r, float b, float scale) {
        synchronized (docLock) {
            if (renderer == null || page < 0 || page >= doc.getNumberOfPages()) return null;
            int w = Math.max(1, (int) Math.ceil((r - l) * scale)), h = Math.max(1, (int) Math.ceil((b - t) * scale));
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            try {
                g.setBackground(Color.WHITE);
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, w, h);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setClip(0, 0, w, h);
                g.translate(-l * scale, -t * scale);
                renderer.renderPageToGraphics(page, g, scale);
            } catch (Exception e) {
                return null;
            } finally {
                g.dispose();
            }
            return img;
        }
    }

    public int rotation() { return rotAdd; }

    /** Putaran paparan sahaja (tidak diubah dalam fail). */
    public void setRotation(int deg) {
        if (doc == null) return;
        int r = ((deg % 360) + 360) % 360;
        synchronized (docLock) {
            for (int i = 0; i < baseRot.length; i++) doc.getPage(i).setRotation((baseRot[i] + r) % 360);
            rotAdd = r;
        }
        flush();
        recomputeSizes();
        relayout();
    }

    public void setNight(boolean n) {
        night = n;
        flush();
        repaint();
    }

    // ---------------------------------------------------------------- Susun atur

    public float zoom() { return zoom; }

    public float pxPerPt() { return zoom * 96f / 72f; }

    private void relayout() {
        int n = sizes.length;
        top = new int[n]; pw = new int[n]; ph = new int[n];
        float s = pxPerPt();
        int y = MARGIN, maxW = 0;
        for (int i = 0; i < n; i++) {
            pw[i] = Math.max(1, Math.round(sizes[i][0] * s));
            ph[i] = Math.max(1, Math.round(sizes[i][1] * s));
            top[i] = y;
            y += ph[i] + GAP;
            maxW = Math.max(maxW, pw[i]);
        }
        totalW = maxW + 2 * MARGIN;
        totalH = n == 0 ? 0 : y - GAP + MARGIN;
        setPreferredSize(new Dimension(totalW, totalH));
        revalidate();
        repaint();
        if (onLayoutChanged != null) onLayoutChanged.run();
    }

    public void setZoom(float z, Point anchor) {
        z = Math.max(0.1f, Math.min(6f, z));
        if (Math.abs(z - zoom) < 0.0001f) return;
        JViewport vp = getParent() instanceof JViewport ? (JViewport) getParent() : null;
        double ry = 0, rx = 0;
        Point a = anchor;
        if (vp != null && totalH > 0 && totalW > 0) {
            Point vpos = vp.getViewPosition();
            if (a == null) a = new Point(vp.getWidth() / 2 + vpos.x, vp.getHeight() / 2 + vpos.y);
            ry = (a.y) / (double) totalH;
            rx = (a.x) / (double) Math.max(totalW, 1);
        }
        int offX = vp == null || a == null ? 0 : a.x - vp.getViewPosition().x;
        int offY = vp == null || a == null ? 0 : a.y - vp.getViewPosition().y;
        zoom = z;
        flushImagesKeepStale();
        relayout();
        if (vp != null) {
            vp.validate();
            int nx = (int) Math.round(rx * totalW) - offX;
            int ny = (int) Math.round(ry * totalH) - offY;
            vp.setViewPosition(new Point(Math.max(0, nx), Math.max(0, ny)));
        }
        if (onZoomChanged != null) onZoomChanged.run();
    }

    /** Selepas zoom, imej lama dikekalkan (dilukis diskala) sementara versi tajam dirender. */
    private void flushImagesKeepStale() {
        generation++;
        pending.clear();
    }

    public void fitWidth() {
        if (sizes.length == 0 || !(getParent() instanceof JViewport)) return;
        float maxPt = 0;
        for (float[] s : sizes) maxPt = Math.max(maxPt, s[0]);
        int avail = ((JViewport) getParent()).getWidth() - 2 * MARGIN;
        if (avail < 50) return;
        setZoom(avail / (maxPt * 96f / 72f), null);
    }

    public int pageTop(int i) { return top[i]; }

    public Rectangle pageRect(int i) {
        int x = (Math.max(getWidth(), totalW) - pw[i]) / 2;
        return new Rectangle(x, top[i], pw[i], ph[i]);
    }

    public int pageAt(int x, int y) {
        for (int i = 0; i < top.length; i++) {
            if (y >= top[i] - GAP / 2 && y < top[i] + ph[i] + GAP / 2) return i;
        }
        return -1;
    }

    /** Titik piksel -> titik halaman (koordinat paparan, unit pt). */
    public float[] toPt(int page, int x, int y) {
        Rectangle r = pageRect(page);
        float s = pxPerPt();
        return new float[]{(x - r.x) / s, (y - r.y) / s};
    }

    public Point toPx(int page, float xPt, float yPt) {
        Rectangle r = pageRect(page);
        float s = pxPerPt();
        return new Point(Math.round(r.x + xPt * s), Math.round(r.y + yPt * s));
    }

    public float[] pageSizePt(int i) { return sizes[i]; }

    /** Halaman yang paling ketara di viewport. */
    public int currentPage() {
        if (!(getParent() instanceof JViewport) || sizes.length == 0) return 0;
        JViewport vp = (JViewport) getParent();
        int mid = vp.getViewPosition().y + vp.getHeight() / 3;
        int p = pageAt(0, mid);
        if (p >= 0) return p;
        return mid < MARGIN ? 0 : sizes.length - 1;
    }

    public void goToPage(int i) {
        if (i < 0 || i >= sizes.length || !(getParent() instanceof JViewport)) return;
        JViewport vp = (JViewport) getParent();
        vp.setViewPosition(new Point(vp.getViewPosition().x, Math.max(0, top[i] - MARGIN / 2)));
    }

    // ---------------------------------------------------------------- Lukis

    private static final LookupOp INVERT;

    static {
        short[] inv = new short[256];
        for (int i = 0; i < 256; i++) inv[i] = (short) (255 - i);
        INVERT = new LookupOp(new ShortLookupTable(0, inv), null);
    }

    private float dpiScale() {
        GraphicsConfiguration gc = getGraphicsConfiguration();
        if (gc == null) return 1f;
        AffineTransform t = gc.getDefaultTransform();
        return (float) Math.max(1.0, t.getScaleX());
    }

    @Override protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setColor(night ? new Color(0x1A1A1A) : new Color(0x4A4D52));
        g.fillRect(0, 0, getWidth(), getHeight());
        Rectangle clip = g.getClipBounds() != null ? g.getClipBounds() : new Rectangle(0, 0, getWidth(), getHeight());
        float want = pxPerPt() * dpiScale();
        for (int i = 0; i < sizes.length; i++) {
            if (top[i] > clip.y + clip.height || top[i] + ph[i] < clip.y) continue;
            Rectangle r = pageRect(i);
            g.setColor(night ? Color.BLACK : Color.WHITE);
            g.fillRect(r.x, r.y, r.width, r.height);
            Entry e = cache.get(i);
            if (e != null) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(e.img, r.x, r.y, r.width, r.height, null);
            }
            if (e == null || Math.abs(e.scale - capped(i, want)) > 0.02f * want) request(i, want);
        }
        // muat awal jiran halaman yang kelihatan
        int first = -1, last = -1;
        for (int i = 0; i < sizes.length; i++) {
            if (top[i] <= clip.y + clip.height && top[i] + ph[i] >= clip.y) { if (first < 0) first = i; last = i; }
        }
        if (first >= 0) {
            if (first > 0) request(first - 1, want);
            if (last + 1 < sizes.length) request(last + 1, want);
        }
        if (overlay != null) {
            Graphics2D og = (Graphics2D) g.create();
            og.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            og.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            og.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            overlay.accept(og);
            og.dispose();
        }
        g.dispose();
    }

    private float capped(int page, float want) {
        float w = sizes[page][0] * want, h = sizes[page][1] * want;
        if (w * h > MAX_RENDER_PIXELS) return (float) Math.sqrt(MAX_RENDER_PIXELS / (double) (sizes[page][0] * sizes[page][1]));
        return want;
    }

    private void request(int page, float want) {
        if (page < 0 || page >= sizes.length) return;
        float scale = capped(page, want);
        Entry e = cache.get(page);
        if (e != null && Math.abs(e.scale - scale) <= 0.02f * want) return;
        String key = page + "@" + Math.round(scale * 100);
        if (!pending.add(key)) return;
        final long gen = generation;
        final boolean inv = night;
        worker.execute(() -> {
            BufferedImage img = null;
            try {
                synchronized (docLock) {
                    if (renderer != null && gen == generation && page < doc.getNumberOfPages()) {
                        img = renderer.renderImage(page, scale, ImageType.RGB);
                    }
                }
                if (img != null && inv) img = INVERT.filter(img, null);
            } catch (Throwable ignored) {
            }
            final BufferedImage out = img;
            SwingUtilities.invokeLater(() -> {
                pending.remove(key);
                if (out == null || gen != generation && false) return;
                Entry old = cache.remove(page);
                if (old != null) cachePixels -= (long) old.img.getWidth() * old.img.getHeight();
                cache.put(page, new Entry(out, scale));
                cachePixels += (long) out.getWidth() * out.getHeight();
                Iterator<Map.Entry<Integer, Entry>> it = cache.entrySet().iterator();
                while (cachePixels > CACHE_PIXELS && it.hasNext()) {
                    Map.Entry<Integer, Entry> me = it.next();
                    if (me.getKey() == page) continue;
                    cachePixels -= (long) me.getValue().img.getWidth() * me.getValue().img.getHeight();
                    it.remove();
                }
                if (page < sizes.length) { Rectangle r = pageRect(page); repaint(r.x, r.y, r.width, r.height); }
            });
        });
    }

    // ---------------------------------------------------------------- Scrollable

    @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(900, 700); }

    @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 48; }

    @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return Math.max(100, (int) (r.height * 0.9)); }

    @Override public boolean getScrollableTracksViewportWidth() { return getParent() instanceof JViewport && ((JViewport) getParent()).getWidth() > totalW; }

    @Override public boolean getScrollableTracksViewportHeight() { return getParent() instanceof JViewport && ((JViewport) getParent()).getHeight() > totalH; }
}
