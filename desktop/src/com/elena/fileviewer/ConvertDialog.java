package com.elena.fileviewer;

import java.awt.*;
import java.io.File;
import java.util.List;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;

/** Dialog tukar PDF ke Word (.docx). */
final class ConvertDialog {
    private ConvertDialog() {}

    static void toWord(Component parent, File src, int pageCount) {
        JRadioButton all = new JRadioButton("All pages (" + pageCount + ")", true);
        JRadioButton some = new JRadioButton("Pages:");
        ButtonGroup g = new ButtonGroup();
        g.add(all); g.add(some);
        JTextField field = new JTextField(14);
        field.setEnabled(false);
        field.setToolTipText("For example 1-3, 5, 8-10");
        some.addActionListener(e -> { field.setEnabled(true); field.requestFocusInWindow(); });
        all.addActionListener(e -> field.setEnabled(false));
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row.add(some); row.add(field);
        JLabel note = new JLabel("<html><div style='width:330px;color:#546E7A'>Text, pictures and simple tables become editable Word content. "
                + "Pages that are mostly drawings (diagrams, CAD) are inserted as a picture so they look right. "
                + "Scanned pages are not text-recognised (no OCR).</div></html>");
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{new JLabel("Convert " + src.getName() + " to Word"), Ribbon.gap(8), all, row, Ribbon.gap(10), note})
            { ((JComponent) c).setAlignmentX(0f); p.add(c); }
        if (JOptionPane.showConfirmDialog(parent, p, "PDF to Word", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;

        List<Integer> pages;
        if (all.isSelected()) {
            pages = new java.util.ArrayList<>();
            for (int i = 0; i < pageCount; i++) pages.add(i);
        } else {
            try {
                pages = PdfOps.parseRanges(field.getText(), pageCount);
            } catch (Exception e) {
                ToolDialogs.error(parent, "PDF to Word", new Exception("Enter pages like 1-3, 5, 8-10 (the document has " + pageCount + " pages)."));
                return;
            }
            if (pages.isEmpty()) { ToolDialogs.error(parent, "PDF to Word", new Exception("No pages selected.")); return; }
        }

        String base = src.getName().replaceAll("(?i)\\.pdf$", "");
        JFileChooser fc = new JFileChooser(src.getParentFile());
        fc.setDialogTitle("Save Word document");
        fc.setSelectedFile(new File(src.getParentFile(), base + ".docx"));
        fc.setFileFilter(new FileNameExtensionFilter("Word document (*.docx)", "docx"));
        File dst;
        while (true) {
            if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return;
            dst = fc.getSelectedFile();
            if (!dst.getName().toLowerCase().endsWith(".docx")) dst = new File(dst.getParentFile(), dst.getName() + ".docx");
            if (dst.exists() && JOptionPane.showConfirmDialog(parent, dst.getName() + " already exists. Replace it?", "PDF to Word", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) continue;
            break;
        }
        final File target = dst;
        final List<Integer> sel = pages;

        JProgressBar bar = new JProgressBar(0, sel.size());
        bar.setStringPainted(true);
        bar.setString("Starting…");
        JDialog dlg = new JDialog(SwingUtilities.getWindowAncestor(parent), "Converting to Word", Dialog.ModalityType.APPLICATION_MODAL);
        dlg.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JPanel pp = new JPanel(new BorderLayout(0, 8));
        pp.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        pp.add(new JLabel("Converting " + src.getName() + "…"), BorderLayout.NORTH);
        pp.add(bar, BorderLayout.CENTER);
        dlg.setContentPane(pp);
        dlg.setSize(420, 130);
        dlg.setLocationRelativeTo(parent);

        SwingWorker<PdfToWord.Result, int[]> w = new SwingWorker<PdfToWord.Result, int[]>() {
            @Override protected PdfToWord.Result doInBackground() throws Exception {
                final File[] tmp = {null};
                tmp[0] = File.createTempFile("convert", ".docx", target.getAbsoluteFile().getParentFile());
                try {
                    PdfToWord.Result r = PdfToWord.convert(src, tmp[0], sel, (d, t) -> publish(new int[]{d, t}));
                    java.nio.file.Files.move(tmp[0].toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    return r;
                } finally {
                    if (tmp[0].exists()) tmp[0].delete();
                }
            }

            @Override protected void process(List<int[]> ch) {
                int[] c = ch.get(ch.size() - 1);
                bar.setValue(c[0]);
                bar.setString("Page " + (c[0] + 1) + " of " + c[1]);
            }

            @Override protected void done() {
                dlg.dispose();
                PdfToWord.Result r;
                try {
                    r = get();
                } catch (Exception e) {
                    Throwable t = e.getCause() != null ? e.getCause() : e;
                    ToolDialogs.error(parent, "PDF to Word", new Exception("Conversion failed.\n" + (t.getMessage() == null ? t.toString() : t.getMessage())));
                    return;
                }
                StringBuilder sb = new StringBuilder("Saved " + target.getName() + "\n\n" + r.pages + " page(s) converted");
                if (r.tables > 0) sb.append(", ").append(r.tables).append(" table(s) rebuilt");
                if (r.images > 0) sb.append(", ").append(r.images).append(" picture(s)");
                sb.append('.');
                if (!r.pictured.isEmpty()) sb.append("\n\nPages inserted as a picture (mostly drawings): ").append(r.pictured);
                if (!r.empty.isEmpty()) sb.append("\n\nPages with no selectable text (scanned?): ").append(r.empty);
                sb.append("\n\nOpen the Word file now?");
                if (JOptionPane.showConfirmDialog(parent, sb.toString(), "PDF to Word", JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE) == JOptionPane.YES_OPTION) {
                    try { ToolDialogs.openPath(target); } catch (Exception e) { try { ToolDialogs.reveal(target); } catch (Exception ignored) {} }
                }
            }
        };
        w.execute();
        dlg.setVisible(true);
    }
}
