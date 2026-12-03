package com.elena.fileviewer;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import javax.swing.*;

/** Riben gaya Nitro Pro (tema biru): bar akses pantas, tab (FILE / HOME / EDIT / HELP) dan kumpulan butang. */
final class Ribbon extends JPanel {
    static final Color BLUE = new Color(0x1565C0);
    static final Color BLUE_DARK = new Color(0x0D47A1);
    static final Color BLUE_LIGHT = new Color(0xD6E6F8);
    static final Color BG = new Color(0xF3F6FA);
    static final Color LINE = new Color(0xC5D0DC);

    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final JPanel tabRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    private final ButtonGroup group = new ButtonGroup();
    private final List<JToggleButton> tabs = new ArrayList<>();
    private JToggleButton lastSel;

    Ribbon(JComponent quick, Runnable onFile) {
        super(new BorderLayout());
        setBackground(Color.WHITE);
        JPanel north = new JPanel(new BorderLayout());
        north.setBackground(new Color(0xE8EEF5));
        north.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE));
        quick.setOpaque(false);
        north.add(quick, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        JPanel mid = new JPanel(new BorderLayout());
        mid.setBackground(Color.WHITE);
        tabRow.setBackground(Color.WHITE);
        JButton file = new JButton("FILE");
        file.setFocusable(false);
        file.setFont(file.getFont().deriveFont(Font.BOLD, 12f));
        file.setForeground(Color.WHITE);
        file.setBackground(BLUE);
        file.setOpaque(true);
        file.setBorder(BorderFactory.createEmptyBorder(6, 22, 6, 22));
        file.setContentAreaFilled(false);
        file.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        file.setUI(new javax.swing.plaf.basic.BasicButtonUI() {
            @Override public void paint(Graphics g, JComponent c) {
                AbstractButton b = (AbstractButton) c;
                g.setColor(b.getModel().isRollover() || b.getModel().isPressed() ? BLUE_DARK : BLUE);
                g.fillRect(0, 0, c.getWidth(), c.getHeight());
                super.paint(g, c);
            }
        });
        file.addActionListener(e -> onFile.run());
        tabRow.add(file);
        mid.add(tabRow, BorderLayout.WEST);
        JPanel stack = new JPanel(new BorderLayout());
        stack.add(mid, BorderLayout.NORTH);
        body.setBackground(BG);
        body.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, LINE));
        stack.add(body, BorderLayout.CENTER);
        add(stack, BorderLayout.CENTER);
    }

    void addTab(String name, JComponent content) {
        JToggleButton t = new JToggleButton(name) {
            @Override protected void paintComponent(Graphics g) {
                if (isSelected()) {
                    g.setColor(BG);
                    g.fillRect(0, 0, getWidth(), getHeight());
                    g.setColor(BLUE);
                    g.fillRect(0, 0, getWidth(), 3);
                } else if (getModel().isRollover()) {
                    g.setColor(new Color(0xEEF3F9));
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
                super.paintComponent(g);
            }
        };
        t.setFocusable(false);
        t.setContentAreaFilled(false);
        t.setOpaque(false);
        t.setFont(t.getFont().deriveFont(Font.BOLD, 12f));
        t.setForeground(new Color(0x37474F));
        t.setBorder(BorderFactory.createEmptyBorder(6, 20, 6, 20));
        t.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        t.setRolloverEnabled(true);
        t.addItemListener(e -> { t.setForeground(t.isSelected() ? BLUE_DARK : new Color(0x37474F)); });
        t.addActionListener(e -> {
            if (t == lastSel && body.isVisible()) {
                body.setVisible(false);          // klik tab aktif sekali lagi: sembunyi riben
            } else {
                body.setVisible(true);
                cards.show(body, name);
                lastSel = t;
            }
            revalidate();
        });
        group.add(t);
        tabs.add(t);
        tabRow.add(t);
        content.setBackground(BG);
        body.add(content, name);
        if (tabs.size() == 1) { t.setSelected(true); cards.show(body, name); lastSel = t; }
    }

    /** Sembunyikan riben (tiada tab aktif) sehingga pengguna menekan tab. */
    void collapse() { group.clearSelection(); body.setVisible(false); lastSel = null; revalidate(); }

    void select(String name) {
        for (JToggleButton t : tabs) if (t.getText().equals(name)) { t.setSelected(true); body.setVisible(true); cards.show(body, name); lastSel = t; }
    }

    // ------------------------------------------------------------------ pembina

    /** Kandungan satu tab: kumpulan disusun mendatar. */
    static JPanel strip(JComponent... groups) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        p.setBackground(BG);
        for (JComponent g : groups) p.add(g);
        return p;
    }

    static JPanel group(String title, JComponent... items) {
        JPanel g = new JPanel(new BorderLayout());
        g.setBackground(BG);
        g.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, LINE));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 4));
        row.setBackground(BG);
        for (JComponent c : items) row.add(c);
        g.add(row, BorderLayout.CENTER);
        JLabel l = new JLabel(title, SwingConstants.CENTER);
        l.setFont(l.getFont().deriveFont(Font.PLAIN, 11f));
        l.setForeground(new Color(0x607D8B));
        l.setBorder(BorderFactory.createEmptyBorder(0, 0, 3, 0));
        g.add(l, BorderLayout.SOUTH);
        return g;
    }

    /** Grid kecil (r baris) untuk butang ikon kecil. */
    static JPanel grid(int rows, JComponent... items) {
        JPanel p = new JPanel(new GridLayout(rows, 0, 1, 1));
        p.setBackground(BG);
        for (JComponent c : items) p.add(c);
        return p;
    }

    static JComponent gap(int h) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setPreferredSize(new Dimension(1, h));
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, h));
        return p;
    }

    static JPanel column(JComponent... items) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(BG);
        for (JComponent c : items) { ((JComponent) c).setAlignmentX(0f); p.add(c); p.add(Box.createVerticalStrut(2)); }
        return p;
    }

    private static void paintBg(Graphics g, AbstractButton b, boolean toggleOn) {
        ButtonModel m = b.getModel();
        if (!b.isEnabled()) return;
        if (toggleOn || m.isPressed() || m.isRollover()) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(m.isPressed() ? new Color(0xA9C8EE) : toggleOn ? new Color(0xBBD5F3) : BLUE_LIGHT);
            g2.fillRoundRect(0, 0, b.getWidth() - 1, b.getHeight() - 1, 6, 6);
            if (toggleOn) { g2.setColor(new Color(0x7FA8DA)); g2.drawRoundRect(0, 0, b.getWidth() - 1, b.getHeight() - 1, 6, 6); }
            g2.dispose();
        }
    }

    private static void style(AbstractButton b, String text, String icon, int size, boolean large) {
        b.setFocusable(false);
        b.setOpaque(false);
        b.setContentAreaFilled(false);
        b.setRolloverEnabled(true);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setIcon(Icons.of(icon, size));
        b.setDisabledIcon(Icons.of(icon, size, true));
        b.setFont(b.getFont().deriveFont(Font.PLAIN, 11.5f));
        b.setForeground(new Color(0x263238));
        if (large) {
            b.setText("<html><center>" + text.replace("\n", "<br>") + "</center></html>");
            b.setVerticalTextPosition(SwingConstants.BOTTOM);
            b.setHorizontalTextPosition(SwingConstants.CENTER);
            b.setBorder(BorderFactory.createEmptyBorder(4, 8, 3, 8));
            b.setPreferredSize(new Dimension(Math.max(58, b.getPreferredSize().width), 68));
        } else {
            b.setText(text.isEmpty() ? null : text);
            b.setToolTipText(text.isEmpty() ? null : text);
            b.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.setIconTextGap(5);
        }
    }

    static JButton large(String text, String icon, ActionListener a) {
        JButton b = new JButton() {
            @Override protected void paintComponent(Graphics g) { paintBg(g, this, false); super.paintComponent(g); }
        };
        style(b, text, icon, 32, true);
        if (a != null) b.addActionListener(a);
        return b;
    }

    static JToggleButton largeToggle(String text, String icon, ActionListener a) {
        JToggleButton b = new JToggleButton() {
            @Override protected void paintComponent(Graphics g) { paintBg(g, this, isSelected()); super.paintComponent(g); }
        };
        style(b, text, icon, 32, true);
        if (a != null) b.addActionListener(a);
        return b;
    }

    /** Butang kecil: ikon sahaja (teks jadi tooltip) atau ikon + teks. */
    static JButton small(String text, String icon, boolean withText, ActionListener a) {
        JButton b = new JButton() {
            @Override protected void paintComponent(Graphics g) { paintBg(g, this, false); super.paintComponent(g); }
        };
        style(b, withText ? text : "", icon, 20, false);
        if (!withText) b.setToolTipText(text);
        if (a != null) b.addActionListener(a);
        return b;
    }

    static JToggleButton smallToggle(String text, String icon, boolean withText, ActionListener a) {
        JToggleButton b = new JToggleButton() {
            @Override protected void paintComponent(Graphics g) { paintBg(g, this, isSelected()); super.paintComponent(g); }
        };
        style(b, withText ? text : "", icon, 20, false);
        if (!withText) b.setToolTipText(text);
        if (a != null) b.addActionListener(a);
        return b;
    }
}
