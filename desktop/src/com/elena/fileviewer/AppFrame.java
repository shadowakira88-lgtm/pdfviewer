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

/** Tetingkap utama File Viewer untuk Windows (PDF: baca, sunting, organize, tukar ke Word). */
public final class AppFrame extends JFrame {
    static final Color BLUE = new Color(0x1565C0);

    private final DocView view = new DocView();
    private final JScrollPane scroll = new JScrollPane(view);
    private final EditorLayer editor = new EditorLayer(view);
    private final Engine engine = new Engine();
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final CardLayout rootCards = new CardLayout();
    private final JPanel root = new JPanel(rootCards);
    private Backstage backstage;
    private final JPanel recentsPanel = new JPanel();
    private final JLabel status = new JLabel(" ");
    private final JLabel pageLabel = new JLabel(" ");
    private final JLabel zoomLabel = new JLabel(" ");
    private final JLabel titleLabel = new JLabel(" ");
    private final JToggleButton editToggle = Ribbon.largeToggle("Edit\nMode", "edit", null);
    private JButton undoBtn, redoBtn, saveQ;
    private final JToggleButton nightBtn = Ribbon.largeToggle("Night\nMode", "night", null);
    private final Action undoAct, redoAct, saveAct, saveCopyAct, rotateAct, deleteAct;
    private final Timer pageTimer;
    private final JButton colorBtn = new JButton("  ");
    private final JSpinner sizeSpin = new JSpinner(new SpinnerNumberModel(14, 4, 200, 1));
    private final JComboBox<String> fontBox = new JComboBox<>(new String[]{"Sans", "Serif", "Mono"});
    private final JToggleButton boldBtn = new JToggleButton("B"), italicBtn = new JToggleButton("I");
    private final JSpinner strokeSpin = new JSpinner(new SpinnerNumberModel(2.0, 0.5, 30.0, 0.5));
    private final JToggleButton simpleBtn = Ribbon.smallToggle("Simple", "text", true, null), advBtn = Ribbon.smallToggle("Advanced", "organize", true, null);
    private final java.util.Map<Tool, JToggleButton> toolButtons = new java.util.EnumMap<>(Tool.class);
    private final java.util.List<JComponent> docOnly = new java.util.ArrayList<>(), editOnly = new java.util.ArrayList<>();
    private File current;
    private boolean syncing;
    private boolean backstageOpen;

    public AppFrame() {
        super("File Viewer");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1180, 820);
        setLocationRelativeTo(null);
        URL icon = AppFrame.class.getResource("/icon.png");
        if (icon != null) setIconImage(new ImageIcon(icon).getImage());

        undoAct = act("Undo", KeyEvent.VK_Z, e -> { if (editor.undo()) updateUi(); });
        redoAct = act("Redo", KeyEvent.VK_Y, e -> { if (editor.redo()) updateUi(); });
        saveAct = act("Save", KeyEvent.VK_S, e -> save(false));
        saveCopyAct = act("Save a copy…", -KeyEvent.VK_S, e -> save(true));
        rotateAct = act("Rotate page view", KeyEvent.VK_R, e -> view.setRotation(view.rotation() + 90));
        deleteAct = act("Delete selected", 0, e -> editor.deleteSelected());

        buildUi();
        buildBindings();

