package com.elena.fileviewer;

import com.elena.fileviewer.EditorLayer.Tool;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.io.File;
import java.net.URL;
import java.util.List;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.apache.pdfbox.pdmodel.PDDocument;

/** Tetingkap utama File Viewer untuk Windows (PDF: baca, sunting, organize). */
public final class AppFrame extends JFrame {
    static final Color BLUE = new Color(0x1565C0);

    private final DocView view = new DocView();
    private final JScrollPane scroll = new JScrollPane(view);
    private final EditorLayer editor = new EditorLayer(view);
    private final Engine engine = new Engine();
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JPanel recentsPanel = new JPanel();
    private final JLabel status = new JLabel(" ");
    private final JLabel pageLabel = new JLabel(" ");
    private final JLabel zoomLabel = new JLabel(" ");
    private final JToolBar editBar = new JToolBar();
    private final JToggleButton editToggle = new JToggleButton("Edit");
    private final JButton undoBtn = new JButton("Undo"), redoBtn = new JButton("Redo");
    private final JCheckBoxMenuItem nightItem = new JCheckBoxMenuItem("Night mode");
    private final JMenu recentMenu = new JMenu("Open recent");
    private final Action undoAct, redoAct, saveAct, saveCopyAct, rotateAct, deleteAct;
    private final Timer pageTimer;
    private final JButton colorBtn = new JButton("  ");
    private final JSpinner sizeSpin = new JSpinner(new SpinnerNumberModel(14, 4, 200, 1));
    private final JComboBox<String> fontBox = new JComboBox<>(new String[]{"Sans", "Serif", "Mono"});
    private final JToggleButton boldBtn = new JToggleButton("B"), italicBtn = new JToggleButton("I");
    private final JSpinner strokeSpin = new JSpinner(new SpinnerNumberModel(2.0, 0.5, 30.0, 0.5));
    private final JToggleButton simpleBtn = new JToggleButton("Simple"), advBtn = new JToggleButton("Advanced");
    private JRadioButtonMenuItem simpleItem, advItem;
    private final JLabel modeLabel = new JLabel(" Mode: ");
    private final java.util.Map<Tool, JToggleButton> toolButtons = new java.util.EnumMap<>(Tool.class);
    private File current;
    private boolean syncing;

    public AppFrame() {
        super("File Viewer");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1100, 800);
        setLocationRelativeTo(null);
        URL icon = AppFrame.class.getResource("/icon.png");
        if (icon != null) setIconImage(new ImageIcon(icon).getImage());

        undoAct = act("Undo", KeyEvent.VK_Z, e -> { if (editor.undo()) updateUi(); });
        redoAct = act("Redo", KeyEvent.VK_Y, e -> { if (editor.redo()) updateUi(); });
        saveAct = act("Save", KeyEvent.VK_S, e -> save(false));
        saveCopyAct = act("Save a copy…", -KeyEvent.VK_S, e -> save(true));
        rotateAct = act("Rotate page view", KeyEvent.VK_R, e -> view.setRotation(view.rotation() + 90));
        deleteAct = act("Delete selected", 0, e -> editor.deleteSelected());

        buildMenu();
        buildUi();

