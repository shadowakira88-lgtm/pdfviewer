package com.elena.fileviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Ellipse2D;
import java.io.File;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** Paparan FILE (backstage) gaya Nitro Pro: lajur biru di kiri, kandungan di kanan. */
final class Backstage extends JPanel {
    interface Host {
        boolean hasDoc();
        boolean dirty();
        void browse();
        void openRecent(File f);
        void save();
        void saveAs();
        void print();
        void closeDoc();
        void exit();
        void back();
        String[][] info();
        boolean night();
        void setNight(boolean v);
        boolean advanced();
        void setAdvanced(boolean v);
    }

    private static final Color BLUE = Ribbon.BLUE;
    private static final Color BLUE_DARK = Ribbon.BLUE_DARK;
    private static final Color SEL = new Color(0x2F7BD6);

    private final Host host;
    private final CardLayout cards = new CardLayout();
    private final JPanel right = new JPanel(cards);
    private final JPanel recentList = new JPanel();
    private final JTextField find = new JTextField();
    private final JPanel infoPanel = new JPanel(new BorderLayout());
    private final JCheckBox nightBox = new JCheckBox("Night mode (dark page background)");
    private final JCheckBox advBox = new JCheckBox("Start Edit mode in Advanced");
    private final java.util.Map<String, JButton> items = new java.util.LinkedHashMap<>();
    private final JLabel lastDir = new JLabel(" ");
    private String shown = "Open";
    private final JButton recentTab = new JButton("Recent Documents"), compTab = new JButton("Computer");
    private final JPanel openCards = new JPanel(new CardLayout());

    Backstage(Host host) {
        super(new BorderLayout());
        this.host = host;
        add(buildLeft(), BorderLayout.WEST);
        right.setBackground(Color.WHITE);
        right.add(buildOpen(), "Open");
        right.add(infoPanel, "Info");
        right.add(buildPrefs(), "Preferences");
        add(right, BorderLayout.CENTER);
    }

    // ------------------------------------------------------------------ kiri