        pageTimer = new Timer(120, e -> refreshStatus());
        pageTimer.start();
        scroll.getVerticalScrollBar().addAdjustmentListener(e -> refreshStatus());
        view.onLayoutChanged = () -> { editor.relayout(); refreshStatus(); };
        view.onZoomChanged = this::refreshStatus;
        editor.onChange = this::updateUi;
        editor.onStatus = s -> status.setText(s);

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { exitApp(); }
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
        nightBtn.setSelected(Prefs.night());
        setAdvanced(Prefs.advanced());
        Fonts.prewarm();
        rebuildRecents();
        updateUi();
    }

    private void exitApp() {
        if (confirmDiscard("exit")) { view.close(); engine.close(); dispose(); System.exit(0); }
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

    private void bind(int key, int extraMods, Runnable r) {
        int mods = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | extraMods;
        bindRaw(KeyStroke.getKeyStroke(key, mods), r);
    }

    private void bindRaw(KeyStroke ks, Runnable r) {
        JRootPane rp = getRootPane();
        String id = "k" + ks;
        rp.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ks, id);
        rp.getActionMap().put(id, new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { r.run(); }
        });
    }

    private void buildBindings() {
        bind(KeyEvent.VK_O, 0, this::chooseAndOpen);
        bind(KeyEvent.VK_S, 0, () -> { if (view.hasDoc()) save(false); });
        bind(KeyEvent.VK_S, InputEvent.SHIFT_DOWN_MASK, () -> { if (view.hasDoc()) save(true); });
        bind(KeyEvent.VK_Z, 0, () -> { if (editor.enabled && editor.undo()) updateUi(); });
        bind(KeyEvent.VK_Y, 0, () -> { if (editor.enabled && editor.redo()) updateUi(); });
        bind(KeyEvent.VK_E, 0, () -> setEditMode(!editor.enabled));
        bind(KeyEvent.VK_W, 0, this::closeDoc);
        bind(KeyEvent.VK_G, 0, this::goTo);
        bind(KeyEvent.VK_P, 0, this::print);
        bind(KeyEvent.VK_EQUALS, 0, () -> view.setZoom(view.zoom() * 1.25f, null));
        bind(KeyEvent.VK_ADD, 0, () -> view.setZoom(view.zoom() * 1.25f, null));
        bind(KeyEvent.VK_MINUS, 0, () -> view.setZoom(view.zoom() / 1.25f, null));
        bind(KeyEvent.VK_SUBTRACT, 0, () -> view.setZoom(view.zoom() / 1.25f, null));
        bind(KeyEvent.VK_0, 0, () -> view.fitWidth());
        bind(KeyEvent.VK_1, 0, () -> view.setZoom(1f, null));
        bind(KeyEvent.VK_R, 0, () -> { if (view.hasDoc() && !editor.enabled) view.setRotation(view.rotation() + 90); });
        bindRaw(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), () -> { if (backstageOpen) hideBackstage(); });
    }

    private <T extends JComponent> T doc(T c) { docOnly.add(c); return c; }

    private <T extends JComponent> T edt(T c) { editOnly.add(c); return c; }

    private JComponent buildQuick() {
        JPanel q = new JPanel(new BorderLayout());
        JPanel l = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 3));
        l.setOpaque(false);
        l.add(Ribbon.small("Open (Ctrl+O)", "open", false, e -> chooseAndOpen()));
        saveQ = doc(Ribbon.small("Save (Ctrl+S)", "save", false, e -> save(false)));
        l.add(saveQ);
        l.add(doc(Ribbon.small("Print (Ctrl+P)", "print", false, e -> print())));
        undoBtn = Ribbon.small("Undo (Ctrl+Z)", "undo", false, e -> undoAct.actionPerformed(e));
        redoBtn = Ribbon.small("Redo (Ctrl+Y)", "redo", false, e -> redoAct.actionPerformed(e));
        l.add(undoBtn);
        l.add(redoBtn);
        q.add(l, BorderLayout.WEST);
        titleLabel.setForeground(new Color(0x455A64));
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.PLAIN, 12f));
        titleLabel.setHorizontalAlignment(SwingConstants.CENTER);
        q.add(titleLabel, BorderLayout.CENTER);
        q.add(Box.createHorizontalStrut(120), BorderLayout.EAST);
        return q;
    }

    private JComponent buildHome() {
        JPanel viewG = Ribbon.group("View",
                doc(Ribbon.large("Zoom\nIn", "zoomin", e -> view.setZoom(view.zoom() * 1.25f, null))),
                doc(Ribbon.large("Zoom\nOut", "zoomout", e -> view.setZoom(view.zoom() / 1.25f, null))),
                doc(Ribbon.large("Fit\nWidth", "fitwidth", e -> view.fitWidth())),
                doc(Ribbon.large("Fit\nPage", "fitpage", e -> fitPage())),
                doc(Ribbon.large("Actual\nSize", "actual", e -> view.setZoom(1f, null))),
                doc(Ribbon.large("Rotate\nView", "rotate", e -> rotateAct.actionPerformed(e))),
                nightBtn,
                doc(Ribbon.large("Go to\nPage", "goto", e -> goTo())));
        nightBtn.addActionListener(e -> { view.setNight(nightBtn.isSelected()); Prefs.setNight(nightBtn.isSelected()); });
        JPanel createG = Ribbon.group("Create", Ribbon.large("Combine\nPDFs", "combine", e -> merge()));
        JPanel convG = Ribbon.group("Convert", doc(Ribbon.large("To\nWord", "word", e -> convert(ConvertDialog.Kind.WORD))),
                doc(Ribbon.large("To\nExcel", "excel", e -> convert(ConvertDialog.Kind.EXCEL))),
                doc(Ribbon.large("To\nPowerPoint", "ppt", e -> convert(ConvertDialog.Kind.POWERPOINT))));
        return Ribbon.strip(viewG, createG, convG);
    }

    private JComponent buildEditTab() {
        editToggle.addActionListener(e -> setEditMode(editToggle.isSelected()));
        doc(editToggle);
        simpleBtn.addActionListener(e -> setAdvanced(false));
        advBtn.addActionListener(e -> setAdvanced(true));
        ButtonGroup mg = new ButtonGroup();
        mg.add(simpleBtn); mg.add(advBtn);
        simpleBtn.setToolTipText("Simple: click any text and retype it directly.");
        advBtn.setToolTipText("Advanced: select whole text blocks, move and resize text, pictures, lines and tables.");
        JPanel modeG = Ribbon.group("Edit", editToggle, Ribbon.column(Ribbon.gap(6), simpleBtn, advBtn));

        ButtonGroup g = new ButtonGroup();
        Object[][] tools = {
                {Tool.SELECT, "Select / edit text", "select"}, {Tool.TEXT, "Add text", "text"}, {Tool.PEN, "Pen", "pen"}, {Tool.HIGHLIGHT, "Highlight", "highlight"},
                {Tool.WHITEOUT, "Whiteout", "whiteout"}, {Tool.IMAGE, "Add image", "image"},
                {Tool.RECT, "Rectangle", "rect"}, {Tool.ELLIPSE, "Ellipse", "ellipse"}, {Tool.LINE, "Line", "line"}, {Tool.ARROW, "Arrow", "arrow"},
                {Tool.TABLE, "Table", "table"}};
        List<JComponent> tb = new java.util.ArrayList<>();
        for (Object[] t : tools) {
            JToggleButton b = Ribbon.smallToggle((String) t[1], (String) t[2], false, null);
            final Tool tool = (Tool) t[0];
            b.addActionListener(e -> { editor.setTool(tool); updateStyleControls(); });
            g.add(b);
            tb.add(edt(b));
            toolButtons.put(tool, b);
        }
        toolButtons.get(Tool.SELECT).setSelected(true);
        JPanel toolG = Ribbon.group("Tools", Ribbon.grid(2, tb.toArray(new JComponent[0])));

        colorBtn.setFocusable(false);
        colorBtn.setBackground(new Color(editor.color));
        colorBtn.setOpaque(true);
        colorBtn.setText(""); colorBtn.setPreferredSize(new Dimension(34, 24));
        colorBtn.setToolTipText("Colour");
        colorBtn.addActionListener(e -> {
            Color c = JColorChooser.showDialog(this, "Choose colour", new Color(editor.color));
            if (c != null) { editor.color = Geom.rgb(c.getRed(), c.getGreen(), c.getBlue()); colorBtn.setBackground(c); editor.applyStyle(EditorLayer.S_COLOR); }
        });
        sizeSpin.setPreferredSize(new Dimension(58, 26));
        sizeSpin.setToolTipText("Font size");
        sizeSpin.addChangeListener(e -> { if (!syncing) { editor.fontSize = ((Number) sizeSpin.getValue()).floatValue(); editor.applyStyle(EditorLayer.S_SIZE); } });
        fontBox.setPreferredSize(new Dimension(76, 26));
        fontBox.setToolTipText("Font");
        fontBox.addActionListener(e -> { if (!syncing) { editor.family = fontBox.getSelectedIndex(); editor.fontOverride = true; editor.applyStyle(EditorLayer.S_FONT); } });
        boldBtn.setFocusable(false); italicBtn.setFocusable(false);
        boldBtn.setFont(boldBtn.getFont().deriveFont(Font.BOLD));
        italicBtn.setFont(italicBtn.getFont().deriveFont(Font.ITALIC));
        boldBtn.setMargin(new Insets(2, 8, 2, 8)); italicBtn.setMargin(new Insets(2, 8, 2, 8));
        boldBtn.addActionListener(e -> { editor.bold = boldBtn.isSelected(); editor.applyStyle(EditorLayer.S_BOLD); });
        italicBtn.addActionListener(e -> { editor.italic = italicBtn.isSelected(); editor.applyStyle(EditorLayer.S_ITALIC); });
        strokeSpin.setPreferredSize(new Dimension(58, 26));
        strokeSpin.setToolTipText("Line width");
        strokeSpin.addChangeListener(e -> { if (!syncing) { editor.strokeWidth = ((Number) strokeSpin.getValue()).floatValue(); editor.applyStyle(EditorLayer.S_STROKE); } });
        JPanel r1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2)); r1.setOpaque(false);
        r1.add(new JLabel("Colour")); r1.add(colorBtn); r1.add(new JLabel("Size")); r1.add(sizeSpin); r1.add(fontBox);
        JPanel r2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2)); r2.setOpaque(false);
        r2.add(boldBtn); r2.add(italicBtn); r2.add(new JLabel("Line")); r2.add(strokeSpin);
        JButton del = Ribbon.small("Delete", "delete", true, e -> editor.deleteSelected());
        r2.add(del);
        for (JComponent c : new JComponent[]{colorBtn, sizeSpin, fontBox, boldBtn, italicBtn, strokeSpin, del}) edt(c);
        JPanel styleG = Ribbon.group("Style", Ribbon.column(Ribbon.gap(6), r1, r2));

        JPanel arrangeG = Ribbon.group("Arrange",
                edt(Ribbon.large("Rotate\nLeft", "rotl", e -> editor.rotateSelected(-90f))),
                edt(Ribbon.large("Rotate\nRight", "rotr", e -> editor.rotateSelected(90f))));
        JPanel pagesG = Ribbon.group("Pages",
                doc(Ribbon.large("Organize\nPages", "organize", e -> organize())),
                doc(Ribbon.large("Extract\nPages", "extract", e -> removeExtract(true))),
                doc(Ribbon.large("Remove\nPages", "delete", e -> removeExtract(false))),
                doc(Ribbon.large("Split\nPDF", "split", e -> { if (need() && confirmSaved()) ToolDialogs.split(this, current, view.pageCount()); })));
        return Ribbon.strip(modeG, toolG, styleG, arrangeG, pagesG);
    }

    private JComponent buildHelp() {
        JPanel g = Ribbon.group("Help",
                Ribbon.large("Check for\nUpdates", "update", e -> checkUpdates(true)),
                Ribbon.large("About", "info", e -> JOptionPane.showMessageDialog(this,
                        "File Viewer " + Updater.currentVersion() + "\nPDF viewer, editor, organizer and Word/Excel/PowerPoint converter for Windows.\n\nFiles you open are never uploaded anywhere.",
                        "About", JOptionPane.INFORMATION_MESSAGE)));
        return Ribbon.strip(g);
    }

    private void buildUi() {
        Ribbon ribbon = new Ribbon(buildQuick(), this::showBackstage);
        ribbon.addTab("HOME", buildHome());
        ribbon.addTab("EDIT", buildEditTab());
        ribbon.addTab("HELP", buildHelp());
        ribbon.collapse();

        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.setBorder(null);
        center.add(buildWelcome(), "welcome");
        center.add(scroll, "doc");

        JPanel sb = new JPanel(new BorderLayout());
        sb.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Ribbon.LINE), BorderFactory.createEmptyBorder(2, 8, 2, 8)));
        sb.setBackground(new Color(0xEEF3F9));
        sb.add(status, BorderLayout.CENTER);
        JPanel nav = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        nav.setOpaque(false);
        JButton prev = tbtn("◀", e -> view.goToPage(Math.max(0, view.currentPage() - 1)));
        JButton next = tbtn("▶", e -> view.goToPage(Math.min(view.pageCount() - 1, view.currentPage() + 1)));
        JButton zo = tbtn("−", e -> view.setZoom(view.zoom() / 1.25f, null));
        JButton zi = tbtn("+", e -> view.setZoom(view.zoom() * 1.25f, null));
        nav.add(doc(prev)); nav.add(pageLabel); nav.add(doc(next));
        nav.add(Box.createHorizontalStrut(14));
        nav.add(doc(zo)); nav.add(zoomLabel); nav.add(doc(zi));
        sb.add(nav, BorderLayout.EAST);

        JPanel main = new JPanel(new BorderLayout());
        main.add(ribbon, BorderLayout.NORTH);
        main.add(center, BorderLayout.CENTER);
        main.add(sb, BorderLayout.SOUTH);

        backstage = new Backstage(new Backstage.Host() {
            public boolean hasDoc() { return view.hasDoc(); }
            public boolean dirty() { return editor.dirty(); }
            public void browse() { chooseAndOpen(); }
            public void openRecent(File f) { openFile(f, true); }
            public void save() { AppFrame.this.save(false); }
            public void saveAs() { AppFrame.this.save(true); }
            public void print() { AppFrame.this.print(); }
            public void closeDoc() { AppFrame.this.closeDoc(); }
            public void exit() { exitApp(); }
            public void back() { hideBackstage(); }
            public String[][] info() { return docInfo(); }
            public boolean night() { return Prefs.night(); }
            public void setNight(boolean v) { Prefs.setNight(v); view.setNight(v); nightBtn.setSelected(v); }
            public boolean advanced() { return Prefs.advanced(); }
            public void setAdvanced(boolean v) { AppFrame.this.setAdvanced(v); }
        });
        root.add(main, "main");
        root.add(backstage, "backstage");
        setContentPane(root);
    }

    private JButton tbtn(String t, ActionListener a) {
        JButton b = new JButton(t);
        b.setFocusable(false);
        b.setMargin(new Insets(1, 8, 1, 8));
        b.addActionListener(a);
        return b;
    }

    private void showBackstage() {
        if (editor.enabled) editor.commitEdit();
        backstage.refresh();
        rootCards.show(root, "backstage");
        backstageOpen = true;
    }

    private void hideBackstage() {
        backstageOpen = false;
        rootCards.show(root, "main");
    }

    private void fitPage() {
        if (!view.hasDoc()) return;
        float[] s = view.pageSizePt(Math.max(0, view.currentPage()));
        java.awt.Rectangle vr = scroll.getViewport().getBounds();
        float zw = (vr.width - 40) / (s[0] * 96f / 72f), zh = (vr.height - 30) / (s[1] * 96f / 72f);
        view.setZoom(Math.min(zw, zh), null);
        view.goToPage(view.currentPage());
    }

    private void print() {
        if (!need() || !confirmSaved()) return;
        final File f = current;
        try {
            final PDDocument d = Pdf.load(f);
            final java.awt.print.PrinterJob job = java.awt.print.PrinterJob.getPrinterJob();
            job.setPageable(new org.apache.pdfbox.printing.PDFPageable(d));
            job.setJobName(f.getName());
            if (!job.printDialog()) { d.close(); return; }
            status.setText("Printing " + f.getName() + "…");
            new SwingWorker<Void, Void>() {
                @Override protected Void doInBackground() throws Exception { try { job.print(); } finally { d.close(); } return null; }

                @Override protected void done() {
                    try { get(); status.setText("Sent " + f.getName() + " to the printer."); }
                    catch (Exception e) { status.setText("Ready"); ToolDialogs.error(AppFrame.this, "Print", new Exception("Could not print.\n" + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()))); }
                }
            }.execute();
        } catch (Exception e) {
            ToolDialogs.error(this, "Print", e);
        }
    }

    private void convert(ConvertDialog.Kind kind) {
        if (!need() || !confirmSaved()) return;
        ConvertDialog.run(this, current, view.pageCount(), kind);
    }

    private String[][] docInfo() {
        java.util.List<String[]> r = new java.util.ArrayList<>();
        if (current == null) return new String[0][];
        r.add(new String[]{"File name", current.getName()});
        r.add(new String[]{"Location", current.getParent() == null ? "" : current.getParent()});
        r.add(new String[]{"File size", humanSize(current.length())});
        r.add(new String[]{"Pages", String.valueOf(view.pageCount())});
        try (PDDocument d = Pdf.load(current)) {
            if (d.getNumberOfPages() > 0) {
                org.apache.pdfbox.pdmodel.common.PDRectangle b = d.getPage(0).getMediaBox();
                r.add(new String[]{"Page size", Math.round(b.getWidth() / 72f * 25.4f) + " × " + Math.round(b.getHeight() / 72f * 25.4f) + " mm"});
            }
            org.apache.pdfbox.pdmodel.PDDocumentInformation in = d.getDocumentInformation();
            if (in != null) {
                add(r, "Title", in.getTitle()); add(r, "Author", in.getAuthor()); add(r, "Subject", in.getSubject());
                add(r, "Created with", in.getCreator()); add(r, "PDF producer", in.getProducer());
                if (in.getCreationDate() != null) r.add(new String[]{"Created", new java.text.SimpleDateFormat("d MMM yyyy HH:mm").format(in.getCreationDate().getTime())});
                if (in.getModificationDate() != null) r.add(new String[]{"Modified", new java.text.SimpleDateFormat("d MMM yyyy HH:mm").format(in.getModificationDate().getTime())});
            }
            r.add(new String[]{"PDF version", String.valueOf(d.getVersion())});
            r.add(new String[]{"Encrypted", d.isEncrypted() ? "Yes" : "No"});
        } catch (Exception e) {
            r.add(new String[]{"Details", "Could not read: " + e.getMessage()});
        }
        return r.toArray(new String[0][]);
    }

    private static void add(java.util.List<String[]> r, String k, String v) { if (v != null && !v.trim().isEmpty()) r.add(new String[]{k, v}); }

    private static String humanSize(long b) {
        if (b < 1024) return b + " bytes";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
        return String.format("%.2f MB", b / 1048576.0);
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
        URL logoUrl = AppFrame.class.getResource("/logo.png");
        if (logoUrl != null) {
            Image li = new ImageIcon(logoUrl).getImage().getScaledInstance(112, -1, Image.SCALE_SMOOTH);
            JLabel logo = new JLabel(new ImageIcon(li));
            logo.setAlignmentX(0f);
            logo.setBorder(BorderFactory.createEmptyBorder(0, 0, 14, 0));
            box.add(logo);
        }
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
        }
        if (shown == 0) {
            JLabel none = new JLabel("No recent files yet");
            none.setForeground(Color.GRAY);
            recentsPanel.add(none);
        } else {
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
        for (JComponent c : docOnly) c.setEnabled(has);
        for (JComponent c : editOnly) c.setEnabled(has && editor.enabled);
        simpleBtn.setEnabled(has && editor.enabled); advBtn.setEnabled(has && editor.enabled);
        editToggle.setSelected(editor.enabled);
        saveQ.setEnabled(has && dirty);
        titleLabel.setText(current == null ? "File Viewer" : (dirty ? "• " : "") + current.getName() + "  –  File Viewer");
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
            editToggle.setSelected(false);
            view.setDocument(d);
            engine.open(f);
            editor.begin(engine);
            cards.show(center, "doc");
            hideBackstage();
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
        toolButtons.get(Tool.SELECT).setToolTipText(adv ? "Select / move" : "Select / edit text");
        if (editor.enabled) status.setText(adv
                ? "Advanced: click text to select its block, double-click to edit; drag empty space to select a region."
                : "Simple: click any text to retype it.");
    }

    private void setEditMode(boolean on) {
        if (!need()) { editToggle.setSelected(false); return; }
        if (on && view.rotation() != 0) view.setRotation(0);
        editor.setEnabled(on);
        editToggle.setSelected(on);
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
