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
    public Runnable onChange;
    public java.util.function.Consumer<String> onStatus;

    private Item selected;
    private int dragPage = -1;
    private PointF dragStart, dragLast;
    private boolean dragMoving, dragResizing, dragCheckpointed;
    private Item creating;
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
        bitmaps.clear();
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

    public void setTool(Tool t) { commitEdit(); tool = t; creating = null; v.repaint(); }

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

    private boolean onHandle(Item it, int page, MouseEvent e) {
        if (it == null || it instanceof TextItem || it instanceof InkItem) return false;
        RectF b = it.bounds();
        Point p = v.toPx(page, b.right, b.bottom);
        return Math.abs(e.getX() - p.x) <= 8 && Math.abs(e.getY() - p.y) <= 8;
    }

    private void onMove(MouseEvent e) {
        if (!enabled) return;
        int page = v.pageAt(e.getX(), e.getY());
        Cursor c = Cursor.getDefaultCursor();
        if (page >= 0 && tool == Tool.SELECT) {
            float[] p = pt(e, page);
            if (onHandle(selected, page, e)) c = Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR);
            else if (hit(page, p[0], p[1]) != null) c = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR);
            else if (runAt(page, p[0], p[1]) != null || imageAt(page, p[0], p[1]) != null) c = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
        } else if (page >= 0) c = Cursor.getPredefinedCursor(tool == Tool.TEXT ? Cursor.TEXT_CURSOR : Cursor.CROSSHAIR_CURSOR);
        v.setCursor(c);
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
        if (!enabled || !SwingUtilities.isLeftMouseButton(e) || !v.hasDoc()) return;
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

    private void pressSelect(MouseEvent e, int page, float x, float y) {
        if (onHandle(selected, page, e)) { dragResizing = true; return; }
        Item h = hit(page, x, y);
        if (h != null) { selected = h; dragMoving = true; fire(); return; }
        TextRun r = runAt(page, x, y);
        if (r != null) {
            BufferedImage bmp = bitmap(page);
            int bg = bmp == null ? Geom.WHITE : ColorSampler.background(bmp, r.rect, PAGE_PX);
            int fg = bmp == null ? Geom.BLACK : ColorSampler.text(bmp, r.rect, PAGE_PX, bg);
            m.checkpoint();
            RectF cover = new RectF(r.rect.left - 0.8f, r.rect.top - 0.8f, r.rect.right + 0.8f, r.rect.bottom + 0.8f);
            TextItem t = new TextItem(page, r.rect.left, r.rect.top, r.text, r.size, fg, r.bold, r.italic, r.family, cover, bg);
            // letakkan teks supaya garis dasar sama dengan teks asal
            t.y = r.rect.bottom - r.size * 0.95f - (r.rect.height() - r.size * 1.2f) * 0.0f - (r.size * 0.25f);
            t.y = r.rect.top + (r.rect.height() - t.lineHeight()) / 2f;
            m.items.add(t);
            selected = t;
            startEdit(t, false, true);
            return;
        }
        RectF ir = imageAt(page, x, y);
        if (ir != null) {
            BufferedImage bmp = bitmap(page);
            BufferedImage crop = null;
            int bg = Geom.WHITE;
            if (bmp != null) {
                int l = Math.max(0, (int) (ir.left * PAGE_PX)), t = Math.max(0, (int) (ir.top * PAGE_PX));
                int w = Math.max(1, Math.min(bmp.getWidth() - l, (int) (ir.width() * PAGE_PX))), hh = Math.max(1, Math.min(bmp.getHeight() - t, (int) (ir.height() * PAGE_PX)));
                crop = new BufferedImage(w, hh, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = crop.createGraphics();
                g.drawImage(bmp.getSubimage(l, t, w, hh), 0, 0, null);
                g.dispose();
                bg = ColorSampler.background(bmp, ir, PAGE_PX);
            }
            if (crop == null) { selected = null; return; }
            m.checkpoint();
            ImageItem im = new ImageItem(page, new RectF(ir), crop, new RectF(ir), bg, true);
            m.items.add(im);
            selected = im;
            dragMoving = true;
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
        if (creating instanceof InkItem) {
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
                    float nr = Math.max(b.left + 4f, b.right + dx), nb = Math.max(b.top + 4f, b.bottom + dy);
                    if (e.isShiftDown() && b.height() > 0.01f) nb = b.top + (nr - b.left) * b.height() / b.width();
                    selected.setBounds(new RectF(b.left, b.top, nr, nb));
                }
            }
        }
        dragLast = new PointF(p[0], p[1]);
        v.repaint();
    }

    private void onRelease(MouseEvent e) {
        if (!enabled) return;
        if (creating instanceof ShapeItem) {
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
        fire();
        v.repaint();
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
            if (!(selected instanceof TextItem) && !(selected instanceof InkItem)) {
                g.setStroke(new BasicStroke(1f));
                g.setColor(Color.WHITE);
                g.fillRect(z.x - 5, z.y - 5, 10, 10);
                g.setColor(new Color(0x1565C0));
                g.drawRect(z.x - 5, z.y - 5, 10, 10);
            }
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
