package com.elena.fileviewer;

import java.awt.*;
import java.awt.geom.*;
import javax.swing.Icon;

/** Ikon vektor dilukis dengan Java2D (tiada fail imej diperlukan). Grid 32x32. */
final class Icons {
    private Icons() {}

    static final Color BLUE = new Color(0x1565C0);
    static final Color DARK = new Color(0x37474F);
    static final Color RED = new Color(0xD32F2F);
    static final Color GREEN = new Color(0x2E7D32);
    static final Color ORANGE = new Color(0xE65100);

    static Icon of(String name, int size) { return of(name, size, false); }

    static Icon of(String name, int size, boolean disabled) {
        return new Icon() {
            @Override public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g.translate(x, y);
                g.scale(size / 32.0, size / 32.0);
                if (disabled) g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
                draw(g, name);
                g.dispose();
            }

            @Override public int getIconWidth() { return size; }

            @Override public int getIconHeight() { return size; }
        };
    }

    private static void stroke(Graphics2D g, Color c, float w) { g.setColor(c); g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); }

    private static void page(Graphics2D g, Color fill, Color edge) {
        Path2D p = new Path2D.Float();
        p.moveTo(7, 3); p.lineTo(20, 3); p.lineTo(26, 9); p.lineTo(26, 29); p.lineTo(7, 29); p.closePath();
        g.setColor(fill); g.fill(p);
        stroke(g, edge, 1.6f); g.draw(p);
        g.draw(new Line2D.Float(20, 3, 20, 9)); g.draw(new Line2D.Float(20, 9, 26, 9));
    }

    private static void label(Graphics2D g, String s, Color c, int y, float size) {
        g.setColor(c);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(size));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, 16.5f - fm.stringWidth(s) / 2f, y);
    }

    private static void draw(Graphics2D g, String n) {
        switch (n) {
            case "open": {
                stroke(g, ORANGE, 1.6f);
                g.setColor(new Color(0xFFB74D));
                Path2D p = new Path2D.Float();
                p.moveTo(3, 8); p.lineTo(12, 8); p.lineTo(14, 11); p.lineTo(27, 11); p.lineTo(27, 26); p.lineTo(3, 26); p.closePath();
                g.fill(p); g.setColor(ORANGE); g.draw(p);
                g.setColor(new Color(0xFFCC80));
                Path2D q = new Path2D.Float();
                q.moveTo(3, 26); q.lineTo(7, 14); q.lineTo(30, 14); q.lineTo(26, 26); q.closePath();
                g.fill(q); g.setColor(ORANGE); g.draw(q);
                break;
            }
            case "save": {
                g.setColor(BLUE);
                g.fill(new RoundRectangle2D.Float(4, 4, 24, 24, 4, 4));
                g.setColor(Color.WHITE);
                g.fill(new Rectangle2D.Float(9, 4, 14, 9));
                g.fill(new RoundRectangle2D.Float(9, 18, 14, 10, 2, 2));
                g.setColor(BLUE);
                g.fill(new Rectangle2D.Float(18, 6, 3, 5));
                break;
            }
            case "saveas": {
                draw(g, "save");
                g.setColor(GREEN); g.fill(new Ellipse2D.Float(17, 17, 14, 14));
                stroke(g, Color.WHITE, 2.2f);
                g.draw(new Line2D.Float(24, 20, 24, 28)); g.draw(new Line2D.Float(20, 24, 28, 24));
                break;
            }
            case "print": {
                g.setColor(Color.WHITE); stroke(g, DARK, 1.6f);
                g.fill(new Rectangle2D.Float(9, 4, 14, 8)); g.draw(new Rectangle2D.Float(9, 4, 14, 8));
                g.setColor(DARK); g.fill(new RoundRectangle2D.Float(3, 11, 26, 12, 4, 4));
                g.setColor(Color.WHITE); g.fill(new Rectangle2D.Float(9, 19, 14, 9));
                stroke(g, DARK, 1.6f); g.draw(new Rectangle2D.Float(9, 19, 14, 9));
                g.setColor(new Color(0x66BB6A)); g.fill(new Ellipse2D.Float(24, 14, 3, 3));
                break;
            }
            case "undo": case "redo": {
                stroke(g, BLUE, 3f);
                boolean r = n.equals("redo");
                g.translate(r ? 32 : 0, 0); g.scale(r ? -1 : 1, 1);
                Path2D p = new Path2D.Float();
                p.moveTo(10, 12); p.curveTo(22, 6, 29, 14, 25, 22);
                g.draw(p);
                Path2D a = new Path2D.Float();
                a.moveTo(4, 13); a.lineTo(13, 6); a.lineTo(14, 17); a.closePath();
                g.setColor(BLUE); g.fill(a);
                break;
            }
            case "close": {
                stroke(g, RED, 3f);
                g.draw(new Line2D.Float(8, 8, 24, 24)); g.draw(new Line2D.Float(24, 8, 8, 24));
                break;
            }
            case "exit": {
                stroke(g, DARK, 2f);
                g.draw(new Rectangle2D.Float(5, 5, 12, 22));
                stroke(g, RED, 2.6f);
                g.draw(new Line2D.Float(14, 16, 28, 16)); g.draw(new Line2D.Float(23, 11, 28, 16)); g.draw(new Line2D.Float(23, 21, 28, 16));
                break;
            }
            case "back": {
                g.setColor(Color.WHITE); stroke(g, Color.WHITE, 3f);
                g.draw(new Line2D.Float(26, 16, 7, 16)); g.draw(new Line2D.Float(15, 8, 7, 16)); g.draw(new Line2D.Float(15, 24, 7, 16));
                break;
            }
            case "hand": {
                stroke(g, DARK, 1.6f); g.setColor(new Color(0xFFE0B2));
                Path2D p = new Path2D.Float();
                p.moveTo(9, 17); p.lineTo(9, 9); p.curveTo(9, 7, 12, 7, 12, 9); p.lineTo(12, 5); p.curveTo(12, 3, 15, 3, 15, 5);
                p.lineTo(15, 5); p.lineTo(15, 4); p.curveTo(15, 2, 18, 2, 18, 4); p.lineTo(18, 6); p.curveTo(18, 4, 21, 4, 21, 6);
                p.lineTo(21, 17); p.curveTo(21, 26, 17, 29, 14, 29); p.curveTo(10, 29, 8, 24, 5, 19); p.curveTo(4, 17, 7, 16, 9, 18);
                p.closePath(); g.fill(p); g.draw(p);
                break;
            }
            case "zoomin": case "zoomout": case "zoom": {
                stroke(g, DARK, 3f);
                g.draw(new Line2D.Float(20, 20, 28, 28));
                g.setColor(new Color(0xE3F2FD)); g.fill(new Ellipse2D.Float(4, 4, 18, 18));
                stroke(g, BLUE, 2.6f); g.draw(new Ellipse2D.Float(4, 4, 18, 18));
                if (!n.equals("zoom")) {
                    stroke(g, BLUE, 2.4f);
                    g.draw(new Line2D.Float(8, 13, 18, 13));
                    if (n.equals("zoomin")) g.draw(new Line2D.Float(13, 8, 13, 18));
                }
                break;
            }
            case "fitwidth": {
                g.setColor(Color.WHITE); stroke(g, DARK, 1.6f);
                g.fill(new Rectangle2D.Float(8, 3, 16, 26)); g.draw(new Rectangle2D.Float(8, 3, 16, 26));
                stroke(g, BLUE, 2.4f);
                g.draw(new Line2D.Float(3, 16, 29, 16)); g.draw(new Line2D.Float(3, 16, 8, 12)); g.draw(new Line2D.Float(3, 16, 8, 20));
                g.draw(new Line2D.Float(29, 16, 24, 12)); g.draw(new Line2D.Float(29, 16, 24, 20));
                break;
            }
            case "fitpage": {
                g.setColor(Color.WHITE); stroke(g, DARK, 1.6f);
                g.fill(new Rectangle2D.Float(8, 5, 16, 22)); g.draw(new Rectangle2D.Float(8, 5, 16, 22));
                stroke(g, BLUE, 2.4f);
                g.draw(new Rectangle2D.Float(3, 2, 26, 28));
                break;
            }
            case "actual": {
                label(g, "1:1", BLUE, 21, 15f);
                stroke(g, DARK, 1.6f); g.draw(new RoundRectangle2D.Float(3, 6, 26, 20, 4, 4));
                break;
            }
            case "rotate": {
                stroke(g, BLUE, 3f);
                g.draw(new Arc2D.Float(5, 5, 22, 22, 40, 270, Arc2D.OPEN));
                Path2D a = new Path2D.Float();
                a.moveTo(21, 2); a.lineTo(28, 10); a.lineTo(17, 11); a.closePath();
                g.setColor(BLUE); g.fill(a);
                break;
            }
            case "rotl": case "rotr": {
                boolean r = n.equals("rotr");
                g.translate(r ? 32 : 0, 0); g.scale(r ? -1 : 1, 1);
                g.setColor(Color.WHITE); stroke(g, DARK, 1.6f);
                g.fill(new Rectangle2D.Float(9, 14, 14, 15)); g.draw(new Rectangle2D.Float(9, 14, 14, 15));
                stroke(g, BLUE, 2.6f);
                g.draw(new Arc2D.Float(4, 2, 24, 18, 30, 150, Arc2D.OPEN));
                Path2D a = new Path2D.Float(); a.moveTo(3, 6); a.lineTo(12, 5); a.lineTo(8, 14); a.closePath();
                g.setColor(BLUE); g.fill(a);
                break;
            }
            case "night": {
                g.setColor(new Color(0x3F51B5));
                Area m = new Area(new Ellipse2D.Float(5, 4, 23, 23));
                m.subtract(new Area(new Ellipse2D.Float(12, 1, 21, 21)));
                g.fill(m);
                g.setColor(new Color(0xFFC107)); g.fill(new Ellipse2D.Float(22, 20, 4, 4));
                break;
            }
            case "goto": {
                g.setColor(Color.WHITE); stroke(g, DARK, 1.6f);
                g.fill(new Rectangle2D.Float(7, 3, 18, 26)); g.draw(new Rectangle2D.Float(7, 3, 18, 26));
                label(g, "#", BLUE, 22, 16f);
                break;
            }
            case "combine": {
                page(g, new Color(0xFFEBEE), RED);
                g.translate(6, 6); g.scale(0.8, 0.8); page(g, Color.WHITE, RED); g.scale(1.25, 1.25); g.translate(-6, -6);
                break;
            }
            case "word": case "excel": case "ppt": {
                Color c = n.equals("word") ? new Color(0x1E5BB8) : n.equals("excel") ? new Color(0x1E7B45) : new Color(0xC8431C);
                page(g, Color.WHITE, new Color(0x90A4AE));
                g.setColor(c); g.fill(new RoundRectangle2D.Float(2, 12, 16, 16, 3, 3));
                label(g, n.equals("word") ? "W" : n.equals("excel") ? "X" : "P", Color.WHITE, 25, 14f);
                stroke(g, c, 2f);
                g.draw(new Line2D.Float(21, 17, 24, 17)); g.draw(new Line2D.Float(21, 21, 24, 21));
                break;
            }
            case "pdf": {
                page(g, new Color(0xFFEBEE), RED);
                label(g, "PDF", RED, 24, 8.5f);
                break;
            }
            case "select": {
                Path2D p = new Path2D.Float();
                p.moveTo(8, 4); p.lineTo(8, 26); p.lineTo(13, 21); p.lineTo(17, 29); p.lineTo(21, 27); p.lineTo(17, 19); p.lineTo(24, 19); p.closePath();
                g.setColor(Color.WHITE); g.fill(p); stroke(g, DARK, 1.8f); g.draw(p);
                break;
            }
            case "text": {
                label(g, "T", DARK, 24, 26f);
                stroke(g, BLUE, 2.4f); g.draw(new Line2D.Float(4, 29, 28, 29));
                break;
            }
            case "pen": {
                Path2D p = new Path2D.Float();
                p.moveTo(6, 26); p.lineTo(8, 19); p.lineTo(22, 5); p.lineTo(27, 10); p.lineTo(13, 24); p.closePath();
                g.setColor(new Color(0xFFCA28)); g.fill(p); stroke(g, DARK, 1.6f); g.draw(p);
                g.draw(new Line2D.Float(19, 8, 24, 13));
                g.setColor(DARK); Path2D t = new Path2D.Float(); t.moveTo(6, 26); t.lineTo(8, 19); t.lineTo(13, 24); t.closePath(); g.fill(t);
                break;
            }
            case "highlight": {
                g.setColor(new Color(0xFFEB3B)); g.fill(new RoundRectangle2D.Float(3, 10, 26, 12, 3, 3));
                label(g, "ab", DARK, 20, 12f);
                break;
            }
            case "rect": {
                stroke(g, BLUE, 2.6f); g.draw(new Rectangle2D.Float(5, 7, 22, 18));
                break;
            }
            case "ellipse": {
                stroke(g, BLUE, 2.6f); g.draw(new Ellipse2D.Float(4, 6, 24, 20));
                break;
            }
            case "line": {
                stroke(g, BLUE, 2.8f); g.draw(new Line2D.Float(6, 26, 26, 6));
                break;
            }
            case "arrow": {
                stroke(g, BLUE, 2.8f); g.draw(new Line2D.Float(6, 26, 25, 7));
                Path2D a = new Path2D.Float(); a.moveTo(28, 4); a.lineTo(27, 15); a.lineTo(17, 5); a.closePath();
                g.setColor(BLUE); g.fill(a);
                break;
            }
            case "whiteout": {
                g.setColor(Color.WHITE); stroke(g, DARK, 1.8f);
                Path2D p = new Path2D.Float();
                p.moveTo(4, 20); p.lineTo(16, 6); p.lineTo(28, 14); p.lineTo(18, 28); p.lineTo(10, 28); p.closePath();
                g.fill(p); g.draw(p);
                g.setColor(new Color(0xF8BBD0)); Path2D q = new Path2D.Float(); q.moveTo(4, 20); q.lineTo(16, 6); q.lineTo(21, 9.5f); q.lineTo(9, 24); q.closePath(); g.fill(q);
                stroke(g, DARK, 1.8f); g.draw(p);
                break;
            }
            case "image": {
                g.setColor(new Color(0xE3F2FD)); g.fill(new Rectangle2D.Float(3, 5, 26, 22));
                stroke(g, BLUE, 1.8f); g.draw(new Rectangle2D.Float(3, 5, 26, 22));
                g.setColor(new Color(0xFFC107)); g.fill(new Ellipse2D.Float(19, 9, 6, 6));
                g.setColor(GREEN);
                Path2D m = new Path2D.Float(); m.moveTo(4, 26); m.lineTo(12, 14); m.lineTo(18, 22); m.lineTo(22, 18); m.lineTo(28, 26); m.closePath(); g.fill(m);
                break;
            }
            case "table": {
                g.setColor(Color.WHITE); g.fill(new Rectangle2D.Float(4, 6, 24, 20));
                stroke(g, BLUE, 1.8f);
                g.draw(new Rectangle2D.Float(4, 6, 24, 20));
                g.draw(new Line2D.Float(4, 13, 28, 13)); g.draw(new Line2D.Float(4, 20, 28, 20)); g.draw(new Line2D.Float(12, 6, 12, 26)); g.draw(new Line2D.Float(20, 6, 20, 26));
                break;
            }
            case "edit": {
                page(g, Color.WHITE, DARK);
                stroke(g, BLUE, 3f); g.draw(new Line2D.Float(13, 24, 28, 9));
                g.setColor(BLUE); Path2D t = new Path2D.Float(); t.moveTo(10, 28); t.lineTo(11, 22); t.lineTo(16, 27); t.closePath(); g.fill(t);
                break;
            }
            case "organize": {
                for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                    g.setColor(Color.WHITE); g.fill(new Rectangle2D.Float(3 + i * 14, 3 + j * 14, 12, 12));
                    stroke(g, BLUE, 1.8f); g.draw(new Rectangle2D.Float(3 + i * 14, 3 + j * 14, 12, 12));
                }
                break;
            }
            case "extract": {
                page(g, Color.WHITE, DARK);
                stroke(g, GREEN, 3f); g.draw(new Line2D.Float(14, 24, 28, 24));
                g.draw(new Line2D.Float(23, 19, 28, 24)); g.draw(new Line2D.Float(23, 29, 28, 24));
                break;
            }
            case "delete": {
                page(g, Color.WHITE, DARK);
                g.setColor(RED); g.fill(new Ellipse2D.Float(14, 15, 16, 16));
                stroke(g, Color.WHITE, 2.4f); g.draw(new Line2D.Float(18, 19, 26, 27)); g.draw(new Line2D.Float(26, 19, 18, 27));
                break;
            }
            case "split": {
                page(g, Color.WHITE, DARK);
                stroke(g, RED, 2f); g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[]{3f, 2f}, 0));
                g.draw(new Line2D.Float(3, 16, 30, 16));
                break;
            }
            case "update": {
                stroke(g, GREEN, 3f);
                g.draw(new Arc2D.Float(5, 5, 22, 22, 30, 200, Arc2D.OPEN));
                g.draw(new Arc2D.Float(5, 5, 22, 22, 210, 200, Arc2D.OPEN));
                break;
            }
            case "info": {
                g.setColor(BLUE); g.fill(new Ellipse2D.Float(3, 3, 26, 26));
                label(g, "i", Color.WHITE, 23, 20f);
                break;
            }
            case "prefs": {
                stroke(g, DARK, 2f);
                for (int i = 0; i < 3; i++) {
                    float y = 8 + i * 8;
                    g.draw(new Line2D.Float(4, y, 28, y));
                    g.setColor(BLUE); g.fill(new Ellipse2D.Float(8 + i * 7, y - 3.5f, 7, 7)); stroke(g, DARK, 2f);
                }
                break;
            }
            case "folder": {
                draw(g, "open");
                break;
            }
            case "computer": {
                g.setColor(Color.WHITE); stroke(g, DARK, 2f);
                g.fill(new RoundRectangle2D.Float(4, 5, 24, 16, 3, 3)); g.draw(new RoundRectangle2D.Float(4, 5, 24, 16, 3, 3));
                g.setColor(DARK); g.fill(new Rectangle2D.Float(12, 22, 8, 3)); g.fill(new RoundRectangle2D.Float(8, 25, 16, 3, 2, 2));
                break;
            }
            case "search": {
                draw(g, "zoom");
                break;
            }
            default: {
                g.setColor(Color.GRAY); g.fill(new Ellipse2D.Float(6, 6, 20, 20));
            }
        }
    }
}
