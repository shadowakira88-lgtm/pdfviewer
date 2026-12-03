package com.elena.fileviewer;

import com.elena.fileviewer.EditModel.ColorSampler;
import com.elena.fileviewer.Engine.PageInfo;
import com.elena.fileviewer.Engine.TextRun;
import com.elena.fileviewer.Geom.PointF;
import com.elena.fileviewer.Geom.RectF;
import com.elena.fileviewer.Items.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import javax.swing.*;

/** Lapisan suntingan di atas DocView: alat, pilih/seret item, taip semula teks terus pada halaman. */
public final class EditorLayer {
    public enum Tool { SELECT, TEXT, PEN, HIGHLIGHT, RECT, ELLIPSE, LINE, ARROW, WHITEOUT, IMAGE, TABLE }

    private static final float PAGE_PX = 2f; // piksel per titik untuk sampel warna

    private final DocView v;
    private final EditModel m = new EditModel();
    private Engine eng;
    private final Map<Integer, PageInfo> infos = new HashMap<>();
    private final Map<Integer, BufferedImage> bitmaps = new HashMap<>();

    public Tool tool = Tool.SELECT;
    public int color = Geom.rgb(0xD3, 0x2F, 0x2F);
    public float strokeWidth = 2f;
    public float fontSize = 14f;
    public int family = 0;
    public boolean bold, italic;
    public boolean enabled;
    /** false = Simple (klik terus taip semula teks), true = Advanced (blok teks, objek, garis, jadual). */
    public boolean advanced;
    public Runnable onChange;
    public java.util.function.Consumer<String> onStatus;

    private Item selected;
    private int dragPage = -1;
    private PointF dragStart, dragLast;
    private boolean dragMoving, dragResizing, dragCheckpointed;
    private Item creating;
    private final Map<Integer, Engine.ObjectInfo> objs = new HashMap<>();
    private int dragHandle = -1;
    private RectF marquee;
    private int marqueePage = -1;
    private boolean marqueeDrawing, marqueeArmed;
    private final JTextArea area = new JTextArea();
    private TextItem editing;
    private boolean editNew, editFresh;
    private String editOrig;

