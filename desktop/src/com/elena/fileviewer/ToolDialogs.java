package com.elena.fileviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Alat Organize: gabung, pisah, buang halaman, ekstrak, dan susun semula halaman (grid lakaran kecil). */
public final class ToolDialogs {
    private ToolDialogs() {}

    private static final Color BLUE = new Color(0x1565C0);

    static void error(Component parent, String title, Exception e) {
        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
        JOptionPane.showMessageDialog(parent, msg, title, JOptionPane.ERROR_MESSAGE);
    }

    public static File chooseSave(Component parent, String title, File suggested) {
        JFileChooser fc = new JFileChooser(suggested.getParentFile() != null ? suggested.getParentFile() : new File(Prefs.lastDir()));
        fc.setDialogTitle(title);
        fc.setSelectedFile(suggested);
        fc.setFileFilter(new FileNameExtensionFilter("PDF files (*.pdf)", "pdf"));
        while (true) {
            if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return null;
            File f = fc.getSelectedFile();
            if (!f.getName().toLowerCase().endsWith(".pdf")) f = new File(f.getParentFile(), f.getName() + ".pdf");
            if (f.exists() && JOptionPane.showConfirmDialog(parent, f.getName() + " already exists. Replace it?", title, JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) continue;
            Prefs.setLastDir(f);
            return f;
        }
    }

    static File suggest(File src, String suffix) {
        String n = src.getName();
        int dot = n.lastIndexOf('.');
        String base = dot > 0 ? n.substring(0, dot) : n;
        return new File(src.getParentFile(), base + suffix + ".pdf");
    }

    /** Tulis ke fail sementara dahulu, kemudian gantikan, supaya fail asal selamat jika gagal. */
    static void writeAtomic(File dst, IoTask task) throws Exception {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp" + System.nanoTime());
        try {
            task.run(tmp);
            java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            tmp.delete();
        }
    }

    /** Buka fail/folder dengan cara yang berfungsi pada Windows (Desktop.open gagal untuk .exe). */
    public static void openPath(File f) throws java.io.IOException {
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (win) {
            if (f.isDirectory()) new ProcessBuilder("explorer.exe", f.getAbsolutePath()).start();
            else new ProcessBuilder("cmd", "/c", "start", "\"\"", f.getAbsolutePath()).start();
        } else {
            Desktop.getDesktop().open(f);
        }
    }

    /** Tunjuk fail di Explorer (terpilih). */
    public static void reveal(File f) throws java.io.IOException {
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (win && f.exists()) new ProcessBuilder("explorer.exe", "/select,", f.getAbsolutePath()).start();
        else openPath(f.getParentFile() != null ? f.getParentFile() : f);
    }

    public interface IoTask { void run(File out) throws Exception; }

    // ------------------------------------------------------------------ Gabung

    public static File merge(Component parent, File current) {
        DefaultListModel<File> model = new DefaultListModel<>();
        if (current != null) model.addElement(current);
        JList<File> list = new JList<>(model);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object value, int i, boolean sel, boolean foc) {
                super.getListCellRendererComponent(l, ((File) value).getName(), i, sel, foc);
                setToolTipText(((File) value).getAbsolutePath());
                return this;
            }
        });
        JButton add = new JButton("Add PDFs…"), up = new JButton("Move up"), down = new JButton("Move down"), del = new JButton("Remove");
        add.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(Prefs.lastDir());
            fc.setMultiSelectionEnabled(true);
            fc.setFileFilter(new FileNameExtensionFilter("PDF files (*.pdf)", "pdf"));
            if (fc.showOpenDialog(list) == JFileChooser.APPROVE_OPTION) {
                for (File f : fc.getSelectedFiles()) model.addElement(f);
                Prefs.setLastDir(fc.getSelectedFile());
            }
        });
        up.addActionListener(e -> {
            int i = list.getSelectedIndex();
            if (i > 0) { File f = model.remove(i); model.add(i - 1, f); list.setSelectedIndex(i - 1); }
        });
        down.addActionListener(e -> {
            int i = list.getSelectedIndex();
            if (i >= 0 && i < model.size() - 1) { File f = model.remove(i); model.add(i + 1, f); list.setSelectedIndex(i + 1); }
        });
        del.addActionListener(e -> { int i = list.getSelectedIndex(); if (i >= 0) model.remove(i); });
        JPanel btns = new JPanel(new GridLayout(0, 1, 6, 6));
        btns.add(add); btns.add(up); btns.add(down); btns.add(del);
        JPanel side = new JPanel(new BorderLayout());
        side.add(btns, BorderLayout.NORTH);
        JPanel p = new JPanel(new BorderLayout(10, 0));
        p.add(new JLabel("Files are joined in the order shown:"), BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(380, 220));
        p.add(sp, BorderLayout.CENTER);
        p.add(side, BorderLayout.EAST);
        while (true) {
            if (JOptionPane.showConfirmDialog(parent, p, "Merge PDFs", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
            if (model.size() < 2) { JOptionPane.showMessageDialog(parent, "Add at least two PDF files.", "Merge PDFs", JOptionPane.WARNING_MESSAGE); continue; }
            break;
        }
        List<File> files = new ArrayList<>();
        for (int i = 0; i < model.size(); i++) files.add(model.get(i));
        File dst = chooseSave(parent, "Save merged PDF", suggest(files.get(0), "_merged"));
        if (dst == null) return null;
        try {
            writeAtomic(dst, out -> PdfOps.merge(files, out));
            return dst;
        } catch (Exception e) {
            error(parent, "Merge PDFs", e);
            return null;
        }
    }

    // ------------------------------------------------------------------ Pisah

    public static void split(Component parent, File src, int pageCount) {
        JRadioButton every = new JRadioButton("Every", true), custom = new JRadioButton("Custom parts:");
        ButtonGroup bg = new ButtonGroup();
        bg.add(every); bg.add(custom);
        JSpinner n = new JSpinner(new SpinnerNumberModel(1, 1, Math.max(1, pageCount), 1));
        JTextField parts = new JTextField("1-3; 4-" + pageCount, 18);
        JPanel p = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST; c.insets = new Insets(4, 4, 4, 4);
        c.gridx = 0; c.gridy = 0; p.add(every, c);
        c.gridx = 1; p.add(n, c);
        c.gridx = 2; p.add(new JLabel("page(s) per file"), c);
        c.gridx = 0; c.gridy = 1; p.add(custom, c);
        c.gridx = 1; c.gridwidth = 2; c.fill = GridBagConstraints.HORIZONTAL; p.add(parts, c);
        c.gridy = 2; c.gridx = 1; p.add(new JLabel("Separate parts with ; for example 1-3; 4-6; 7-"), c);
        if (JOptionPane.showConfirmDialog(parent, p, "Split PDF (" + pageCount + " pages)", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        try {
            List<List<Integer>> groups;
            if (every.isSelected()) groups = PdfOps.everyN(pageCount, (Integer) n.getValue());
            else {
                groups = new ArrayList<>();
                for (String part : parts.getText().split(";")) if (!part.trim().isEmpty()) groups.add(PdfOps.parseRanges(part, pageCount));
                if (groups.isEmpty()) throw new IllegalArgumentException("Enter at least one part, for example 1-3; 4-6");
            }
            JFileChooser fc = new JFileChooser(src.getParentFile());
            fc.setDialogTitle("Choose a folder for the split files");
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return;
            File dir = fc.getSelectedFile();
            String name = src.getName();
            int dot = name.lastIndexOf('.');
            List<File> out = PdfOps.split(src, dir, dot > 0 ? name.substring(0, dot) : name, groups);
            if (JOptionPane.showConfirmDialog(parent, out.size() + " files created in\n" + dir.getAbsolutePath() + "\n\nOpen the folder?", "Split PDF", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                try { openPath(dir); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            error(parent, "Split PDF", e);
        }
    }

    // ------------------------------------------------------------------ Buang / ekstrak

    /** @return fail hasil, atau null jika dibatalkan. */
    public static File removeOrExtract(Component parent, File src, int pageCount, boolean extract) {
        String title = extract ? "Extract pages" : "Remove pages";
        String in = JOptionPane.showInputDialog(parent, (extract ? "Pages to extract" : "Pages to remove") + " (1-" + pageCount + "), for example 1-3, 5, 8-:", title, JOptionPane.PLAIN_MESSAGE);
        if (in == null) return null;
        try {
            List<Integer> pages = PdfOps.parseRanges(in, pageCount);
            if (!extract && pages.size() >= pageCount) throw new IllegalArgumentException("You cannot remove every page.");
            File dst = chooseSave(parent, extract ? "Save extracted pages" : "Save PDF without those pages", suggest(src, extract ? "_extract" : "_removed"));
            if (dst == null) return null;
            if (dst.getAbsoluteFile().equals(src.getAbsoluteFile()) && extract && false) return null;
            writeAtomic(dst, out -> { if (extract) PdfOps.extract(src, out, pages); else PdfOps.remove(src, out, pages); });
            return dst;
        } catch (Exception e) {
            error(parent, title, e);
            return null;
        }
    }

    // ------------------------------------------------------------------ Susun halaman

    private static final class Cell {
        final PdfOps.PageSpec spec;
        BufferedImage thumb;
        boolean selected;

        Cell(PdfOps.PageSpec s) { spec = s; }
    }

    /** Dialog susun semula halaman. @return fail hasil atau null. */
    public static File organize(Component parent, File src, int pageCount) {
        final int TW = 110, TH = 150;
        List<Cell> cells = new ArrayList<>();
        for (int i = 0; i < pageCount; i++) cells.add(new Cell(new PdfOps.PageSpec(i, 0)));
        Map<Integer, BufferedImage> base = new HashMap<>();

        JPanel grid = new JPanel() {
            @Override public Dimension getPreferredSize() {
                int w = getParent() instanceof JViewport ? ((JViewport) getParent()).getWidth() : 700;
                int cols = Math.max(1, w / (TW + 24));
                int rows = (cells.size() + cols - 1) / cols;
                return new Dimension(w, rows * (TH + 44) + 10);
            }

            @Override protected void paintComponent(Graphics g0) {
                super.paintComponent(g0);
                Graphics2D g = (Graphics2D) g0;
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                int cols = Math.max(1, getWidth() / (TW + 24));
                for (int i = 0; i < cells.size(); i++) {
                    Cell c = cells.get(i);
                    int x = 10 + (i % cols) * (TW + 24), y = 8 + (i / cols) * (TH + 44);
                    if (c.selected) { g.setColor(new Color(0xBBDEFB)); g.fillRoundRect(x - 6, y - 4, TW + 12, TH + 38, 10, 10); g.setColor(BLUE); g.drawRoundRect(x - 6, y - 4, TW + 12, TH + 38, 10, 10); }
                    g.setColor(Color.WHITE);
                    BufferedImage th = c.thumb;
                    int w = TW, h = TH;
                    if (th != null) {
                        double s = Math.min((double) TW / th.getWidth(), (double) TH / th.getHeight());
                        w = Math.max(1, (int) (th.getWidth() * s)); h = Math.max(1, (int) (th.getHeight() * s));
                    }
                    int ix = x + (TW - w) / 2, iy = y + (TH - h) / 2;
                    g.setColor(Color.WHITE); g.fillRect(ix, iy, w, h);
                    if (th != null) g.drawImage(th, ix, iy, w, h, null);
                    g.setColor(Color.GRAY); g.drawRect(ix, iy, w, h);
                    g.setColor(Color.DARK_GRAY);
                    String lbl = c.spec.source < 0 ? (i + 1) + "  (blank)" : (i + 1) + "  ·  p." + (c.spec.source + 1);
                    FontMetrics fm = g.getFontMetrics();
                    g.drawString(lbl, x + (TW - fm.stringWidth(lbl)) / 2, y + TH + 18);
                }
            }
        };
        grid.setBackground(new Color(0xECEFF1));
        final int[] last = {-1};
        grid.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                int cols = Math.max(1, grid.getWidth() / (TW + 24));
                int cx = (e.getX() - 4) / (TW + 24), cy = (e.getY() - 4) / (TH + 44);
                int idx = cy * cols + cx;
                boolean hit = cx >= 0 && cx < cols && idx >= 0 && idx < cells.size();
                if (!hit) { if (!e.isControlDown()) cells.forEach(c -> c.selected = false); grid.repaint(); return; }
                if (e.isShiftDown() && last[0] >= 0) {
                    for (int i = Math.min(last[0], idx); i <= Math.max(last[0], idx); i++) cells.get(i).selected = true;
                } else if (e.isControlDown()) {
                    cells.get(idx).selected = !cells.get(idx).selected;
                    last[0] = idx;
                } else {
                    cells.forEach(c -> c.selected = false);
                    cells.get(idx).selected = true;
                    last[0] = idx;
                }
                grid.repaint();
            }
        });
        JScrollPane sp = new JScrollPane(grid);
        sp.getVerticalScrollBar().setUnitIncrement(30);
        sp.setPreferredSize(new Dimension(760, 480));
        sp.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { grid.revalidate(); grid.repaint(); }
        });

        ExecutorService ex = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "thumbs"); t.setDaemon(true); return t; });
        ex.execute(() -> {
            try (PDDocument d = Pdf.load(src)) {
                PDFRenderer r = new PDFRenderer(d);
                for (int i = 0; i < pageCount; i++) {
                    BufferedImage bi;
                    try { bi = r.renderImage(i, 0.35f, ImageType.RGB); } catch (Throwable t) { continue; }
                    final BufferedImage fb = bi;
                    final int pi = i;
                    SwingUtilities.invokeLater(() -> {
                        base.put(pi, fb);
                        for (Cell c : cells) if (c.spec.source == pi) c.thumb = rotated(fb, c.spec.extraRotation);
                        grid.repaint();
                    });
                }
            } catch (Exception ignored) {}
        });

        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        tb.add(btn("◀ Move left", e -> moveSel(cells, -1, grid)));
        tb.add(btn("Move right ▶", e -> moveSel(cells, 1, grid)));
        tb.addSeparator();
        tb.add(btn("⟲ Rotate left", e -> rotSel(cells, base, 270, grid)));
        tb.add(btn("⟳ Rotate right", e -> rotSel(cells, base, 90, grid)));
        tb.addSeparator();
        tb.add(btn("Duplicate", e -> dupSel(cells, base, grid)));
        tb.add(btn("Insert blank", e -> {
            int at = cells.size();
            for (int i = 0; i < cells.size(); i++) if (cells.get(i).selected) at = i + 1;
            PdfOps.PageSpec b = new PdfOps.PageSpec(-1, 0);
            Cell nc = new Cell(b);
            BufferedImage blank = new BufferedImage(210, 297, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = blank.createGraphics(); g.setColor(Color.WHITE); g.fillRect(0, 0, 210, 297); g.dispose();
            nc.thumb = blank;
            cells.add(at, nc);
            grid.revalidate(); grid.repaint();
        }));
        tb.add(btn("Delete", e -> {
            int sel = 0;
            for (Cell c : cells) if (c.selected) sel++;
            if (sel == 0) return;
            if (sel >= cells.size()) { JOptionPane.showMessageDialog(grid, "The document needs at least one page.", "Organize", JOptionPane.WARNING_MESSAGE); return; }
            cells.removeIf(c -> c.selected);
            grid.revalidate(); grid.repaint();
        }));
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.add(tb, BorderLayout.NORTH);
        p.add(sp, BorderLayout.CENTER);
        p.add(new JLabel("Click to select · Ctrl-click to add · Shift-click for a range"), BorderLayout.SOUTH);
        Object[] opts = {"Save as…", "Cancel"};
        int r = JOptionPane.showOptionDialog(parent, p, "Organize pages – " + src.getName(), JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, opts, opts[0]);
        ex.shutdownNow();
        if (r != 0) return null;
        File dst = chooseSave(parent, "Save organized PDF", suggest(src, "_organized"));
        if (dst == null) return null;
        try {
            List<PdfOps.PageSpec> specs = new ArrayList<>();
            for (Cell c : cells) specs.add(c.spec);
            writeAtomic(dst, out -> PdfOps.organize(src, out, specs));
            return dst;
        } catch (Exception e) {
            error(parent, "Organize pages", e);
            return null;
        }
    }

    private static JButton btn(String t, ActionListener a) {
        JButton b = new JButton(t);
        b.setFocusable(false);
        b.addActionListener(a);
        return b;
    }

    private static BufferedImage rotated(BufferedImage src, int deg) {
        deg = ((deg % 360) + 360) % 360;
        if (src == null || deg == 0) return src;
        boolean sw = deg == 90 || deg == 270;
        BufferedImage out = new BufferedImage(sw ? src.getHeight() : src.getWidth(), sw ? src.getWidth() : src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.translate(out.getWidth() / 2.0, out.getHeight() / 2.0);
        g.rotate(Math.toRadians(deg));
        g.drawImage(src, -src.getWidth() / 2, -src.getHeight() / 2, null);
        g.dispose();
        return out;
    }

    private static void moveSel(List<Cell> cells, int dir, JComponent grid) {
        if (dir < 0) {
            for (int i = 1; i < cells.size(); i++) if (cells.get(i).selected && !cells.get(i - 1).selected) Collections.swap(cells, i, i - 1);
        } else {
            for (int i = cells.size() - 2; i >= 0; i--) if (cells.get(i).selected && !cells.get(i + 1).selected) Collections.swap(cells, i, i + 1);
        }
        grid.repaint();
    }

    private static void rotSel(List<Cell> cells, Map<Integer, BufferedImage> base, int deg, JComponent grid) {
        for (Cell c : cells) {
            if (!c.selected) continue;
            c.spec.extraRotation = (c.spec.extraRotation + deg) % 360;
            if (c.spec.source >= 0 && base.get(c.spec.source) != null) c.thumb = rotated(base.get(c.spec.source), c.spec.extraRotation);
            else if (c.thumb != null) c.thumb = rotated(c.thumb, deg);
        }
        grid.repaint();
    }

    private static void dupSel(List<Cell> cells, Map<Integer, BufferedImage> base, JComponent grid) {
        for (int i = cells.size() - 1; i >= 0; i--) {
            Cell c = cells.get(i);
            if (!c.selected) continue;
            PdfOps.PageSpec s = new PdfOps.PageSpec(c.spec.source, c.spec.extraRotation);
            s.blankW = c.spec.blankW; s.blankH = c.spec.blankH;
            Cell d = new Cell(s);
            d.thumb = c.thumb;
            c.selected = false;
            cells.add(i + 1, d);
        }
        grid.revalidate();
        grid.repaint();
    }
}
