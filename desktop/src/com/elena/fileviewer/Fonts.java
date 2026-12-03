package com.elena.fileviewer;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** Fon Liberation yang dibundel: paparan sama dengan teks yang ditulis ke PDF. */
public final class Fonts {
    private Fonts() {}

    public static final String[] FAMILIES = {"Sans", "Serif", "Mono"};
    private static final String[] PREFIX = {"sans", "serif", "mono"};
    private static final Map<String, Font> CACHE = new HashMap<>();
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    public static String resourcePath(int family, boolean bold, boolean italic) {
        String style = bold && italic ? "bolditalic" : bold ? "bold" : italic ? "italic" : "regular";
        return "/fonts/" + PREFIX[Math.max(0, Math.min(2, family))] + "-" + style + ".ttf";
    }

    public static InputStream open(int family, boolean bold, boolean italic) {
        return Fonts.class.getResourceAsStream(resourcePath(family, bold, italic));
    }

    public static synchronized Font font(int family, boolean bold, boolean italic, float size) {
        String path = resourcePath(family, bold, italic);
        Font base = CACHE.get(path);
        if (base == null) {
            try (InputStream in = Fonts.class.getResourceAsStream(path)) {
                base = Font.createFont(Font.TRUETYPE_FONT, in);
            } catch (Exception e) {
                base = new Font(family == 1 ? Font.SERIF : family == 2 ? Font.MONOSPACED : Font.SANS_SERIF,
                        (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0), 12);
            }
            CACHE.put(path, base);
        }
        return base.deriveFont(size);
    }

    public static float measure(String s, int family, boolean bold, boolean italic, float size) {
        if (s == null || s.isEmpty()) return 0f;
        return (float) font(family, bold, italic, size).getStringBounds(s, FRC).getWidth();
    }

    // ------------------------------------------------------------------ fon sistem (padan fon PDF asal)

    private static final class SysFont {
        final File file;
        final Font font;
        final boolean bold, italic;

        SysFont(File f, Font font, boolean b, boolean i) { file = f; this.font = font; bold = b; italic = i; }
    }

    private static final Map<String, List<SysFont>> SYS = new HashMap<>();
    private static volatile boolean scanned;
    private static final Map<String, SysFont> RESOLVED = new HashMap<>();

    private static String norm(String s) { return s == null ? "" : s.toLowerCase().replaceAll("[^a-z0-9]", ""); }

    /** Imbas folder fon sistem di latar belakang supaya padanan fon pantas apabila perlu. */
    public static void prewarm() {
        Thread t = new Thread(Fonts::scan, "font-scan");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void scan() {
        if (scanned) return;
        List<File> dirs = new ArrayList<>();
        String win = System.getenv("WINDIR");
        if (win != null) dirs.add(new File(win, "Fonts"));
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) dirs.add(new File(local, "Microsoft\\Windows\\Fonts"));
        String prop = System.getProperty("fileviewer.fontdirs");
        if (prop != null) for (String p : prop.split(File.pathSeparator)) dirs.add(new File(p));
        for (File d : dirs) walk(d, 0);
        scanned = true;
    }

    private static void walk(File d, int depth) {
        File[] fs = d.listFiles();
        if (fs == null || depth > 3) return;
        for (File f : fs) {
            if (f.isDirectory()) { walk(f, depth + 1); continue; }
            String n = f.getName().toLowerCase();
            if (!n.endsWith(".ttf")) continue;
            try {
                Font ft = Font.createFont(Font.TRUETYPE_FONT, f);
                String full = ft.getFontName().toLowerCase();
                boolean b = full.contains("bold") || full.contains("black") || full.contains("heavy");
                boolean it = full.contains("italic") || full.contains("oblique");
                if (full.contains("light") || full.contains("semilight") || full.contains("thin")) continue;
                SYS.computeIfAbsent(norm(ft.getFamily()), k -> new ArrayList<>()).add(new SysFont(f, ft, b, it));
            } catch (Throwable ignored) {}
        }
    }

    private static SysFont resolve(String fontName, boolean bold, boolean italic) {
        if (fontName == null || fontName.isEmpty()) return null;
        scan();
        String key = norm(fontName) + "|" + bold + "|" + italic;
        synchronized (Fonts.class) {
            if (RESOLVED.containsKey(key)) return RESOLVED.get(key);
            List<SysFont> l = SYS.get(norm(fontName));
            SysFont best = null;
            if (l != null) {
                int bestScore = -1;
                for (SysFont f : l) {
                    int sc = (f.bold == bold ? 2 : 0) + (f.italic == italic ? 1 : 0);
                    if (sc > bestScore) { bestScore = sc; best = f; }
                }
            }
            RESOLVED.put(key, best);
            return best;
        }
    }

    /** Fail TTF fon sebenar (jika ada pada komputer ini) untuk disematkan dalam PDF; null = guna fon dibundel. */
    public static File systemFile(String fontName, boolean bold, boolean italic) {
        if (fontName == null || fontName.isEmpty()) return null;
        SysFont f = resolve(PdfToWord.cleanFont(fontName, 0), bold, italic);
        return f == null ? null : f.file;
    }

    public static Font font(String fontName, int family, boolean bold, boolean italic, float size) {
        if (fontName != null && !fontName.isEmpty()) {
            SysFont f = resolve(PdfToWord.cleanFont(fontName, family), bold, italic);
            if (f != null) return f.font.deriveFont(size);
        }
        return font(family, bold, italic, size);
    }

    public static float measure(String s, String fontName, int family, boolean bold, boolean italic, float size) {
        if (s == null || s.isEmpty()) return 0f;
        return (float) font(fontName, family, bold, italic, size).getStringBounds(s, FRC).getWidth();
    }
}