        pageTimer = new Timer(120, e -> refreshStatus());
        pageTimer.start();
        scroll.getVerticalScrollBar().addAdjustmentListener(e -> refreshStatus());
        view.onLayoutChanged = () -> { editor.relayout(); refreshStatus(); };
        view.onZoomChanged = this::refreshStatus;
        editor.onChange = this::updateUi;
        editor.onStatus = s -> status.setText(s);

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { if (confirmDiscard("exit")) { view.close(); engine.close(); dispose(); System.exit(0); } }
        });
        setTransferHandler(new TransferHandler() {
            @Override public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor); }

            @Override @SuppressWarnings("unchecked") public boolean importData(TransferSupport s) {
                try {
                    List<File> fs = (List<File>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    for (File f : fs) if (f.getName().toLowerCase().endsWith(".pdf")) { openFile(f, true); return true; }
                } catch (Exception ignored) {}
                return false;
            }
        });
        view.setNight(Prefs.night());
        nightItem.setSelected(Prefs.night());
        setAdvanced(Prefs.advanced());
        rebuildRecents();
        updateUi();
    }

    // ------------------------------------------------------------------ UI

    private Action act(String name, int key, java.util.function.Consumer<ActionEvent> run) {
        AbstractAction a = new AbstractAction(name) {
            @Override public void actionPerformed(ActionEvent e) { run.accept(e); }
        };
        if (key > 0) a.putValue(Action.ACCELERATOR_KEY, KeyStroke.getKeyStroke(key, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        else if (key < 0) a.putValue(Action.ACCELERATOR_KEY, KeyStroke.getKeyStroke(-key, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | InputEvent.SHIFT_DOWN_MASK));
        return a;
    }

    private JMenuItem item(String text, int key, java.util.function.Consumer<ActionEvent> run) { return new JMenuItem(act(text, key, run)); }

    private void buildMenu() {
        JMenuBar mb = new JMenuBar();
        JMenu file = new JMenu("File");
        file.add(item("Open…", KeyEvent.VK_O, e -> chooseAndOpen()));
        file.add(recentMenu);
        file.addSeparator();
        file.add(new JMenuItem(saveAct));
        file.add(new JMenuItem(saveCopyAct));
        file.addSeparator();
        file.add(item("Show in folder", 0, e -> { if (current != null) try { ToolDialogs.reveal(current); } catch (Exception ex) { ToolDialogs.error(this, "Show in folder", ex); } }));
        file.add(item("Close document", KeyEvent.VK_W, e -> closeDoc()));
        file.addSeparator();
        file.add(item("Exit", 0, e -> dispatchEvent(new WindowEvent(this, WindowEvent.WINDOW_CLOSING))));
        mb.add(file);

        JMenu edit = new JMenu("Edit");
        edit.add(new JMenuItem(undoAct));
        edit.add(new JMenuItem(redoAct));
        edit.addSeparator();
        JCheckBoxMenuItem em = new JCheckBoxMenuItem("Edit mode");
        em.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_E, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        em.addActionListener(e -> setEditMode(em.isSelected()));
        editToggle.addActionListener(e -> { em.setSelected(editToggle.isSelected()); setEditMode(editToggle.isSelected()); });
        edit.add(em);
        simpleItem = new JRadioButtonMenuItem("Simple mode (click text to retype)");
        advItem = new JRadioButtonMenuItem("Advanced mode (blocks, objects, lines, tables)");
        ButtonGroup mgm = new ButtonGroup();
        mgm.add(simpleItem); mgm.add(advItem);
        simpleItem.addActionListener(e -> setAdvanced(false));
        advItem.addActionListener(e -> setAdvanced(true));
        edit.add(simpleItem);
        edit.add(advItem);
        edit.add(new JMenuItem(deleteAct));
        edit.putClientProperty("editItem", em);
        mb.add(edit);
        this.editMenuItem = em;

        JMenu org = new JMenu("Organize");
        org.add(item("Organize pages…", 0, e -> organize()));
        org.addSeparator();
        org.add(item("Merge PDFs…", 0, e -> merge()));
        org.add(item("Split PDF…", 0, e -> { if (need()) { if (!confirmSaved()) return; ToolDialogs.split(this, current, view.pageCount()); } }));
        org.add(item("Extract pages…", 0, e -> removeExtract(true)));
        org.add(item("Remove pages…", 0, e -> removeExtract(false)));
        mb.add(org);

        JMenu viewM = new JMenu("View");
        viewM.add(item("Zoom in", KeyEvent.VK_EQUALS, e -> view.setZoom(view.zoom() * 1.25f, null)));
        viewM.add(item("Zoom out", KeyEvent.VK_MINUS, e -> view.setZoom(view.zoom() / 1.25f, null)));
        viewM.add(item("Fit width", KeyEvent.VK_0, e -> view.fitWidth()));
        viewM.add(item("Actual size (100%)", KeyEvent.VK_1, e -> view.setZoom(1f, null)));
        viewM.addSeparator();
        viewM.add(item("Go to page…", KeyEvent.VK_G, e -> goTo()));
        viewM.add(new JMenuItem(rotateAct));
        nightItem.addActionListener(e -> { view.setNight(nightItem.isSelected()); Prefs.setNight(nightItem.isSelected()); });
        viewM.add(nightItem);
        mb.add(viewM);

        JMenu help = new JMenu("Help");
        help.add(item("Check for updates…", 0, e -> checkUpdates(true)));
        help.add(item("About File Viewer", 0, e -> JOptionPane.showMessageDialog(this,
                "File Viewer " + Updater.currentVersion() + "\nPDF viewer, editor and organizer for Windows.\n\nFiles you open are never uploaded anywhere.",
                "About", JOptionPane.INFORMATION_MESSAGE)));
        mb.add(help);
        setJMenuBar(mb);
    }

    private JCheckBoxMenuItem editMenuItem;

    private void buildUi() {
        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        tb.add(tbtn("Open", e -> chooseAndOpen()));
        tb.add(tbtn("Save", e -> save(false)));
        tb.addSeparator();
        tb.add(tbtn("−", e -> view.setZoom(view.zoom() / 1.25f, null)));
        tb.add(zoomLabel);
        tb.add(tbtn("+", e -> view.setZoom(view.zoom() * 1.25f, null)));
        tb.add(tbtn("Fit width", e -> view.fitWidth()));
        tb.add(tbtn("Rotate", e -> rotateAct.actionPerformed(e)));
        tb.addSeparator();
        tb.add(tbtn("◀", e -> view.goToPage(Math.max(0, view.currentPage() - 1))));
        tb.add(pageLabel);
        tb.add(tbtn("▶", e -> view.goToPage(Math.min(view.pageCount() - 1, view.currentPage() + 1))));
        tb.addSeparator();
        editToggle.setFocusable(false);
        tb.add(editToggle);
        undoBtn.addActionListener(e -> undoAct.actionPerformed(e));
        redoBtn.addActionListener(e -> redoAct.actionPerformed(e));
        undoBtn.setFocusable(false); redoBtn.setFocusable(false);
        tb.add(undoBtn);
        tb.add(redoBtn);
        tb.addSeparator();
        modeLabel.setVisible(false); simpleBtn.setVisible(false); advBtn.setVisible(false);
        tb.add(modeLabel);
        tb.add(simpleBtn);
        tb.add(advBtn);
        tb.add(Box.createHorizontalGlue());

        buildEditBar();
        JPanel north = new JPanel(new BorderLayout());
        north.add(tb, BorderLayout.NORTH);
        north.add(editBar, BorderLayout.SOUTH);

        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.setBorder(null);
        center.add(buildWelcome(), "welcome");
        center.add(scroll, "doc");

        JPanel sb = new JPanel(new BorderLayout());
        sb.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        sb.add(status, BorderLayout.CENTER);
        setLayout(new BorderLayout());
        add(north, BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        add(sb, BorderLayout.SOUTH);
    }

    private JButton tbtn(String t, ActionListener a) {
        JButton b = new JButton(t);
        b.setFocusable(false);
        b.addActionListener(a);
        return b;
    }

    private void buildEditBar() {
        editBar.setFloatable(false);
        ButtonGroup mg = new ButtonGroup();
        simpleBtn.setFocusable(false); advBtn.setFocusable(false);
        simpleBtn.setToolTipText("Simple: click any text and retype it directly.");
        advBtn.setToolTipText("Advanced: select whole text blocks, move and resize text, pictures, lines and tables.");
        mg.add(simpleBtn); mg.add(advBtn);
        simpleBtn.addActionListener(e -> setAdvanced(false));
        advBtn.addActionListener(e -> setAdvanced(true));
        ButtonGroup g = new ButtonGroup();
        Object[][] tools = {
                {Tool.SELECT, "Select / edit text"}, {Tool.TEXT, "Add text"}, {Tool.PEN, "Pen"}, {Tool.HIGHLIGHT, "Highlight"},
                {Tool.RECT, "Rectangle"}, {Tool.ELLIPSE, "Ellipse"}, {Tool.LINE, "Line"}, {Tool.ARROW, "Arrow"},
                {Tool.WHITEOUT, "Whiteout"}, {Tool.IMAGE, "Image"}, {Tool.TABLE, "Table"}};
        for (Object[] t : tools) {
            JToggleButton b = new JToggleButton((String) t[1]);
            b.setFocusable(false);
            final Tool tool = (Tool) t[0];
            b.addActionListener(e -> { editor.setTool(tool); updateStyleControls(); });
            g.add(b);
            editBar.add(b);
            toolButtons.put(tool, b);
        }
        toolButtons.get(Tool.SELECT).setSelected(true);
        editBar.addSeparator();
        colorBtn.setFocusable(false);
        colorBtn.setBackground(new Color(editor.color));
        colorBtn.setOpaque(true);
        colorBtn.setToolTipText("Colour");
        colorBtn.addActionListener(e -> {
            Color c = JColorChooser.showDialog(this, "Choose colour", new Color(editor.color));
            if (c != null) { editor.color = Geom.rgb(c.getRed(), c.getGreen(), c.getBlue()); colorBtn.setBackground(c); editor.applyStyle(); }
        });
        editBar.add(new JLabel(" Colour "));
        editBar.add(colorBtn);
        editBar.add(new JLabel("  Size "));
        sizeSpin.setMaximumSize(new Dimension(60, 28));
        sizeSpin.addChangeListener(e -> { if (!syncing) { editor.fontSize = ((Number) sizeSpin.getValue()).floatValue(); editor.applyStyle(); } });
        editBar.add(sizeSpin);
        fontBox.setMaximumSize(new Dimension(80, 28));
        fontBox.addActionListener(e -> { if (!syncing) { editor.family = fontBox.getSelectedIndex(); editor.applyStyle(); } });
        editBar.add(fontBox);
        boldBtn.setFocusable(false); italicBtn.setFocusable(false);
        boldBtn.setFont(boldBtn.getFont().deriveFont(Font.BOLD));
        italicBtn.setFont(italicBtn.getFont().deriveFont(Font.ITALIC));
        boldBtn.addActionListener(e -> { editor.bold = boldBtn.isSelected(); editor.applyStyle(); });
        italicBtn.addActionListener(e -> { editor.italic = italicBtn.isSelected(); editor.applyStyle(); });
        editBar.add(boldBtn);
        editBar.add(italicBtn);
        editBar.add(new JLabel("  Line "));
        strokeSpin.setMaximumSize(new Dimension(60, 28));
        strokeSpin.addChangeListener(e -> { if (!syncing) { editor.strokeWidth = ((Number) strokeSpin.getValue()).floatValue(); editor.applyStyle(); } });
        editBar.add(strokeSpin);
        editBar.add(Box.createHorizontalStrut(8));
        JButton del = tbtn("Delete", e -> editor.deleteSelected());
        editBar.add(del);
        editBar.setVisible(false);
    }

    private void updateStyleControls() {
        syncing = true;
        if (editor.selection() instanceof Items.TextItem) {
            Items.TextItem t = (Items.TextItem) editor.selection();
            sizeSpin.setValue(Math.round(t.size));
            fontBox.setSelectedIndex(Math.max(0, Math.min(2, t.family)));
            boldBtn.setSelected(t.bold);
            italicBtn.setSelected(t.italic);
            colorBtn.setBackground(new Color(t.color));
            editor.color = t.color; editor.fontSize = t.size; editor.family = t.family; editor.bold = t.bold; editor.italic = t.italic;
        }
        syncing = false;
    }

    private JComponent buildWelcome() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(new Color(0xF4F6F8));
        JPanel box = new JPanel();
        box.setOpaque(false);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        JLabel title = new JLabel("File Viewer");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 34f));
        title.setForeground(BLUE);
        title.setAlignmentX(0f);
        JLabel sub = new JLabel("Open a PDF to read, edit text in place, or organize pages.");
        sub.setAlignmentX(0f);
        JButton open = new JButton("Open PDF…");
        open.setBackground(BLUE);
        open.setForeground(Color.WHITE);
        open.setFocusPainted(false);
        open.setAlignmentX(0f);
        open.addActionListener(e -> chooseAndOpen());
        JLabel hint = new JLabel("…or drag a PDF into this window");
        hint.setForeground(Color.GRAY);
        hint.setAlignmentX(0f);
        JLabel rl = new JLabel("Recent files");
        rl.setFont(rl.getFont().deriveFont(Font.BOLD, 14f));
        rl.setAlignmentX(0f);
        recentsPanel.setOpaque(false);
        recentsPanel.setLayout(new BoxLayout(recentsPanel, BoxLayout.Y_AXIS));
        recentsPanel.setAlignmentX(0f);
        box.add(title);
        box.add(Box.createVerticalStrut(4));
        box.add(sub);
        box.add(Box.createVerticalStrut(18));
        box.add(open);
        box.add(Box.createVerticalStrut(4));
        box.add(hint);
        box.add(Box.createVerticalStrut(26));
        box.add(rl);
        box.add(Box.createVerticalStrut(6));
        box.add(recentsPanel);
        p.add(box);
        return p;
    }

    private void rebuildRecents() {
        recentsPanel.removeAll();
        recentMenu.removeAll();
        List<Prefs.Recent> rs = Prefs.recents();
        int shown = 0;
        for (Prefs.Recent r : rs) {
            File f = new File(r.path);
            if (!f.isFile()) continue;
            if (shown++ < 8) {
                JButton b = new JButton("<html><b>" + esc(r.name()) + "</b><br><font color=gray size=2>" + esc(f.getParent() == null ? "" : f.getParent()) + "</font></html>");
                b.setHorizontalAlignment(SwingConstants.LEFT);
                b.setBorderPainted(false);
                b.setContentAreaFilled(false);
                b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                b.setAlignmentX(0f);
                b.addActionListener(e -> openFile(f, true));
                recentsPanel.add(b);
            }
            JMenuItem mi = new JMenuItem(r.name());
            mi.setToolTipText(r.path);
            mi.addActionListener(e -> openFile(f, true));
            recentMenu.add(mi);
        }
        if (shown == 0) {
            JLabel none = new JLabel("No recent files yet");
            none.setForeground(Color.GRAY);
            recentsPanel.add(none);
            recentMenu.add(new JMenuItem("(empty)")).setEnabled(false);
        } else {
            recentMenu.addSeparator();
            JMenuItem clr = new JMenuItem("Clear list");
            clr.addActionListener(e -> { Prefs.clearRecents(); rebuildRecents(); });
            recentMenu.add(clr);
        }
        recentsPanel.revalidate();
        recentsPanel.repaint();
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    // ------------------------------------------------------------------ Status

    private void refreshStatus() {
        boolean has = view.hasDoc();
        pageLabel.setText(has ? "  Page " + (view.currentPage() + 1) + " / " + view.pageCount() + "  " : " ");
        zoomLabel.setText(has ? " " + Math.round(view.zoom() * 100) + "% " : " ");
        if (has && current != null) {
            Prefs.touch(current.getAbsolutePath(), view.currentPage());
        }
    }

    private void updateUi() {
        boolean has = view.hasDoc();
        boolean dirty = editor.dirty();
        undoAct.setEnabled(has && editor.canUndo());
        redoAct.setEnabled(has && editor.canRedo());
        undoBtn.setEnabled(undoAct.isEnabled());
        redoBtn.setEnabled(redoAct.isEnabled());
        saveAct.setEnabled(has && dirty);
        saveCopyAct.setEnabled(has);
        rotateAct.setEnabled(has && !editor.enabled);
        deleteAct.setEnabled(has && editor.enabled);
        editToggle.setEnabled(has);
        editBar.setVisible(has && editor.enabled);
        modeLabel.setVisible(has && editor.enabled); simpleBtn.setVisible(has && editor.enabled); advBtn.setVisible(has && editor.enabled);
        setTitle((current == null ? "File Viewer" : (dirty ? "• " : "") + current.getName() + " – File Viewer"));
        if (has) status.setText(current.getAbsolutePath() + (dirty ? "   (unsaved changes)" : ""));
        else status.setText("Ready");
        updateStyleControls();
    }

    // ------------------------------------------------------------------ Fail

    private void chooseAndOpen() {
        JFileChooser fc = new JFileChooser(Prefs.lastDir());
        fc.setFileFilter(new FileNameExtensionFilter("PDF files (*.pdf)", "pdf"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) openFile(fc.getSelectedFile(), true);
    }

    public void openFile(File f, boolean askDiscard) {
        if (askDiscard && !confirmDiscard("open another file")) return;
        try {
            PDDocument d = Pdf.load(f);
            if (d.getNumberOfPages() == 0) { d.close(); throw new java.io.IOException("This PDF has no pages."); }
            int resume = Prefs.lastPage(f.getAbsolutePath());
            current = f;
            Prefs.setLastDir(f);
            editor.setEnabled(false);
            editMenuItem.setSelected(false);
            editToggle.setSelected(false);
            view.setDocument(d);
            engine.open(f);
            editor.begin(engine);
            cards.show(center, "doc");
            Prefs.touch(f.getAbsolutePath(), resume);
            rebuildRecents();
            updateUi();
            SwingUtilities.invokeLater(() -> {
                view.fitWidth();
                SwingUtilities.invokeLater(() -> { if (resume > 0 && resume < view.pageCount()) view.goToPage(resume); });
            });
        } catch (Exception e) {
            Prefs.remove(f.getAbsolutePath());
            rebuildRecents();
            ToolDialogs.error(this, "Open PDF", new Exception("Could not open " + f.getName() + ".\n" + (e.getMessage() == null ? e.toString() : e.getMessage())));
        }
    }

    private void closeDoc() {
        if (!confirmDiscard("close this document")) return;
        view.close();
        engine.close();
        editor.reset();
        editor.setEnabled(false);
        editMenuItem.setSelected(false);
        editToggle.setSelected(false);
        current = null;
        cards.show(center, "welcome");
        rebuildRecents();
        updateUi();
    }

    private boolean confirmDiscard(String what) {
        if (!editor.dirty()) return true;
        editor.commitEdit();
        int r = JOptionPane.showConfirmDialog(this, "Save your changes to " + current.getName() + " before you " + what + "?", "Unsaved changes", JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (r == JOptionPane.CANCEL_OPTION || r == JOptionPane.CLOSED_OPTION) return false;
        if (r == JOptionPane.YES_OPTION) return save(false);
        return true;
    }

    /** Pastikan fail di cakera sepadan dengan apa yang dipaparkan (untuk operasi yang berasaskan fail). */
    private boolean confirmSaved() {
        if (!editor.dirty()) return true;
        int r = JOptionPane.showConfirmDialog(this, "You have unsaved edits. Save them first so this tool uses them?", "Unsaved changes", JOptionPane.YES_NO_CANCEL_OPTION);
        if (r == JOptionPane.CANCEL_OPTION || r == JOptionPane.CLOSED_OPTION) return false;
        if (r == JOptionPane.YES_OPTION) return save(false);
        return true;
    }

    private boolean need() {
        if (!view.hasDoc()) { JOptionPane.showMessageDialog(this, "Open a PDF first.", "File Viewer", JOptionPane.INFORMATION_MESSAGE); return false; }
        return true;
    }

    /** @param copy true = simpan salinan (fail asal tidak diubah). */
    private boolean save(boolean copy) {
        if (!view.hasDoc()) return false;
        editor.commitEdit();
        File dst = current;
        if (copy) {
            dst = ToolDialogs.chooseSave(this, "Save a copy", ToolDialogs.suggest(current, "_edited"));
            if (dst == null) return false;
        } else if (!editor.dirty()) return true;
        else if (JOptionPane.showConfirmDialog(this, "Replace " + current.getName() + " with the edited version?\n(\"Save a copy\" keeps the original.)", "Save", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return false;
        final File src = current;
        final java.util.List<Items.Item> items = editor.model().effective();
        final File target = dst;
        try {
            if (target.equals(src)) {
                ToolDialogs.writeAtomic(target, out -> engine.applyEdits(src, out, items));
                openFile(target, false);
            } else {
                ToolDialogs.writeAtomic(target, out -> engine.applyEdits(src, out, items));
                int r = JOptionPane.showConfirmDialog(this, "Saved " + target.getName() + ".\nOpen the copy now?", "Save a copy", JOptionPane.YES_NO_OPTION);
                if (r == JOptionPane.YES_OPTION) openFile(target, false);
            }
            status.setText("Saved " + target.getAbsolutePath());
            return true;
        } catch (Exception e) {
            ToolDialogs.error(this, "Save", e);
            return false;
        }
    }

    // ------------------------------------------------------------------ Mod suntingan & alat

    private void setAdvanced(boolean adv) {
        editor.setAdvanced(adv);
        Prefs.setAdvanced(adv);
        simpleBtn.setSelected(!adv);
        advBtn.setSelected(adv);
        if (simpleItem != null) { simpleItem.setSelected(!adv); advItem.setSelected(adv); }
        toolButtons.get(Tool.SELECT).setText(adv ? "Select / move" : "Select / edit text");
        if (editor.enabled) status.setText(adv
                ? "Advanced: click text to select its block, double-click to edit; drag empty space to select a region."
                : "Simple: click any text to retype it.");
    }

    private void setEditMode(boolean on) {
        if (!need()) { editToggle.setSelected(false); editMenuItem.setSelected(false); return; }
        if (on && view.rotation() != 0) view.setRotation(0);
        editor.setEnabled(on);
        editToggle.setSelected(on);
        editMenuItem.setSelected(on);
        updateUi();
    }

    private void goTo() {
        if (!need()) return;
        String s = JOptionPane.showInputDialog(this, "Go to page (1-" + view.pageCount() + "):", String.valueOf(view.currentPage() + 1));
        if (s == null) return;
        try {
            int n = Integer.parseInt(s.trim());
            if (n < 1 || n > view.pageCount()) throw new NumberFormatException();
            view.goToPage(n - 1);
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(this, "Enter a number from 1 to " + view.pageCount() + ".", "Go to page", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void afterTool(File result) {
        if (result == null) return;
        int r = JOptionPane.showConfirmDialog(this, "Saved " + result.getName() + ".\nOpen it now?", "Done", JOptionPane.YES_NO_OPTION);
        if (r == JOptionPane.YES_OPTION) openFile(result, true);
    }

    private void organize() {
        if (!need() || !confirmSaved()) return;
        afterTool(ToolDialogs.organize(this, current, view.pageCount()));
    }

    private void merge() {
        if (view.hasDoc() && !confirmSaved()) return;
        afterTool(ToolDialogs.merge(this, current));
    }

    private void removeExtract(boolean extract) {
        if (!need() || !confirmSaved()) return;
        afterTool(ToolDialogs.removeOrExtract(this, current, view.pageCount(), extract));
    }

    // ------------------------------------------------------------------ Kemas kini

    private void checkUpdates(boolean verbose) {
        status.setText("Checking for updates…");
        new SwingWorker<Updater.Info, Void>() {
            @Override protected Updater.Info doInBackground() throws Exception { return Updater.check(); }

            @Override protected void done() {
                try {
                    Updater.Info info = get();
                    status.setText("Ready");
                    if (!info.newer) {
                        if (verbose) JOptionPane.showMessageDialog(AppFrame.this, "You have the latest version (" + Updater.currentVersion() + ").", "Updates", JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    if (info.url == null) {
                        JOptionPane.showMessageDialog(AppFrame.this, "Version " + info.tag + " exists, but it has no Windows download yet.", "Updates", JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    int r = JOptionPane.showConfirmDialog(AppFrame.this, "Version " + info.tag + " is available (you have " + Updater.currentVersion() + ").\nDownload " + info.assetName + " now?", "Update available", JOptionPane.YES_NO_OPTION);
                    if (r == JOptionPane.YES_OPTION) download(info);
                } catch (Exception e) {
                    status.setText("Ready");
                    if (verbose) JOptionPane.showMessageDialog(AppFrame.this, "Could not check for updates.\n" + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()), "Updates", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    private void download(Updater.Info info) {
        JProgressBar pb = new JProgressBar(0, 100);
        pb.setStringPainted(true);
        JDialog dlg = new JDialog(this, "Downloading " + info.assetName, false);
        dlg.add(pb);
        dlg.setSize(380, 80);
        dlg.setLocationRelativeTo(this);
        dlg.setVisible(true);
        new SwingWorker<File, Integer>() {
            @Override protected File doInBackground() throws Exception { return Updater.download(info, p -> publish(p)); }

            @Override protected void process(List<Integer> ch) { pb.setValue(ch.get(ch.size() - 1)); }

            @Override protected void done() {
                dlg.dispose();
                File f;
                try {
                    f = get();
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(AppFrame.this, "Download failed.\n" + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()), "Update", JOptionPane.ERROR_MESSAGE);
                    return;
                }
                try {
                    if (f.getName().toLowerCase().endsWith(".exe")) {
                        int r = JOptionPane.showConfirmDialog(AppFrame.this, "Downloaded to\n" + f.getAbsolutePath() + "\n\nClose File Viewer and run the installer now?", "Update", JOptionPane.YES_NO_OPTION);
                        if (r == JOptionPane.YES_OPTION && confirmDiscard("update")) { ToolDialogs.openPath(f); System.exit(0); }
                    } else {
                        JOptionPane.showMessageDialog(AppFrame.this, "Downloaded to " + f.getAbsolutePath() + "\nExtract it and run the new File Viewer.", "Update", JOptionPane.INFORMATION_MESSAGE);
                        ToolDialogs.reveal(f);
                    }
                } catch (Exception e) {
                    try { ToolDialogs.reveal(f); } catch (Exception ignored) {}
                    JOptionPane.showMessageDialog(AppFrame.this, "The update was downloaded, but it could not be started automatically.\nRun it yourself from:\n" + f.getAbsolutePath(), "Update", JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }
}
