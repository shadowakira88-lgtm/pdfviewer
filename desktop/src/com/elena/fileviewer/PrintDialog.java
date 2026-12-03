package com.elena.fileviewer;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.print.*;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import javax.print.attribute.HashPrintRequestAttributeSet;
import javax.print.attribute.standard.Copies;
import javax.print.attribute.standard.SheetCollate;
import javax.swing.*;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.RenderDestination;

/** Dialog Print gaya Acrobat/Nitro: pencetak, julat halaman, skala, berbilang halaman setiap helaian, pratonton. */
final class PrintDialog extends JDialog {
    private final PDDocument doc;
    private final PDFRenderer rend;
    private final int n, current;
    private final File file;
    private final float[][] size; // dimensi paparan setiap halaman (pt)
    private PrinterJob job;
    private PageFormat pf;
    private final PrintService[] services;
    private final JComboBox<String> printer = new JComboBox<>();
    private final JLabel status = new JLabel(), type = new JLabel();
    private final JRadioButton rAll = new JRadioButton("All", true), rCur = new JRadioButton("Current page"), rPages = new JRadioButton("Pages:");
    private final JTextField pagesField = new JTextField();
    private final JComboBox<String> subset = new JComboBox<>(new String[]{"All pages in range", "Odd pages only", "Even pages only"});
    private final JCheckBox reverse = new JCheckBox("Reverse pages");
    private final JRadioButton rScale = new JRadioButton("Page scaling:", true), rMulti = new JRadioButton("Multiple pages:");
    private final JComboBox<String> scaling = new JComboBox<>(new String[]{"None", "Fit to printable area", "Shrink to printable area"});
    private final JComboBox<String> perSheet = new JComboBox<>(new String[]{"2 pages per sheet", "4 pages per sheet", "6 pages per sheet", "9 pages per sheet", "16 pages per sheet"});
    private final JSpinner copies = new JSpinner(new SpinnerNumberModel(1, 1, 999, 1));
    private final JCheckBox collate = new JCheckBox("Collate", true);
    private final JCheckBox autoRotate = new JCheckBox("Auto-rotate and center pages", true);
    private final JLabel docSize = new JLabel(), paperSize = new JLabel(), zoomLbl = new JLabel(), pageLbl = new JLabel("1/1", SwingConstants.CENTER);
    private final JLabel topDim = new JLabel("0.0", SwingConstants.CENTER), leftDim = new JLabel("0.0");
    private final Preview preview = new Preview();
    private final Map<Integer, BufferedImage> cache = new HashMap<>();
    private int sheetIdx;
    private boolean ok;

    private PrintDialog(Frame parent, File file, PDDocument doc, int current) {
        super(parent, "Print", true);
        this.doc = doc; this.file = file; this.current = current;
        this.rend = new PDFRenderer(doc);
        this.n = doc.getNumberOfPages();
        size = new float[n][2];
        for (int i = 0; i < n; i++) {
            PDPage p = doc.getPage(i);
            PDRectangle b = p.getCropBox();
            boolean sw = p.getRotation() % 180 != 0;
            size[i][0] = sw ? b.getHeight() : b.getWidth();
            size[i][1] = sw ? b.getWidth() : b.getHeight();
        }
        job = PrinterJob.getPrinterJob();
        services = PrintServiceLookup.lookupPrintServices(null, null);
        PrintService def = job.getPrintService();
        int sel = 0;
        for (int i = 0; i < services.length; i++) { printer.addItem(services[i].getName()); if (def != null && services[i].getName().equals(def.getName())) sel = i; }
        if (services.length > 0) { printer.setSelectedIndex(sel); applyPrinter(); }
        pf = job.defaultPage();
        build();
        refresh();
        pack();
        setResizable(false);
        setLocationRelativeTo(parent);
    }

