package com.elena.fileviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/** Fail terkini + tetapan ringkas (disimpan dalam pendaftaran pengguna). */
public final class Prefs {
    private Prefs() {}

    private static final Preferences P = Preferences.userRoot().node("com/elena/fileviewer");

    public static final class Recent {
        public final String path;
        public final int page;

        Recent(String path, int page) { this.path = path; this.page = page; }

        public String name() { return new File(path).getName(); }
    }

    public static List<Recent> recents() {
        List<Recent> out = new ArrayList<>();
        String s = P.get("recent", "");
        for (String line : s.split("\n")) {
            if (line.isEmpty()) continue;
            int tab = line.lastIndexOf('\t');
            String path = tab < 0 ? line : line.substring(0, tab);
            int page = 0;
            if (tab >= 0) try { page = Integer.parseInt(line.substring(tab + 1)); } catch (NumberFormatException ignored) {}
            out.add(new Recent(path, page));
        }
        return out;
    }

    private static void saveRecents(List<Recent> l) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Recent r : l) {
            if (n++ >= 20) break;
            sb.append(r.path).append('\t').append(r.page).append('\n');
        }
        try { P.put("recent", sb.toString()); } catch (Exception ignored) {}
    }

    public static int lastPage(String path) {
        for (Recent r : recents()) if (r.path.equals(path)) return r.page;
        return 0;
    }

    public static void touch(String path, int page) {
        List<Recent> l = recents();
        l.removeIf(r -> r.path.equals(path));
        l.add(0, new Recent(path, page));
        saveRecents(l);
    }

    public static void remove(String path) {
        List<Recent> l = recents();
        l.removeIf(r -> r.path.equals(path));
        saveRecents(l);
    }

    public static void clearRecents() { saveRecents(new ArrayList<>()); }

    public static boolean advanced() { return P.getBoolean("advanced", false); }

    public static void setAdvanced(boolean v) { P.putBoolean("advanced", v); }

    public static boolean night() { return P.getBoolean("night", false); }

    public static void setNight(boolean v) { P.putBoolean("night", v); }

    public static String lastDir() { return P.get("lastDir", System.getProperty("user.home")); }

    public static void setLastDir(File f) {
        if (f != null) P.put("lastDir", f.isDirectory() ? f.getAbsolutePath() : f.getParent() == null ? lastDir() : f.getParent());
    }
}
