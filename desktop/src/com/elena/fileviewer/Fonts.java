package com.elena.fileviewer;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.io.InputStream;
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
}
