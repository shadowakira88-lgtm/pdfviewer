package com.elena.fileviewer;

import java.util.Locale;

/** Daftarkan File Viewer dalam senarai "Open with" untuk .pdf (Windows, per-pengguna, tanpa admin). */
final class FileAssoc {
    private FileAssoc() {}

    static boolean supported() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                && ProcessHandle.current().info().command().map(c -> c.toLowerCase(Locale.ROOT).endsWith("fileviewer.exe")).orElse(false);
    }

    /** @return null jika berjaya, atau mesej ralat */
    static String register() {
        try {
            String exe = ProcessHandle.current().info().command().orElse(null);
            if (exe == null) return "Cannot find the program path.";
            String app = "HKCU\\Software\\Classes\\Applications\\FileViewer.exe";
            String[][] cmds = {
                {"reg", "add", app, "/v", "FriendlyAppName", "/d", "File Viewer", "/f"},
                {"reg", "add", app + "\\DefaultIcon", "/ve", "/d", "\"" + exe + "\",0", "/f"},
                {"reg", "add", app + "\\shell\\open\\command", "/ve", "/d", "\"" + exe + "\" \"%1\"", "/f"},
                {"reg", "add", app + "\\SupportedTypes", "/v", ".pdf", "/d", "", "/f"},
                {"reg", "add", "HKCU\\Software\\Classes\\.pdf\\OpenWithList\\FileViewer.exe", "/f"},
            };
            for (String[] c : cmds) {
                Process p = new ProcessBuilder(c).redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                if (p.waitFor() != 0) return "Windows refused the registry change.";
            }
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }
}
