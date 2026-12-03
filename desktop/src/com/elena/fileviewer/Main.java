package com.elena.fileviewer;

import java.io.File;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        System.setProperty("sun.java2d.uiScale.enabled", "true");
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) {}
        final File open = args.length > 0 ? new File(args[0]) : null;
        SwingUtilities.invokeLater(() -> {
            AppFrame f = new AppFrame();
            f.setVisible(true);
            if (open != null && open.isFile()) f.openFile(open, true);
        });
    }
}