    private JComponent buildLeft() {
        JPanel left = new JPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBackground(BLUE);
        left.setPreferredSize(new Dimension(230, 100));
        JButton back = new JButton() {
            @Override protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(getModel().isRollover() ? new Color(0x4A90E2) : new Color(0x2F7BD6));
                g.fill(new Ellipse2D.Float(1, 1, getWidth() - 3, getHeight() - 3));
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = getWidth() / 2, cy = getHeight() / 2;
                g.drawLine(cx + 9, cy, cx - 9, cy);
                g.drawLine(cx - 9, cy, cx - 2, cy - 7);
                g.drawLine(cx - 9, cy, cx - 2, cy + 7);
                g.dispose();
            }
        };
        back.setContentAreaFilled(false); back.setBorderPainted(false); back.setFocusable(false);
        back.setRolloverEnabled(true);
        back.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        back.setToolTipText("Back to the document (Esc)");
        back.setPreferredSize(new Dimension(44, 44)); back.setMaximumSize(new Dimension(44, 44));
        back.addActionListener(e -> host.back());
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 12));
        top.setOpaque(false);
        top.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));
        top.add(back);
        left.add(top);
        left.add(Box.createVerticalStrut(6));

        addItem(left, "Open", true, () -> show("Open"));
        addItem(left, "Save", false, () -> { host.back(); host.save(); });
        addItem(left, "Save As", false, () -> { host.back(); host.saveAs(); });
        addItem(left, "Print", false, () -> { host.back(); host.print(); });
        addItem(left, "Close", false, () -> { host.back(); host.closeDoc(); });
        addItem(left, "Info", true, () -> show("Info"));
        addItem(left, "Preferences", true, () -> show("Preferences"));
        left.add(Box.createVerticalGlue());
        addItem(left, "Exit", false, () -> host.exit());
        left.add(Box.createVerticalStrut(14));
        return left;
    }

    private void addItem(JPanel left, String name, boolean panel, Runnable run) {
        JButton b = new JButton(name.equals("Info") ? "Document Properties" : name) {
            @Override protected void paintComponent(Graphics g) {
                boolean sel = panel && name.equals(shown);
                if (sel) { g.setColor(SEL); g.fillRect(0, 0, getWidth(), getHeight()); }
                else if (getModel().isRollover() && isEnabled()) { g.setColor(BLUE_DARK); g.fillRect(0, 0, getWidth(), getHeight()); }
                super.paintComponent(g);
            }
        };
        b.setFocusable(false);
        b.setContentAreaFilled(false); b.setBorderPainted(false);
        b.setRolloverEnabled(true);
        b.setForeground(Color.WHITE);
        b.setFont(b.getFont().deriveFont(Font.PLAIN, 15f));
        b.setHorizontalAlignment(SwingConstants.LEFT);
        b.setBorder(BorderFactory.createEmptyBorder(11, 26, 11, 10));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        b.setAlignmentX(0f);
        b.addActionListener(e -> { if (b.isEnabled()) run.run(); });
        items.put(name, b);
        left.add(b);
    }

    private void show(String card) {
        shown = card;
        cards.show(right, card);
        if (card.equals("Info")) fillInfo();
        if (card.equals("Open")) fillRecents();
        for (JButton b : items.values()) b.repaint();
    }

    /** Dipanggil setiap kali paparan FILE dibuka. */
    void refresh() {
        boolean has = host.hasDoc();
        for (String k : new String[]{"Save", "Save As", "Print", "Close", "Info"}) {
            JButton b = items.get(k);
            b.setEnabled(has);
            b.setForeground(has ? Color.WHITE : new Color(0x90B4E4));
        }
        items.get("Save").setEnabled(has && host.dirty());
        items.get("Save").setForeground(has && host.dirty() ? Color.WHITE : new Color(0x90B4E4));
        nightBox.setSelected(host.night());
        advBox.setSelected(host.advanced());
        if (!has && shown.equals("Info")) shown = "Open";
        show(shown);
        find.setText("");
    }

    // ------------------------------------------------------------------ Open

    private JComponent buildOpen() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Color.WHITE);

        JPanel mid = new JPanel();
        mid.setLayout(new BoxLayout(mid, BoxLayout.Y_AXIS));
        mid.setBackground(new Color(0xF3F6FA));
        mid.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Ribbon.LINE));
        mid.setPreferredSize(new Dimension(250, 100));
        JLabel h = new JLabel("Open");
        h.setFont(h.getFont().deriveFont(Font.PLAIN, 28f));
        h.setForeground(BLUE);
        h.setBorder(BorderFactory.createEmptyBorder(26, 24, 18, 10));
        h.setAlignmentX(0f);
        mid.add(h);
        styleTab(recentTab, "pdf");
        styleTab(compTab, "computer");
        recentTab.addActionListener(e -> { ((CardLayout) openCards.getLayout()).show(openCards, "recent"); selTab(true); });
        compTab.addActionListener(e -> { ((CardLayout) openCards.getLayout()).show(openCards, "computer"); selTab(false); lastDir.setText(Prefs.lastDir()); });
        mid.add(recentTab);
        mid.add(compTab);
        mid.add(Box.createVerticalGlue());
        p.add(mid, BorderLayout.WEST);

        // Recent
        JPanel rec = new JPanel(new BorderLayout());
        rec.setBackground(Color.WHITE);
        rec.setBorder(BorderFactory.createEmptyBorder(24, 30, 10, 30));
        JLabel rh = new JLabel("Recent Documents");
        rh.setFont(rh.getFont().deriveFont(Font.PLAIN, 22f));
        rh.setForeground(new Color(0x37474F));
        JPanel head = new JPanel(new BorderLayout(0, 10));
        head.setOpaque(false);
        head.add(rh, BorderLayout.NORTH);
        JPanel fr = new JPanel(new BorderLayout(6, 0));
        fr.setOpaque(false);
        JLabel fl = new JLabel(Icons.of("search", 18));
        fr.add(fl, BorderLayout.WEST);
        find.putClientProperty("JTextField.placeholderText", "Find Document");
        find.setToolTipText("Type part of a file name or folder to filter the list");
        find.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { fillRecents(); }
            public void removeUpdate(DocumentEvent e) { fillRecents(); }
            public void changedUpdate(DocumentEvent e) { fillRecents(); }
        });
        fr.add(find, BorderLayout.CENTER);
        JLabel fh = new JLabel("  Find Document");
        fh.setForeground(Color.GRAY);
        head.add(fr, BorderLayout.CENTER);
        head.setBorder(BorderFactory.createEmptyBorder(0, 0, 12, 0));
        rec.add(head, BorderLayout.NORTH);
        recentList.setLayout(new BoxLayout(recentList, BoxLayout.Y_AXIS));
        recentList.setBackground(Color.WHITE);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBackground(Color.WHITE);
        wrap.add(recentList, BorderLayout.NORTH);
        JScrollPane sp = new JScrollPane(wrap);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(20);
        rec.add(sp, BorderLayout.CENTER);

        // Computer
        JPanel comp = new JPanel(new GridBagLayout());
        comp.setBackground(Color.WHITE);
        JPanel cbox = new JPanel();
        cbox.setOpaque(false);
        cbox.setLayout(new BoxLayout(cbox, BoxLayout.Y_AXIS));
        JLabel ch = new JLabel("Computer");
        ch.setFont(ch.getFont().deriveFont(Font.PLAIN, 22f));
        ch.setForeground(new Color(0x37474F));
        ch.setAlignmentX(0f);
        JLabel cd = new JLabel("Browse for a PDF on this computer.");
        cd.setForeground(Color.GRAY);
        cd.setAlignmentX(0f);
        JButton br = new JButton("Browse…", Icons.of("open", 24));
        br.setFocusable(false);
        br.setBackground(BLUE); br.setForeground(Color.WHITE);
        br.setFont(br.getFont().deriveFont(Font.BOLD, 14f));
        br.setMargin(new Insets(8, 22, 8, 22));
        br.setAlignmentX(0f);
        br.addActionListener(e -> host.browse());
        lastDir.setForeground(Color.GRAY);
        lastDir.setAlignmentX(0f);
        JLabel ll = new JLabel("Last folder:");
        ll.setForeground(Color.GRAY);
        ll.setAlignmentX(0f);
        cbox.add(ch); cbox.add(Box.createVerticalStrut(6)); cbox.add(cd); cbox.add(Box.createVerticalStrut(18)); cbox.add(br);
        cbox.add(Box.createVerticalStrut(20)); cbox.add(ll); cbox.add(lastDir);
        comp.add(cbox);

        openCards.add(rec, "recent");
        openCards.add(comp, "computer");
        p.add(openCards, BorderLayout.CENTER);
        selTab(true);
        return p;
    }

    private void styleTab(JButton b, String icon) {
        b.setIcon(Icons.of(icon, 26));
        b.setIconTextGap(12);
        b.setHorizontalAlignment(SwingConstants.LEFT);
        b.setFocusable(false);
        b.setContentAreaFilled(false); b.setBorderPainted(false);
        b.setFont(b.getFont().deriveFont(Font.PLAIN, 14f));
        b.setBorder(BorderFactory.createEmptyBorder(10, 24, 10, 10));
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
        b.setAlignmentX(0f);
        b.setOpaque(true);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    private void selTab(boolean recent) {
        recentTab.setBackground(recent ? Ribbon.BLUE_LIGHT : new Color(0xF3F6FA));
        compTab.setBackground(recent ? new Color(0xF3F6FA) : Ribbon.BLUE_LIGHT);
    }

    private void fillRecents() {
        recentList.removeAll();
        String q = find.getText().trim().toLowerCase();
        int n = 0;
        for (Prefs.Recent r : Prefs.recents()) {
            File f = new File(r.path);
            if (!f.isFile()) continue;
            if (!q.isEmpty() && !r.path.toLowerCase().contains(q)) continue;
            recentList.add(row(f));
            n++;
        }
        if (n == 0) {
            JLabel none = new JLabel(q.isEmpty() ? "No recent documents yet. Use Computer › Browse… to open one." : "No documents match “" + find.getText().trim() + "”.");
            none.setForeground(Color.GRAY);
            none.setBorder(BorderFactory.createEmptyBorder(12, 4, 0, 0));
            recentList.add(none);
        }
        recentList.revalidate();
        recentList.repaint();
    }

    private JComponent row(File f) {
        JPanel r = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                if (getClientProperty("hover") != null) { g.setColor(new Color(0xEAF2FC)); g.fillRect(0, 0, getWidth(), getHeight()); }
                super.paintComponent(g);
            }
        };
        r.setOpaque(false);
        r.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xE6ECF2)), BorderFactory.createEmptyBorder(8, 8, 8, 8)));
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 62));
        r.setAlignmentX(0f);
        r.add(new JLabel(Icons.of("pdf", 34)), BorderLayout.WEST);
        String path = f.getParent() == null ? "" : f.getParent().replace(File.separator, " » ");
        JLabel t = new JLabel("<html><b style='font-size:13px'>" + esc(f.getName()) + "</b><br><span style='color:#78909C'>" + esc(path) + "</span></html>");
        r.add(t, BorderLayout.CENTER);
        r.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        r.setToolTipText(f.getAbsolutePath());
        r.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { r.putClientProperty("hover", Boolean.TRUE); r.repaint(); }

            @Override public void mouseExited(MouseEvent e) { r.putClientProperty("hover", null); r.repaint(); }

            @Override public void mouseClicked(MouseEvent e) { host.openRecent(f); }
        });
        return r;
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    // ------------------------------------------------------------------ Info & Prefs

    private void fillInfo() {
        infoPanel.removeAll();
        infoPanel.setBackground(Color.WHITE);
        infoPanel.setBorder(BorderFactory.createEmptyBorder(26, 40, 20, 40));
        JLabel h = new JLabel("Document Properties");
        h.setFont(h.getFont().deriveFont(Font.PLAIN, 28f));
        h.setForeground(BLUE);
        h.setBorder(BorderFactory.createEmptyBorder(0, 0, 18, 0));
        infoPanel.add(h, BorderLayout.NORTH);
        StringBuilder sb = new StringBuilder("<html><table cellpadding='6'>");
        for (String[] kv : host.info()) {
            sb.append("<tr><td valign='top' style='color:#78909C'>").append(esc(kv[0])).append("</td><td>").append(esc(kv[1])).append("</td></tr>");
        }
        sb.append("</table></html>");
        JLabel l = new JLabel(sb.toString());
        l.setVerticalAlignment(SwingConstants.TOP);
        infoPanel.add(l, BorderLayout.CENTER);
        infoPanel.revalidate();
        infoPanel.repaint();
    }

    private JComponent buildPrefs() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Color.WHITE);
        p.setBorder(BorderFactory.createEmptyBorder(26, 40, 20, 40));
        JLabel h = new JLabel("Preferences");
        h.setFont(h.getFont().deriveFont(Font.PLAIN, 28f));
        h.setForeground(BLUE);
        h.setAlignmentX(0f);
        h.setBorder(BorderFactory.createEmptyBorder(0, 0, 18, 0));
        p.add(h);
        for (JCheckBox c : new JCheckBox[]{nightBox, advBox}) {
            c.setOpaque(false); c.setFocusable(false); c.setAlignmentX(0f);
            c.setFont(c.getFont().deriveFont(14f));
            c.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
            p.add(c);
        }
        nightBox.addActionListener(e -> host.setNight(nightBox.isSelected()));
        advBox.addActionListener(e -> host.setAdvanced(advBox.isSelected()));
        p.add(Box.createVerticalStrut(14));
        JButton clr = new JButton("Clear recent documents");
        clr.setFocusable(false);
        clr.setAlignmentX(0f);
        clr.addActionListener(e -> { Prefs.clearRecents(); fillRecents(); });
        p.add(clr);
        if (FileAssoc.supported()) {
            p.add(Box.createVerticalStrut(10));
            JButton reg = new JButton("Add File Viewer to the \"Open with\" list for PDF files");
            reg.setFocusable(false);
            reg.setAlignmentX(0f);
            reg.addActionListener(e -> {
                String err = FileAssoc.register();
                JOptionPane.showMessageDialog(this, err == null ? "Done. Right-click a PDF > Open with > File Viewer.\nTo make it the default, choose \"Always use this app\"." : "Could not register: " + err,
                        "File Viewer", err == null ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
            });
            p.add(reg);
        }
        p.add(Box.createVerticalGlue());
        return p;
    }
}