    /** @return true jika kerja cetak dihantar. */
    static void run(Frame parent, File f, int currentPage, java.util.function.Consumer<String> status) {
        PDDocument d;
        try { d = Pdf.load(f); } catch (Exception e) { ToolDialogs.error(parent, "Print", e); return; }
        PrintDialog dlg = new PrintDialog(parent, f, d, Math.max(0, currentPage));
        dlg.setVisible(true);
        if (!dlg.ok) { try { d.close(); } catch (Exception ignored) {} return; }
        status.accept("Printing " + f.getName() + "…");
        final PrintDialog fd = dlg;
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                try { fd.doPrint(); } finally { d.close(); }
                return null;
            }
            @Override protected void done() {
                try { get(); status.accept("Sent " + f.getName() + " to the printer."); }
                catch (Exception e) { status.accept("Ready"); ToolDialogs.error(parent, "Print", new Exception("Could not print.\n" + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()))); }
            }
        }.execute();
    }

    private void applyPrinter() {
        try {
            int i = printer.getSelectedIndex();
            if (i >= 0) job.setPrintService(services[i]);
            PrintService s = i >= 0 ? services[i] : null;
            status.setText(s == null ? "" : "Ready");
            type.setText(s == null ? "" : s.getClass().getSimpleName().replace("Impl", "").replace("Win32", "Windows ").trim());
        } catch (PrinterException e) {
            status.setText("Unavailable");
        }
    }

    // ------------------------------------------------------------------ UI
    private static JPanel section(String t) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createTitledBorder(t));
        return p;
    }

    private static GridBagConstraints gc(int x, int y, int w) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x; c.gridy = y; c.gridwidth = w; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(2, 6, 2, 6); c.fill = GridBagConstraints.HORIZONTAL; c.weightx = w > 1 ? 1 : 0;
        return c;
    }

    private void build() {
        JPanel root = new JPanel(new GridBagLayout());
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel pr = section("Printer");
        pr.add(new JLabel("Name:"), gc(0, 0, 1));
        printer.setPrototypeDisplayValue("Microsoft Print to PDF long printer name");
        pr.add(printer, gc(1, 0, 2));
        JButton props = new JButton("Properties");
        props.addActionListener(e -> { PageFormat n2 = job.pageDialog(pf); if (n2 != null) { pf = n2; refresh(); } });
        pr.add(props, gc(3, 0, 1));
        pr.add(new JLabel("Status:"), gc(0, 1, 1)); pr.add(status, gc(1, 1, 2));
        pr.add(new JLabel("Type:"), gc(0, 2, 1)); pr.add(type, gc(1, 2, 2));
        printer.addActionListener(e -> { applyPrinter(); pf = job.defaultPage(); refresh(); });

        JPanel pg = section("Page range");
        ButtonGroup g1 = new ButtonGroup();
        for (JRadioButton b : new JRadioButton[]{rAll, rCur, rPages}) { g1.add(b); b.addActionListener(e -> { pagesField.setEnabled(rPages.isSelected()); refresh(); }); }
        pg.add(rAll, gc(0, 0, 3));
        pg.add(rCur, gc(0, 1, 3));
        pg.add(rPages, gc(0, 2, 1));
        pagesField.setEnabled(false);
        pagesField.setColumns(12);
        pagesField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
        });
        pg.add(pagesField, gc(1, 2, 2));
        JLabel hint = new JLabel("<html>Enter page numbers and/or page ranges separated by commas. For example, 1,3,5-12.</html>");
        hint.setPreferredSize(new Dimension(280, 34));
        pg.add(hint, gc(0, 3, 3));
        pg.add(new JLabel("Subset:"), gc(0, 4, 1));
        pg.add(subset, gc(1, 4, 2));
        pg.add(reverse, gc(1, 5, 2));
        subset.addActionListener(e -> refresh());
        reverse.addActionListener(e -> refresh());

        JPanel ph = section("Page handling");
        ButtonGroup g2 = new ButtonGroup();
        g2.add(rScale); g2.add(rMulti);
        ph.add(new JLabel("Copies:"), gc(0, 0, 1));
        JPanel cp = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        copies.setPreferredSize(new Dimension(60, copies.getPreferredSize().height));
        cp.add(copies); cp.add(Box.createHorizontalStrut(16)); cp.add(collate);
        ph.add(cp, gc(1, 0, 2));
        ph.add(rScale, gc(0, 1, 1)); ph.add(scaling, gc(1, 1, 2));
        ph.add(rMulti, gc(0, 2, 1)); ph.add(perSheet, gc(1, 2, 2));
        ph.add(autoRotate, gc(0, 3, 3));
        scaling.setSelectedIndex(0);
        perSheet.setEnabled(false);
        rScale.addActionListener(e -> { scaling.setEnabled(true); perSheet.setEnabled(false); refresh(); });
        rMulti.addActionListener(e -> { scaling.setEnabled(false); perSheet.setEnabled(true); refresh(); });
        scaling.addActionListener(e -> refresh());
        perSheet.addActionListener(e -> refresh());
        autoRotate.addActionListener(e -> refresh());
        copies.addChangeListener(e -> collate.setEnabled(((Number) copies.getValue()).intValue() > 1));
        collate.setEnabled(false);

        JPanel pv = section("Preview");
        JPanel mid = new JPanel(new BorderLayout(4, 4));
        mid.add(topDim, BorderLayout.NORTH);
        mid.add(leftDim, BorderLayout.WEST);
        mid.add(preview, BorderLayout.CENTER);
        pv.add(mid, gc(0, 0, 4));
        JPanel nav = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 0));
        JButton first = nb("|◀", () -> sheetIdx = 0), prev = nb("◀", () -> sheetIdx--), next = nb("▶", () -> sheetIdx++), last = nb("▶|", () -> sheetIdx = Integer.MAX_VALUE);
        pageLbl.setPreferredSize(new Dimension(60, 22));
        nav.add(new JLabel("Page:")); nav.add(first); nav.add(prev); nav.add(pageLbl); nav.add(next); nav.add(last);
        pv.add(nav, gc(0, 1, 4));
        pv.add(new JLabel("Document:"), gc(0, 2, 1)); pv.add(docSize, gc(1, 2, 1));
        pv.add(new JLabel("Paper:"), gc(0, 3, 1)); pv.add(paperSize, gc(1, 3, 1));
        pv.add(new JLabel("Zoom:"), gc(2, 3, 1)); pv.add(zoomLbl, gc(3, 3, 1));

        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.BOTH; c.insets = new Insets(0, 0, 8, 8);
        c.gridx = 0; c.gridy = 0; c.gridwidth = 2; c.weightx = 1; root.add(pr, c);
        c = new GridBagConstraints(); c.fill = GridBagConstraints.BOTH; c.insets = new Insets(0, 0, 8, 8); c.gridx = 0; c.gridy = 1; c.weighty = 1; root.add(pg, c);
        c = new GridBagConstraints(); c.fill = GridBagConstraints.BOTH; c.insets = new Insets(0, 0, 8, 8); c.gridx = 0; c.gridy = 2; root.add(ph, c);
        c = new GridBagConstraints(); c.fill = GridBagConstraints.BOTH; c.insets = new Insets(0, 0, 8, 0); c.gridx = 1; c.gridy = 1; c.gridheight = 2; root.add(pv, c);

        JPanel btn = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton okb = new JButton("OK"), cancel = new JButton("Cancel");
        okb.setPreferredSize(new Dimension(90, 26)); cancel.setPreferredSize(new Dimension(90, 26));
        okb.setEnabled(services.length > 0);
        okb.addActionListener(e -> {
            if (pages().isEmpty()) { JOptionPane.showMessageDialog(this, "No pages to print. Check the page range.", "Print", JOptionPane.WARNING_MESSAGE); return; }
            ok = true; dispose();
        });
        cancel.addActionListener(e -> dispose());
        btn.add(okb); btn.add(cancel);
        c = new GridBagConstraints(); c.gridx = 0; c.gridy = 3; c.gridwidth = 2; c.fill = GridBagConstraints.HORIZONTAL; root.add(btn, c);
        getRootPane().setDefaultButton(okb);
        getRootPane().registerKeyboardAction((ActionEvent e) -> dispose(), KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        setContentPane(root);
    }

    private JButton nb(String t, Runnable r) {
        JButton b = new JButton(t);
        b.setMargin(new Insets(0, 6, 0, 6));
        b.setFocusable(false);
        b.addActionListener(e -> { r.run(); refresh(); });
        return b;
    }

    // ------------------------------------------------------------------ logik
    /** Senarai indeks halaman (0-berasas) mengikut julat/subset/songsang. */
    private List<Integer> pages() {
        List<Integer> r = new ArrayList<>();
        if (rAll.isSelected()) for (int i = 0; i < n; i++) r.add(i);
        else if (rCur.isSelected()) r.add(Math.min(current, n - 1));
        else {
            for (String part : pagesField.getText().split(",")) {
                part = part.trim();
                if (part.isEmpty()) continue;
                try {
                    int a, b;
                    if (part.contains("-")) { String[] s = part.split("-", 2); a = s[0].trim().isEmpty() ? 1 : Integer.parseInt(s[0].trim()); b = s[1].trim().isEmpty() ? n : Integer.parseInt(s[1].trim()); }
                    else a = b = Integer.parseInt(part);
                    if (a > b) { int t = a; a = b; b = t; }
                    for (int i = Math.max(1, a); i <= Math.min(n, b); i++) r.add(i - 1);
                } catch (NumberFormatException ignored) {}
            }
        }
        int sub = subset.getSelectedIndex();
        if (sub > 0) {
            List<Integer> f = new ArrayList<>();
            for (int p : r) if ((sub == 1) == ((p + 1) % 2 == 1)) f.add(p);
            r = f;
        }
        if (reverse.isSelected()) java.util.Collections.reverse(r);
        return r;
    }

    private int perSheetN() {
        if (!rMulti.isSelected()) return 1;
        return new int[]{2, 4, 6, 9, 16}[perSheet.getSelectedIndex()];
    }

    private int sheets() { return (pages().size() + perSheetN() - 1) / perSheetN(); }

    private void refresh() {
        int sh = sheets();
        sheetIdx = Math.max(0, Math.min(sheetIdx, Math.max(0, sh - 1)));
        pageLbl.setText(sh == 0 ? "0/0" : (sheetIdx + 1) + "/" + sh);
        float[] d = n > 0 ? size[0] : new float[]{0, 0};
        docSize.setText(String.format("%.1f x %.1f  in", d[0] / 72f, d[1] / 72f));
        paperSize.setText(String.format("%.1f x %.1f  in", pf.getWidth() / 72f, pf.getHeight() / 72f));
        List<Integer> pl = pages();
        double[] z = pl.isEmpty() ? new double[]{1} : new double[]{layoutScale(pl.get(0))};
        zoomLbl.setText(Math.round(z[0] * 100) + "%");
        topDim.setText(String.format("%.1f", pf.getWidth() / 72f));
        leftDim.setText(String.format("%.1f", pf.getHeight() / 72f));
        preview.repaint();
    }

    private int[] grid(int cnt) {
        boolean land = pf.getImageableWidth() > pf.getImageableHeight();
        switch (cnt) {
            case 2: return land ? new int[]{2, 1} : new int[]{1, 2};
            case 4: return new int[]{2, 2};
            case 6: return land ? new int[]{3, 2} : new int[]{2, 3};
            case 9: return new int[]{3, 3};
            case 16: return new int[]{4, 4};
            default: return new int[]{1, 1};
        }
    }

    private double layoutScale(int page) {
        int cnt = perSheetN();
        int[] g = grid(cnt);
        double cw = pf.getImageableWidth() / g[0], ch = pf.getImageableHeight() / g[1];
        return scaleFor(page, cw, ch, cnt)[0];
    }

    /** @return {skala, putar(0/1)} */
    private double[] scaleFor(int page, double cw, double ch, int cnt) {
        double pw = size[page][0], ph = size[page][1];
        boolean rot = autoRotate.isSelected() && (pw > ph) != (cw > ch);
        double ew = rot ? ph : pw, eh = rot ? pw : ph;
        double fit = Math.min(cw / ew, ch / eh);
        double s;
        if (cnt > 1) s = fit;
        else switch (scaling.getSelectedIndex()) { case 1: s = fit; break; case 2: s = Math.min(1.0, fit); break; default: s = 1.0; }
        return new double[]{s, rot ? 1 : 0};
    }

    private interface Src { void draw(int page, Graphics2D g); }

    /** Lukis satu helaian dalam kawasan (0,0,w,h) bahagian boleh cetak. */
    private void drawSheet(Graphics2D g0, double w, double h, int sheet, Src src) {
        List<Integer> pl = pages();
        int cnt = perSheetN();
        int[] gr = grid(cnt);
        double cw = w / gr[0], ch = h / gr[1];
        for (int k = 0; k < cnt; k++) {
            int idx = sheet * cnt + k;
            if (idx >= pl.size()) break;
            int page = pl.get(idx);
            int col = k % gr[0], row = k / gr[0];
            double gap = cnt > 1 ? 4 : 0;
            double x = col * cw + gap, y = row * ch + gap, aw = cw - 2 * gap, ah = ch - 2 * gap;
            double[] sc = scaleFor(page, aw, ah, cnt);
            double pw = size[page][0], ph = size[page][1];
            boolean rot = sc[1] == 1;
            double ew = (rot ? ph : pw) * sc[0], eh = (rot ? pw : ph) * sc[0];
            double ox = autoRotate.isSelected() || cnt > 1 ? x + (aw - ew) / 2 : x, oy = autoRotate.isSelected() || cnt > 1 ? y + (ah - eh) / 2 : y;
            Graphics2D g = (Graphics2D) g0.create();
            g.clip(new java.awt.geom.Rectangle2D.Double(x, y, aw, ah));
            g.translate(ox, oy);
            g.scale(sc[0], sc[0]);
            if (rot) { g.translate(ph, 0); g.rotate(Math.PI / 2); }
            src.draw(page, g);
            g.dispose();
            if (cnt > 1) { g0.setColor(new Color(0xBBBBBB)); g0.draw(new java.awt.geom.Rectangle2D.Double(ox, oy, ew, eh)); }
        }
    }

    private BufferedImage thumb(int page) {
        return cache.computeIfAbsent(page, p -> {
            try { return rend.renderImage(p, 1.0f, org.apache.pdfbox.rendering.ImageType.RGB); } catch (Exception e) { return null; }
        });
    }

    private void doPrint() throws Exception {
        job.setJobName(file.getName());
        final int sh = sheets();
        job.setPrintable((g, fmt, idx) -> {
            if (idx >= sh) return Printable.NO_SUCH_PAGE;
            Graphics2D g2 = (Graphics2D) g;
            g2.translate(fmt.getImageableX(), fmt.getImageableY());
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            drawSheet(g2, fmt.getImageableWidth(), fmt.getImageableHeight(), idx, (page, gg) -> {
                try { rend.renderPageToGraphics(page, gg, 1f, 1f, RenderDestination.PRINT); } catch (Exception e) { throw new RuntimeException(e); }
            });
            return Printable.PAGE_EXISTS;
        }, pf);
        HashPrintRequestAttributeSet a = new HashPrintRequestAttributeSet();
        int c = ((Number) copies.getValue()).intValue();
        if (c > 1) { a.add(new Copies(c)); a.add(collate.isSelected() ? SheetCollate.COLLATED : SheetCollate.UNCOLLATED); }
        job.print(a);
    }

    private final class Preview extends JComponent {
        Preview() { setPreferredSize(new Dimension(270, 300)); }

        @Override protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setColor(new Color(0x666666));
            g.fillRect(0, 0, getWidth(), getHeight());
            double pw = pf.getWidth(), ph = pf.getHeight();
            double k = Math.min((getWidth() - 12) / pw, (getHeight() - 12) / ph);
            double ox = (getWidth() - pw * k) / 2, oy = (getHeight() - ph * k) / 2;
            g.translate(ox, oy);
            g.scale(k, k);
            g.setColor(Color.WHITE);
            g.fill(new java.awt.geom.Rectangle2D.Double(0, 0, pw, ph));
            if (sheets() > 0) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g.translate(pf.getImageableX(), pf.getImageableY());
                drawSheet(g, pf.getImageableWidth(), pf.getImageableHeight(), sheetIdx, (page, gg) -> {
                    BufferedImage im = thumb(page);
                    if (im != null) gg.drawImage(im, 0, 0, Math.round(size[page][0]), Math.round(size[page][1]), null);
                });
            }
            g.dispose();
        }
    }
}