    public EditorLayer(DocView v) {
        this.v = v;
        v.setLayout(null);
        area.setBorder(BorderFactory.createLineBorder(new Color(0x1565C0), 1));
        area.setOpaque(true);
        area.setMargin(new Insets(0, 0, 0, 0));
        area.setLineWrap(false);
        area.setVisible(false);
        v.add(area);
        area.addKeyListener(new KeyAdapter() {
            @Override public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) { commitEdit(); }
                else if (e.getKeyCode() == KeyEvent.VK_ENTER && (e.isControlDown() || e.isShiftDown() && false)) { commitEdit(); }
            }
        });
        area.addFocusListener(new FocusAdapter() {
            @Override public void focusLost(FocusEvent e) { commitEdit(); }
        });
        MouseAdapter ma = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { onPress(e); }
            @Override public void mouseDragged(MouseEvent e) { onDrag(e); }
            @Override public void mouseReleased(MouseEvent e) { onRelease(e); }
            @Override public void mouseClicked(MouseEvent e) { if (e.getClickCount() == 2) onDouble(e); }
            @Override public void mouseMoved(MouseEvent e) { onMove(e); }
        };
        v.addMouseListener(ma);
        v.addMouseMotionListener(ma);
        v.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "del");
        v.getActionMap().put("del", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { deleteSelected(); }
        });
        v.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "esc");
        v.getActionMap().put("esc", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { marquee = null; marqueeDrawing = false; selected = null; fire(); v.repaint(); }
        });
        v.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "editsel");
        v.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), "editsel");
        v.getActionMap().put("editsel", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { if (enabled && selected instanceof TextItem) startEdit((TextItem) selected, false); }
        });
        v.overlay = this::paint;
    }

    // ------------------------------------------------------------ Sesi

    public EditModel model() { return m; }

    public boolean dirty() { return !m.effective().isEmpty(); }

    public void begin(Engine e) {
        eng = e;
        reset();
    }

    public void reset() {
        commitEdit();
        m.clear();
        infos.clear();
        objs.clear();
        bitmaps.clear();
        marquee = null;
        selected = null;
        creating = null;
        fire();
        v.repaint();
    }

    private void fire() { if (onChange != null) onChange.run(); }

    private void status(String s) { if (onStatus != null) onStatus.accept(s); }

    public void setEnabled(boolean on) {
        enabled = on;
        v.panEnabled = !on;
        if (!on) { commitEdit(); selected = null; }
        v.setCursor(on ? Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR) : Cursor.getDefaultCursor());
        v.repaint();
    }

    public void setAdvanced(boolean on) { commitEdit(); advanced = on; selected = null; marquee = null; fire(); v.repaint(); }

    public void setTool(Tool t) { commitEdit(); tool = t; creating = null; marquee = null; v.repaint(); }

    public boolean undo() { commitEdit(); boolean ok = m.undo(); selected = null; fire(); v.repaint(); return ok; }

    public boolean redo() { commitEdit(); boolean ok = m.redo(); selected = null; fire(); v.repaint(); return ok; }

    public boolean canUndo() { return m.canUndo(); }

    public boolean canRedo() { return m.canRedo(); }

    // ------------------------------------------------------------ Analisis halaman (malas)

    private PageInfo info(int page) {
        PageInfo pi = infos.get(page);
        if (pi == null && eng != null) {
            pi = eng.analyze(page);
            infos.put(page, pi);
        }
        return pi;
    }

    private BufferedImage bitmap(int page) {
        BufferedImage b = bitmaps.get(page);
        if (b == null) {
            b = v.renderPage(page, PAGE_PX);
            if (b != null) bitmaps.put(page, b);
        }
        return b;
    }

    // ------------------------------------------------------------ Tetikus

    private float[] pt(MouseEvent e, int page) { return v.toPt(page, e.getX(), e.getY()); }

    private Item hit(int page, float x, float y) {
        float tol = 4f / v.pxPerPt() * 1.0f + 1.5f;
        for (int i = m.items.size() - 1; i >= 0; i--) {
            Item it = m.items.get(i);
            if (it.page != page) continue;
            if (it instanceof ImageItem && ((ImageItem) it).hidden) continue;
            if (it != selected && (it instanceof ImageItem && ((ImageItem) it).untouched() || it instanceof TextItem && ((TextItem) it).untouched())) continue;
            RectF b = it.bounds();
            if (it instanceof ShapeItem && ((ShapeItem) it).kind == ShapeKind.LINE || it instanceof ShapeItem && ((ShapeItem) it).kind == ShapeKind.ARROW) {
                ShapeItem s = (ShapeItem) it;
                if (Line2D.ptSegDist(s.p1.x, s.p1.y, s.p2.x, s.p2.y, x, y) <= tol + s.width) return it;
                continue;
            }
            if (it instanceof InkItem) {
                InkItem k = (InkItem) it;
                for (int j = 0; j + 1 < k.pts.size(); j++) {
                    if (Line2D.ptSegDist(k.pts.get(j).x, k.pts.get(j).y, k.pts.get(j + 1).x, k.pts.get(j + 1).y, x, y) <= tol + k.width) return it;
                }
                if (k.pts.size() == 1 && Math.hypot(k.pts.get(0).x - x, k.pts.get(0).y - y) <= tol + k.width) return it;
                continue;
            }
            if (it instanceof ShapeItem && (((ShapeItem) it).fill == 0)) {
                // bentuk kosong: hanya garis tepi boleh dipilih
                ShapeItem s = (ShapeItem) it;
                RectF in = new RectF(b.left + tol, b.top + tol, b.right - tol, b.bottom - tol);
                boolean inOuter = x >= b.left - tol && x <= b.right + tol && y >= b.top - tol && y <= b.bottom + tol;
                boolean inInner = in.width() > 0 && in.height() > 0 && x > in.left && x < in.right && y > in.top && y < in.bottom;
                if (inOuter && !inInner) return it;
                continue;
            }
            if (x >= b.left - 1 && x <= b.right + 1 && y >= b.top - 1 && y <= b.bottom + 1) return it;
        }
        return null;
    }

    /** Indeks pemegang: 0 NW, 1 N, 2 NE, 3 W, 4 E, 5 SW, 6 S, 7 SE. -1 jika tiada. */
    private int handleAt(Item it, int page, MouseEvent e) {
        if (it == null || it instanceof InkItem || it.page != page) return -1;
        RectF b = it.bounds();
        float[] xs = {b.left, b.centerX(), b.right}, ys = {b.top, b.centerY(), b.bottom};
        int[][] map = {{0, 0}, {1, 0}, {2, 0}, {0, 1}, {2, 1}, {0, 2}, {1, 2}, {2, 2}};
        for (int i = 0; i < 8; i++) {
            if (!advanced && i != 7) continue;
            if (it instanceof TextItem && (i == 1 || i == 3 || i == 4 || i == 6)) continue;
            if (!advanced && it instanceof TextItem) continue;
            Point p = v.toPx(page, xs[map[i][0]], ys[map[i][1]]);
            if (Math.abs(e.getX() - p.x) <= 7 && Math.abs(e.getY() - p.y) <= 7) return i;
        }
        return -1;
    }

    private static int cursorFor(int h) {
        switch (h) {
            case 0: return Cursor.NW_RESIZE_CURSOR; case 1: return Cursor.N_RESIZE_CURSOR; case 2: return Cursor.NE_RESIZE_CURSOR;
            case 3: return Cursor.W_RESIZE_CURSOR; case 4: return Cursor.E_RESIZE_CURSOR; case 5: return Cursor.SW_RESIZE_CURSOR;
            case 6: return Cursor.S_RESIZE_CURSOR; default: return Cursor.SE_RESIZE_CURSOR;
        }
    }

    private void onMove(MouseEvent e) {
        if (!enabled) return;
        int page = v.pageAt(e.getX(), e.getY());
        Cursor c = Cursor.getDefaultCursor();
        if (page >= 0 && tool == Tool.SELECT) {
            float[] p = pt(e, page);
            int h = handleAt(selected, page, e);
            if (h >= 0) c = Cursor.getPredefinedCursor(cursorFor(h));
            else if (hit(page, p[0], p[1]) != null) c = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR);
            else if (advanced ? blockAt(page, p[0], p[1]) != null || imageAt(page, p[0], p[1]) != null : runAt(page, p[0], p[1]) != null || imageAt(page, p[0], p[1]) != null)
                c = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
            else if (advanced) c = Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR);
        } else if (page >= 0) c = Cursor.getPredefinedCursor(tool == Tool.TEXT ? Cursor.TEXT_CURSOR : Cursor.CROSSHAIR_CURSOR);
        v.setCursor(c);
    }

    private boolean covered(int page, RectF r) {
        for (Item it : m.items) {
            if (it instanceof TextItem && it.page == page && ((TextItem) it).cover != null && overlaps(((TextItem) it).cover, r)) return true;
        }
        return false;
    }

    private Engine.Block blockAt(int page, float x, float y) {
        PageInfo pi = info(page);
        if (pi == null) return null;
        List<TextRun> free = new ArrayList<>();
        for (TextRun r : pi.runs) if (!covered(page, r.rect)) free.add(r);
        for (Engine.Block b : Engine.groupBlocks(free)) {
            RectF r = b.rect;
            if (x >= r.left - 1.5f && x <= r.right + 1.5f && y >= r.top - 1.5f && y <= r.bottom + 1.5f) {
                // pastikan klik betul-betul dalam salah satu baris (bukan celah antara baris pelik)
                for (TextRun t : b.runs) {
                    if (x >= t.rect.left - 1.5f && x <= t.rect.right + 1.5f && y >= t.rect.top - 1.5f && y <= t.rect.bottom + 1.5f) return b;
                }
            }
        }
        return null;
    }

    /** Objek vektor di bawah titik: kumpulan terkecil dahulu, jika tiada laluan terkecil. */
    private RectF objectAt(int page, float x, float y) {
        Engine.ObjectInfo oi = objs.get(page);
        if (oi == null && eng != null) { oi = eng.analyzeObjects(page); objs.put(page, oi); }
        if (oi == null) return null;
        float tol = Math.max(1.5f, 3f / v.pxPerPt());
        RectF best = null;
        float bestA = Float.MAX_VALUE;
        for (RectF r : oi.groups) {
            if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) {
                float a = r.width() * r.height();
                if (a < bestA) { bestA = a; best = r; }
            }
        }
        if (best != null) return best;
        for (RectF r : oi.paths) {
            if (Math.min(r.width(), r.height()) < 3.5f) continue; // garis tidak dipilih dengan klik (guna kotak kawasan)
            if (x >= r.left - tol && x <= r.right + tol && y >= r.top - tol && y <= r.bottom + tol) {
                float a = Math.max(r.width(), 1f) * Math.max(r.height(), 1f);
                if (a < bestA) { bestA = a; best = r; }
            }
        }
        if (best != null) {
            for (Item it : m.items) if (it instanceof ImageItem && it.page == page && ((ImageItem) it).cover != null && overlaps(((ImageItem) it).cover, best)) return null;
        }
        return best;
    }

    /** Ambil kawasan halaman sebagai imej yang boleh dialih/diubah saiz (kandungan asal ditutup). */
    private ImageItem captureRegion(int page, RectF r0) { return captureRegion(page, r0, true); }

    private ImageItem captureRegion(int page, RectF r0, boolean checkpoint) {
        float[] sz = v.pageSizePt(page);
        RectF r = new RectF(Math.max(0, r0.left), Math.max(0, r0.top), Math.min(sz[0], r0.right), Math.min(sz[1], r0.bottom));
        if (r.width() < 2f || r.height() < 2f) return null;
        float scale = (float) Math.min(4.0, Math.sqrt(6_000_000.0 / (r.width() * r.height())));
        scale = Math.max(1f, scale);
        BufferedImage img = v.renderRegion(page, r.left, r.top, r.right, r.bottom, scale);
        if (img == null) return null;
        int bg = ColorSampler.background(img, new RectF(0, 0, img.getWidth() / scale, img.getHeight() / scale), scale);
        if (checkpoint) m.checkpoint();
        ImageItem it = new ImageItem(page, new RectF(r), img, new RectF(r), bg, false);
        m.items.add(it);
        return it;
    }

    private TextRun runAt(int page, float x, float y) {
        PageInfo pi = info(page);
        if (pi == null) return null;
        for (TextRun r : pi.runs) {
            if (x >= r.rect.left - 1 && x <= r.rect.right + 1 && y >= r.rect.top - 1 && y <= r.rect.bottom + 1) {
                for (Item it : m.items) {
                    if (it instanceof TextItem && ((TextItem) it).cover != null && it.page == page && overlaps(((TextItem) it).cover, r.rect)) return null;
                }
                return r;
            }
        }
        return null;
    }

    private static boolean overlaps(RectF a, RectF b) {
        float ix = Math.min(a.right, b.right) - Math.max(a.left, b.left), iy = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        return ix > 0 && iy > 0 && ix * iy > 0.4f * Math.min(a.width() * a.height(), b.width() * b.height());
    }

    private RectF imageAt(int page, float x, float y) {
        PageInfo pi = info(page);
        if (pi == null) return null;
        for (int i = pi.images.size() - 1; i >= 0; i--) {
            RectF r = pi.images.get(i);
            if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) {
                for (Item it : m.items) if (it instanceof ImageItem && it.page == page && ((ImageItem) it).cover != null && overlaps(((ImageItem) it).cover, r)) return null;
                return r;
            }
        }
        return null;
    }

    private void onPress(MouseEvent e) {
        if (!enabled || !v.hasDoc()) return;
        if (e.isPopupTrigger()) { showPopup(e); return; }
        if (!SwingUtilities.isLeftMouseButton(e)) return;
        commitEdit();
        v.requestFocusInWindow();
        int page = v.pageAt(e.getX(), e.getY());
        if (page < 0) { selected = null; v.repaint(); return; }
        float[] p = pt(e, page);
        dragPage = page;
        dragStart = new PointF(p[0], p[1]);
        dragLast = new PointF(p[0], p[1]);
        dragMoving = dragResizing = dragCheckpointed = false;
        creating = null;
        switch (tool) {
            case SELECT: pressSelect(e, page, p[0], p[1]); break;
            case TEXT: {
                Item h = hit(page, p[0], p[1]);
                if (h instanceof TextItem) { selected = h; startEdit((TextItem) h, false); break; }
                m.checkpoint();
                TextItem t = new TextItem(page, p[0], p[1] - fontSize * 0.5f, "", fontSize, color, bold, italic, family, null, 0);
                m.items.add(t);
                selected = t;
                startEdit(t, true);
                break;
            }
            case PEN: {
                m.checkpoint();
                dragCheckpointed = true;
                List<PointF> l = new ArrayList<>();
                l.add(new PointF(p[0], p[1]));
                InkItem k = new InkItem(page, l, color, strokeWidth);
                m.items.add(k);
                creating = k;
                break;
            }
            case HIGHLIGHT: case RECT: case ELLIPSE: case LINE: case ARROW: case WHITEOUT: {
                m.checkpoint();
                dragCheckpointed = true;
                ShapeItem s;
                switch (tool) {
                    case HIGHLIGHT: s = new ShapeItem(page, ShapeKind.RECT, new PointF(p[0], p[1]), new PointF(p[0], p[1]), 0, 0, 0x66FFEB3B); break;
                    case WHITEOUT: s = new ShapeItem(page, ShapeKind.RECT, new PointF(p[0], p[1]), new PointF(p[0], p[1]), 0, 0, Geom.WHITE); break;
                    case RECT: s = new ShapeItem(page, ShapeKind.RECT, new PointF(p[0], p[1]), new PointF(p[0], p[1]), color, strokeWidth, 0); break;
                    case ELLIPSE: s = new ShapeItem(page, ShapeKind.ELLIPSE, new PointF(p[0], p[1]), new PointF(p[0], p[1]), color, strokeWidth, 0); break;
                    case LINE: s = new ShapeItem(page, ShapeKind.LINE, new PointF(p[0], p[1]), new PointF(p[0], p[1]), color, strokeWidth, 0); break;
                    default: s = new ShapeItem(page, ShapeKind.ARROW, new PointF(p[0], p[1]), new PointF(p[0], p[1]), color, strokeWidth, 0); break;
                }
                m.items.add(s);
                creating = s;
                break;
            }
            case IMAGE: insertImage(page, p[0], p[1]); break;
            case TABLE: insertTable(page, p[0], p[1]); break;
        }
        v.repaint();
    }

    private TextItem textFromBlock(int page, Engine.Block b) {
        TextRun f = b.first();
        BufferedImage bmp = bitmap(page);
        int bg = bmp == null ? Geom.WHITE : ColorSampler.background(bmp, b.rect, PAGE_PX);
        int fg = bmp == null ? Geom.BLACK : ColorSampler.text(bmp, b.rect, PAGE_PX, bg);
        RectF cover = new RectF(b.rect.left - 0.8f, b.rect.top - 0.8f, b.rect.right + 0.8f, b.rect.bottom + 0.8f);
        TextItem t = new TextItem(page, b.rect.left, f.rect.top, b.text(), f.size, fg, f.bold, f.italic, f.family, cover, bg);
        t.leading = b.leading();
        t.markOriginal();
        return t;
    }

    private boolean inMarquee(int page, float x, float y) {
        return marquee != null && marqueePage == page && x >= marquee.left && x <= marquee.right && y >= marquee.top && y <= marquee.bottom;
    }

    private void pressSelect(MouseEvent e, int page, float x, float y) {
        if (advanced && marquee != null && !marqueeDrawing) {
            if (inMarquee(page, x, y)) { marqueeArmed = true; return; } // seret = kumpulkan dan alih
            marquee = null;
        }
        int hd = handleAt(selected, page, e);
        if (hd >= 0) { dragResizing = true; dragHandle = hd; return; }
        Item h = hit(page, x, y);
        if (h != null) { selected = h; dragMoving = true; fire(); return; }
        if (advanced) {
            Engine.Block blk = blockAt(page, x, y);
            if (blk != null) {
                m.checkpoint();
                TextItem t = textFromBlock(page, blk);
                m.items.add(t);
                selected = t;
                dragMoving = true;
                status("Double-click or press Enter to edit the text. Drag to move, corner handles resize.");
                fire();
                return;
            }
        } else {
            TextRun r = runAt(page, x, y);
            if (r != null) {
                BufferedImage bmp = bitmap(page);
                int bg = bmp == null ? Geom.WHITE : ColorSampler.background(bmp, r.rect, PAGE_PX);
                int fg = bmp == null ? Geom.BLACK : ColorSampler.text(bmp, r.rect, PAGE_PX, bg);
                m.checkpoint();
                RectF cover = new RectF(r.rect.left - 0.8f, r.rect.top - 0.8f, r.rect.right + 0.8f, r.rect.bottom + 0.8f);
                TextItem t = new TextItem(page, r.rect.left, r.rect.top, r.text, r.size, fg, r.bold, r.italic, r.family, cover, bg);
                t.markOriginal();
                m.items.add(t);
                selected = t;
                startEdit(t, false, true);
                return;
            }
        }
        RectF ir = imageAt(page, x, y);
        if (ir != null) {
            ImageItem im = captureRegion(page, ir);
            if (im != null) {
                im.photo = true;
                selected = im;
                dragMoving = true;
                fire();
                return;
            }
        }
        if (advanced) {
            RectF or = objectAt(page, x, y);
            if (or != null) {
                ImageItem im = captureRegion(page, or);
                if (im != null) {
                    selected = im;
                    dragMoving = true;
                    status("Moved as an image: vector lines and text in this area become a picture once moved.");
                    fire();
                    return;
                }
            }
            selected = null;
            marqueePage = page;
            marqueeDrawing = true;
            marquee = new RectF(x, y, x, y);
            fire();
            return;
        }
        selected = null;
        fire();
    }

    private void onDrag(MouseEvent e) {
        if (!enabled || dragPage < 0 || dragStart == null) return;
        float[] p = pt(e, dragPage);
        float dx = p[0] - dragLast.x, dy = p[1] - dragLast.y;
        if (marqueeArmed && marquee != null) {
            if (Math.abs(p[0] - dragStart.x) > 1.5f || Math.abs(p[1] - dragStart.y) > 1.5f) {
                ImageItem g = captureRegion(marqueePage, groupRect(), true);
                marquee = null;
                marqueeArmed = false;
                if (g != null) {
                    g.isGroup = true;
                    selected = g;
                    dragMoving = true;
                    dragCheckpointed = true; // checkpoint sudah dibuat semasa mengumpul
                    selected.move(p[0] - dragStart.x, p[1] - dragStart.y);
                }
            }
        } else if (marqueeDrawing && marquee != null) {
            marquee.right = p[0];
            marquee.bottom = p[1];
        } else if (creating instanceof InkItem) {
            ((InkItem) creating).pts.add(new PointF(p[0], p[1]));
        } else if (creating instanceof ShapeItem) {
            ShapeItem s = (ShapeItem) creating;
            float ex = p[0], ey = p[1];
            if (e.isShiftDown()) {
                if (s.kind == ShapeKind.RECT || s.kind == ShapeKind.ELLIPSE) {
                    float d = Math.max(Math.abs(ex - s.p1.x), Math.abs(ey - s.p1.y));
                    ex = s.p1.x + Math.signum(ex - s.p1.x) * d;
                    ey = s.p1.y + Math.signum(ey - s.p1.y) * d;
                } else if (Math.abs(ex - s.p1.x) > Math.abs(ey - s.p1.y)) ey = s.p1.y; else ex = s.p1.x;
            }
            s.p2.x = ex;
            s.p2.y = ey;
        } else if (selected != null && tool == Tool.SELECT && (dragMoving || dragResizing)) {
            if (!dragCheckpointed && (Math.abs(p[0] - dragStart.x) > 1.5f || Math.abs(p[1] - dragStart.y) > 1.5f)) {
                // checkpoint dilakukan sebelum perubahan pertama: kembalikan dulu, simpan, lalu terapkan semula
                // checkpoint menyimpan keadaan semasa (belum digerakkan sepenuhnya)
                Item s = selected;
                m.checkpoint();
                dragCheckpointed = true;
                selected = s;
            }
            if (dragCheckpointed) {
                if (dragMoving) {
                    selected.move(dx, dy);
                } else {
                    RectF b = selected.bounds();
                    float l = b.left, t = b.top, r = b.right, bt = b.bottom;
                    int hd = dragHandle;
                    if (hd == 0 || hd == 3 || hd == 5) l = Math.min(r - 4f, l + dx);
                    if (hd == 2 || hd == 4 || hd == 7) r = Math.max(l + 4f, r + dx);
                    if (hd == 0 || hd == 1 || hd == 2) t = Math.min(bt - 4f, t + dy);
                    if (hd == 5 || hd == 6 || hd == 7) bt = Math.max(t + 4f, bt + dy);
                    boolean corner = hd == 0 || hd == 2 || hd == 5 || hd == 7;
                    if (corner && (e.isShiftDown() || selected instanceof TextItem) && b.width() > 0.01f && b.height() > 0.01f) {
                        float k = b.width() / b.height();
                        float nh = (r - l) / k;
                        if (hd == 0 || hd == 2) t = bt - nh; else bt = t + nh;
                    }
                    selected.setBounds(new RectF(l, t, r, bt));
                }
            }
        }
        dragLast = new PointF(p[0], p[1]);
        v.repaint();
    }

    private RectF groupRect() {
        RectF q = new RectF(marquee);
        q.sort();
        return q;
    }

    private void onRelease(MouseEvent e) {
        if (!enabled) return;
        if (e.isPopupTrigger()) { showPopup(e); return; }
        if (!SwingUtilities.isLeftMouseButton(e)) return;
        if (marqueeArmed) {
            marqueeArmed = false; // hanya klik di dalam kotak: kekalkan pilihan
        } else if (marqueeDrawing && marquee != null) {
            marqueeDrawing = false;
            marquee.sort();
            if (marquee.width() >= 6f && marquee.height() >= 6f) {
                status("Right-click inside the box for Group / Ungroup. Drag inside the box to move everything as one.");
            } else {
                marquee = null;
            }
        } else if (creating instanceof ShapeItem) {
            ShapeItem s = (ShapeItem) creating;
            RectF b = s.bounds();
            boolean tiny = b.width() < 2f && b.height() < 2f;
            if (tiny) { m.items.remove(s); m.undo(); }
            else selected = s;
        } else if (creating instanceof InkItem) {
            selected = null;
        }
        creating = null;
        dragStart = null;
        dragMoving = dragResizing = false;
        dragHandle = -1;
        fire();
        v.repaint();
    }

    // ------------------------------------------------------------ Group / Ungroup (klik kanan)

    private void showPopup(MouseEvent e) {
        if (!advanced || tool != Tool.SELECT) return;
        int page = v.pageAt(e.getX(), e.getY());
        if (page < 0) return;
        float[] p = pt(e, page);
        JPopupMenu menu = new JPopupMenu();
        if (marquee != null && !marqueeDrawing && inMarquee(page, p[0], p[1])) {
            final RectF r = groupRect();
            final int pg = marqueePage;
            JMenuItem g = new JMenuItem("Group (move / resize everything in the box as one)");
            g.addActionListener(a -> {
                ImageItem im = captureRegion(pg, r, true);
                marquee = null;
                if (im != null) { im.isGroup = true; selected = im; status("Grouped. Drag to move, handles to resize. Right-click > Ungroup to split again."); }
                fire(); v.repaint();
            });
            JMenuItem u = new JMenuItem("Ungroup (make each text block / picture / symbol separate)");
            u.addActionListener(a -> { int n = ungroupRegion(pg, r); marquee = null; selected = null; status(n == 0 ? "Nothing to separate here (only lines)." : n + " items are now separate: click each one to edit or move it."); fire(); v.repaint(); });
            menu.add(g);
            menu.add(u);
        } else {
            Item h = hit(page, p[0], p[1]);
            if (h != null) { selected = h; fire(); v.repaint(); }
            if (selected instanceof ImageItem && ((ImageItem) selected).isGroup) {
                final ImageItem gi = (ImageItem) selected;
                JMenuItem u = new JMenuItem("Ungroup");
                u.setEnabled(gi.untouched());
                if (!gi.untouched()) u.setToolTipText("Already moved or resized as one picture. Use Undo first.");
                u.addActionListener(a -> {
                    m.checkpoint();
                    RectF src = new RectF(gi.cover);
                    m.items.remove(gi);
                    int n = ungroupRegion(gi.page, src, false);
                    selected = null;
                    status(n == 0 ? "Group removed (nothing separate inside, only lines)." : n + " items are now separate.");
                    fire(); v.repaint();
                });
                menu.add(u);
                if (!gi.untouched()) {
                    JMenuItem info = new JMenuItem("Moved groups cannot be split. Use Undo to ungroup.");
                    info.setEnabled(false);
                    menu.add(info);
                }
            }
            if (selected != null) {
                JMenuItem del = new JMenuItem("Delete");
                del.addActionListener(a -> deleteSelected());
                menu.add(del);
            }
        }
        if (menu.getComponentCount() > 0) menu.show(v, e.getX(), e.getY());
    }

    private int ungroupRegion(int page, RectF r) { return ungroupRegion(page, r, true); }

    /** Pecahkan kawasan kepada item berasingan: blok teks, gambar dan simbol (kumpulan vektor). Garis kekal pada halaman. */
    private int ungroupRegion(int page, RectF r, boolean checkpoint) {
        PageInfo pi = info(page);
        if (pi == null) return 0;
        Engine.ObjectInfo oi = objs.get(page);
        if (oi == null && eng != null) { oi = eng.analyzeObjects(page); objs.put(page, oi); }
        if (checkpoint) m.checkpoint();
        int n = 0;
        List<TextRun> free = new ArrayList<>();
        for (TextRun t : pi.runs) if (!covered(page, t.rect) && inside(r, t.rect)) free.add(t);
        for (Engine.Block b : Engine.groupBlocks(free)) { m.items.add(textFromBlock(page, b)); n++; }
        for (RectF ir : pi.images) {
            if (!inside(r, ir)) continue;
            boolean done = false;
            for (Item it : m.items) if (it instanceof ImageItem && it.page == page && ((ImageItem) it).cover != null && overlaps(((ImageItem) it).cover, ir)) done = true;
            if (done) continue;
            ImageItem im = captureRegion(page, ir, false);
            if (im != null) { im.photo = true; n++; }
        }
        if (oi != null) {
            for (RectF g : oi.groups) {
                if (!inside(r, g)) continue;
                boolean done = false;
                for (Item it : m.items) if (it instanceof ImageItem && it.page == page && ((ImageItem) it).cover != null && overlaps(((ImageItem) it).cover, g)) done = true;
                if (done) continue;
                if (captureRegion(page, g, false) != null) n++;
            }
        }
        if (n == 0 && checkpoint) m.dropLastCheckpoint();
        return n;
    }

    /** Pusat 'inner' berada di dalam 'outer' dan sekurang-kurangnya separuh luasnya bertindih. */
    private static boolean inside(RectF outer, RectF inner) {
        float ix = Math.min(outer.right, inner.right) - Math.max(outer.left, inner.left);
        float iy = Math.min(outer.bottom, inner.bottom) - Math.max(outer.top, inner.top);
        if (ix <= 0 || iy <= 0) return false;
        float a = Math.max(inner.width(), 0.5f) * Math.max(inner.height(), 0.5f);
        return ix * iy >= 0.6f * a;
    }

    private void onDouble(MouseEvent e) {
        if (!enabled || tool != Tool.SELECT) return;
        int page = v.pageAt(e.getX(), e.getY());
        if (page < 0) return;
        float[] p = pt(e, page);
        Item h = hit(page, p[0], p[1]);
        if (h instanceof TextItem) startEdit((TextItem) h, false);
        else if (h instanceof TableItem) editCell((TableItem) h, p[0], p[1]);
        else if (h instanceof ImageItem) replaceImage((ImageItem) h);
    }

    // ------------------------------------------------------------ Suntingan teks sebaris

    private void startEdit(TextItem t, boolean isNew) { startEdit(t, isNew, isNew); }

    private void startEdit(TextItem t, boolean isNew, boolean fresh) {
        commitEdit();
        editing = t;
        editNew = isNew;
        editFresh = fresh;
        editOrig = t.text;
        float px = v.pxPerPt();
        area.setFont(Fonts.font(t.family, t.bold, t.italic, t.size * px));
        area.setForeground(new Color(t.color));
        Color bg = t.cover != null ? new Color(t.coverColor) : Color.WHITE;
        area.setBackground(bg);
        area.setCaretColor(new Color(t.color));
        area.setText(t.text);
        positionArea(t);
        area.setVisible(true);
        area.requestFocusInWindow();
        area.selectAll();
        v.repaint();
    }

    private void positionArea(TextItem t) {
        Point p = v.toPx(t.page, t.x, t.y);
        FontMetrics fm = area.getFontMetrics(area.getFont());
        int lines = Math.max(1, area.getText().split("\n", -1).length);
        int w = 20;
        for (String l : area.getText().split("\n", -1)) w = Math.max(w, fm.stringWidth(l) + 12);
        w = Math.max(w, (int) (t.size * v.pxPerPt() * 3));
        int h = (int) Math.ceil(lines * t.lineHeight() * v.pxPerPt()) + 2;
        area.setBounds(p.x - 1, p.y - 1, w, h);
    }

    /** Dipanggil apabila zoom/susun atur berubah. */
    public void relayout() { if (editing != null) { positionArea(editing); } }

    public void commitEdit() {
        if (editing == null) return;
        TextItem t = editing;
        editing = null;
        String txt = area.getText();
        area.setVisible(false);
        boolean changed = !txt.equals(editOrig);
        if (editNew) {
            if (txt.trim().isEmpty()) { m.items.remove(t); m.dropLastCheckpoint(); }
            else t.text = txt;
        } else if (editFresh) {
            if (!changed) { m.items.remove(t); m.dropLastCheckpoint(); if (selected == t) selected = null; }
            else t.text = txt;
        } else if (changed) {
            t.text = editOrig;
            m.checkpoint();
            t.text = txt;
        }
        editNew = editFresh = false;
        v.requestFocusInWindow();
        fire();
        v.repaint();
    }


    // ------------------------------------------------------------ Sisip

    private void insertImage(int page, float x, float y) {
        JFileChooser fc = new JFileChooser(Prefs.lastDir());
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Images (png, jpg, gif, bmp)", "png", "jpg", "jpeg", "gif", "bmp"));
        if (fc.showOpenDialog(v) != JFileChooser.APPROVE_OPTION) return;
        Prefs.setLastDir(fc.getSelectedFile());
        try {
            BufferedImage img = javax.imageio.ImageIO.read(fc.getSelectedFile());
            if (img == null) throw new java.io.IOException("Unsupported image");
            float w = Math.min(200f, img.getWidth() * 0.75f), h = w * img.getHeight() / img.getWidth();
            float[] sz = v.pageSizePt(page);
            float l = Math.max(0, Math.min(sz[0] - w, x)), t = Math.max(0, Math.min(sz[1] - h, y));
            m.checkpoint();
            ImageItem it = new ImageItem(page, new RectF(l, t, l + w, t + h), img, null, 0, !img.getColorModel().hasAlpha());
            m.items.add(it);
            selected = it;
            tool = Tool.SELECT;
            fire();
            v.repaint();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(v, "Could not open the image.\n" + ex.getMessage(), "Insert image", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void replaceImage(ImageItem it) {
        JFileChooser fc = new JFileChooser(Prefs.lastDir());
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Images (png, jpg, gif, bmp)", "png", "jpg", "jpeg", "gif", "bmp"));
        if (fc.showOpenDialog(v) != JFileChooser.APPROVE_OPTION) return;
        try {
            BufferedImage img = javax.imageio.ImageIO.read(fc.getSelectedFile());
            if (img == null) throw new java.io.IOException("Unsupported image");
            m.checkpoint();
            it.image = img;
            it.replaced = true;
            it.photo = !img.getColorModel().hasAlpha();
            fire();
            v.repaint();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(v, "Could not open the image.\n" + ex.getMessage(), "Replace image", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void insertTable(int page, float x, float y) {
        JSpinner rows = new JSpinner(new SpinnerNumberModel(3, 1, 30, 1)), cols = new JSpinner(new SpinnerNumberModel(3, 1, 12, 1));
        JPanel pn = new JPanel(new GridLayout(2, 2, 6, 6));
        pn.add(new JLabel("Rows")); pn.add(rows); pn.add(new JLabel("Columns")); pn.add(cols);
        if (JOptionPane.showConfirmDialog(v, pn, "Insert table", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        int r = (Integer) rows.getValue(), c = (Integer) cols.getValue();
        float[] sz = v.pageSizePt(page);
        float w = Math.min(sz[0] - 20, c * 80f), h = r * 24f;
        float l = Math.max(0, Math.min(sz[0] - w, x)), t = Math.max(0, Math.min(sz[1] - h, y));
        String[][] cells = new String[r][c];
        for (String[] row : cells) Arrays.fill(row, "");
        m.checkpoint();
        TableItem tb = new TableItem(page, new RectF(l, t, l + w, t + h), r, c, cells, 11f, Geom.BLACK, Geom.BLACK, 0);
        m.items.add(tb);
        selected = tb;
        tool = Tool.SELECT;
        fire();
        v.repaint();
    }

    private void editCell(TableItem t, float x, float y) {
        int c = Math.max(0, Math.min(t.cols - 1, (int) ((x - t.rect.left) / (t.rect.width() / t.cols))));
        int r = Math.max(0, Math.min(t.rows - 1, (int) ((y - t.rect.top) / (t.rect.height() / t.rows))));
        String val = (String) JOptionPane.showInputDialog(v, "Cell (row " + (r + 1) + ", column " + (c + 1) + ")", "Edit cell", JOptionPane.PLAIN_MESSAGE, null, null, t.cells[r][c]);
        if (val == null) return;
        m.checkpoint();
        t.cells[r][c] = val;
        fire();
        v.repaint();
    }

    public void deleteSelected() {
        if (!enabled || selected == null) return;
        commitEdit();
        m.checkpoint();
        if (selected instanceof ImageItem && ((ImageItem) selected).cover != null) ((ImageItem) selected).hidden = true;
        else if (selected instanceof TextItem && ((TextItem) selected).cover != null) ((TextItem) selected).text = "";
        else m.items.remove(selected);
        selected = null;
        fire();
        v.repaint();
    }

    public boolean hasSelection() { return selected != null; }

    public Item selection() { return selected; }

    /** Tukar gaya item teks yang dipilih (atau gaya lalai alat). */
    public void applyStyle() {
        if (selected instanceof TextItem) {
            commitEdit();
            m.checkpoint();
            TextItem t = (TextItem) selected;
            t.color = color; t.size = fontSize; t.bold = bold; t.italic = italic; t.family = family;
        } else if (selected instanceof ShapeItem && ((ShapeItem) selected).width > 0) {
            m.checkpoint();
            ShapeItem s = (ShapeItem) selected;
            s.color = color; s.width = strokeWidth;
        } else if (selected instanceof InkItem) {
            m.checkpoint();
            ((InkItem) selected).color = color; ((InkItem) selected).width = strokeWidth;
        } else return;
        fire();
        v.repaint();
    }

    // ------------------------------------------------------------ Lukis

    private void paint(Graphics2D g) {
        float px = v.pxPerPt();
        for (Item it : m.items) {
            if (it.page < 0 || it.page >= v.pageCount()) continue;
            if (it instanceof ImageItem && ((ImageItem) it).untouched()) continue;
            if (it instanceof TextItem && ((TextItem) it).untouched() && it != editing) continue;
            Rectangle pr = v.pageRect(it.page);
            Shape oldClip = g.getClip();
            g.clip(pr);
            g.translate(pr.x, pr.y);
            draw(g, it, px);
            g.translate(-pr.x, -pr.y);
            g.setClip(oldClip);
        }
        if (enabled && selected != null && selected.page < v.pageCount()) {
            RectF b = selected.bounds();
            Point a = v.toPx(selected.page, b.left, b.top), z = v.toPx(selected.page, b.right, b.bottom);
            g.setColor(new Color(0x1565C0));
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 3f}, 0f));
            g.drawRect(a.x - 2, a.y - 2, z.x - a.x + 4, z.y - a.y + 4);
            if (!(selected instanceof InkItem)) {
                float[] xs = {b.left, b.centerX(), b.right}, ys = {b.top, b.centerY(), b.bottom};
                int[][] map = {{0, 0}, {1, 0}, {2, 0}, {0, 1}, {2, 1}, {0, 2}, {1, 2}, {2, 2}};
                g.setStroke(new BasicStroke(1f));
                for (int i = 0; i < 8; i++) {
                    if (!advanced && (i != 7 || selected instanceof TextItem)) continue;
                    if (selected instanceof TextItem && (i == 1 || i == 3 || i == 4 || i == 6)) continue;
                    Point hp = v.toPx(selected.page, xs[map[i][0]], ys[map[i][1]]);
                    g.setColor(Color.WHITE);
                    g.fillRect(hp.x - 4, hp.y - 4, 9, 9);
                    g.setColor(new Color(0x1565C0));
                    g.drawRect(hp.x - 4, hp.y - 4, 9, 9);
                }
            }
        }
        if (marquee != null && marqueePage >= 0 && marqueePage < v.pageCount()) {
            RectF q = new RectF(marquee);
            q.sort();
            Point a = v.toPx(marqueePage, q.left, q.top), z = v.toPx(marqueePage, q.right, q.bottom);
            g.setColor(new Color(0x331565C0, true));
            g.fillRect(a.x, a.y, z.x - a.x, z.y - a.y);
            g.setColor(new Color(0x1565C0));
            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 3f}, 0f));
            g.drawRect(a.x, a.y, z.x - a.x, z.y - a.y);
        }
    }

    private static Color argb(int c) { return new Color(c, true); }

    private void draw(Graphics2D g, Item it, float px) {
        if (it instanceof TextItem) {
            TextItem t = (TextItem) it;
            if (t.cover != null) {
                g.setColor(argb(t.coverColor | 0xFF000000));
                g.fill(new java.awt.geom.Rectangle2D.Float(t.cover.left * px, t.cover.top * px, t.cover.width() * px, t.cover.height() * px));
            }
            if (t == editing) return;
            g.setFont(Fonts.font(t.family, t.bold, t.italic, t.size * px));
            g.setColor(argb(t.color | 0xFF000000));
            String[] ls = t.lines();
            for (int i = 0; i < ls.length; i++) g.drawString(ls[i], t.x * px, t.baseline(i) * px);
        } else if (it instanceof ImageItem) {
            ImageItem im = (ImageItem) it;
            if (im.cover != null) {
                g.setColor(argb(im.coverColor | 0xFF000000));
                g.fill(new java.awt.geom.Rectangle2D.Float(im.cover.left * px, im.cover.top * px, im.cover.width() * px, im.cover.height() * px));
            }
            if (!im.hidden) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(im.image, Math.round(im.rect.left * px), Math.round(im.rect.top * px), Math.round(im.rect.width() * px), Math.round(im.rect.height() * px), null);
            }
        } else if (it instanceof ShapeItem) {
            ShapeItem s = (ShapeItem) it;
            RectF b = s.bounds();
            Shape sh;
            if (s.kind == ShapeKind.RECT) sh = new java.awt.geom.Rectangle2D.Float(b.left * px, b.top * px, b.width() * px, b.height() * px);
            else if (s.kind == ShapeKind.ELLIPSE) sh = new Ellipse2D.Float(b.left * px, b.top * px, b.width() * px, b.height() * px);
            else sh = new Line2D.Float(s.p1.x * px, s.p1.y * px, s.p2.x * px, s.p2.y * px);
            if (s.fill != 0 && (s.kind == ShapeKind.RECT || s.kind == ShapeKind.ELLIPSE)) { g.setColor(argb(s.fill)); g.fill(sh); }
            if (s.color != 0 && s.width > 0) {
                g.setColor(argb(s.color)); g.setStroke(new BasicStroke(s.width * px, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(sh);
                if (s.kind == ShapeKind.ARROW) {
                    PointF[] h = s.headPoints();
                    Path2D.Float pth = new Path2D.Float();
                    pth.moveTo(h[0].x * px, h[0].y * px); pth.lineTo(s.p2.x * px, s.p2.y * px); pth.lineTo(h[1].x * px, h[1].y * px);
                    g.draw(pth);
                }
            }
        } else if (it instanceof InkItem) {
            InkItem k = (InkItem) it;
            g.setColor(argb(k.color)); g.setStroke(new BasicStroke(k.width * px, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            if (k.pts.size() == 1) {
                PointF p = k.pts.get(0);
                g.draw(new Line2D.Float(p.x * px, p.y * px, p.x * px + 0.01f, p.y * px));
            } else {
                Path2D.Float pth = new Path2D.Float();
                for (int i = 0; i < k.pts.size(); i++) {
                    PointF p = k.pts.get(i);
                    if (i == 0) pth.moveTo(p.x * px, p.y * px); else pth.lineTo(p.x * px, p.y * px);
                }
                g.draw(pth);
            }
        } else if (it instanceof TableItem) {
            TableItem t = (TableItem) it;
            float cw = t.rect.width() / t.cols, ch = t.rect.height() / t.rows;
            g.setColor(argb(t.lineColor | 0xFF000000));
            g.setStroke(new BasicStroke(Math.max(1f, 0.8f * px)));
            for (int r = 0; r <= t.rows; r++) g.draw(new Line2D.Float(t.rect.left * px, (t.rect.top + r * ch) * px, t.rect.right * px, (t.rect.top + r * ch) * px));
            for (int c = 0; c <= t.cols; c++) g.draw(new Line2D.Float((t.rect.left + c * cw) * px, t.rect.top * px, (t.rect.left + c * cw) * px, t.rect.bottom * px));
            g.setFont(Fonts.font(t.family, false, false, t.size * px));
            g.setColor(argb(t.textColor | 0xFF000000));
            for (int r = 0; r < t.rows; r++) for (int c = 0; c < t.cols; c++) {
                String s = t.cells[r][c];
                if (s == null || s.isEmpty()) continue;
                g.drawString(s, (t.rect.left + c * cw + 3) * px, (t.rect.top + r * ch + ch / 2 + t.size * 0.35f) * px);
            }
        }
    }
}
