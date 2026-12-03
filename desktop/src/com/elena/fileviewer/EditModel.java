package com.elena.fileviewer;

import com.elena.fileviewer.Geom.RectF;
import com.elena.fileviewer.Items.ImageItem;
import com.elena.fileviewer.Items.Item;
import com.elena.fileviewer.Items.TextItem;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** Senarai suntingan tertunda + sejarah undo/redo (salinan penuh setiap kali). */
public final class EditModel {
    public final ArrayList<Item> items = new ArrayList<>();
    private final ArrayList<List<Item>> undo = new ArrayList<>();
    private final ArrayList<List<Item>> redo = new ArrayList<>();

    private List<Item> snapshot() {
        List<Item> s = new ArrayList<>();
        for (Item i : items) s.add(i.copy());
        return s;
    }

    /** Panggil SEBELUM mengubah apa-apa. */
    public void checkpoint() {
        undo.add(snapshot());
        if (undo.size() > 60) undo.remove(0);
        redo.clear();
    }

    /** Buang checkpoint terakhir (perubahan dibatalkan sebelum sebarang kesan). */
    public void dropLastCheckpoint() {
        if (!undo.isEmpty()) undo.remove(undo.size() - 1);
    }

    public boolean canUndo() { return !undo.isEmpty(); }

    public boolean canRedo() { return !redo.isEmpty(); }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.add(snapshot());
        List<Item> prev = undo.remove(undo.size() - 1);
        items.clear();
        items.addAll(prev);
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.add(snapshot());
        List<Item> next = redo.remove(redo.size() - 1);
        items.clear();
        items.addAll(next);
        return true;
    }

    public void clear() {
        items.clear();
        undo.clear();
        redo.clear();
    }

    /** Item yang benar-benar perlu ditulis ke PDF. */
    public List<Item> effective() {
        List<Item> out = new ArrayList<>();
        for (Item i : items) {
            if (i instanceof ImageItem && ((ImageItem) i).untouched()) continue;
            if (i instanceof TextItem && ((TextItem) i).untouched()) continue;
            out.add(i);
        }
        return out;
    }

    /** Ambil warna latar dan warna teks dari imej halaman yang telah dirender. */
    public static final class ColorSampler {
        private ColorSampler() {}

        private static int median(int[] vals, int n, int shift) {
            int[] a = new int[n];
            for (int i = 0; i < n; i++) a[i] = (vals[i] >> shift) & 0xFF;
            java.util.Arrays.sort(a);
            return a[n / 2];
        }

        private static int px(BufferedImage b, int x, int y) {
            return b.getRGB(Math.max(0, Math.min(b.getWidth() - 1, x)), Math.max(0, Math.min(b.getHeight() - 1, y)));
        }

        /** Warna sekeliling kawasan r (titik halaman); ppp = piksel per titik. */
        public static int background(BufferedImage bmp, RectF r, float ppp) {
            int l = (int) (r.left * ppp), t = (int) (r.top * ppp), rr = (int) (r.right * ppp), b = (int) (r.bottom * ppp);
            int pad = 3;
            List<int[]> pts = new ArrayList<>();
            int stepX = Math.max(1, (rr - l) / 30), stepY = Math.max(1, (b - t) / 30);
            for (int x = l; x <= rr; x += stepX) { pts.add(new int[]{x, t - pad}); pts.add(new int[]{x, b + pad}); }
            for (int y = t; y <= b; y += stepY) { pts.add(new int[]{l - pad, y}); pts.add(new int[]{rr + pad, y}); }
            if (pts.isEmpty()) return Geom.WHITE;
            int[] vals = new int[pts.size()];
            for (int i = 0; i < vals.length; i++) vals[i] = px(bmp, pts.get(i)[0], pts.get(i)[1]);
            return Geom.rgb(median(vals, vals.length, 16), median(vals, vals.length, 8), median(vals, vals.length, 0));
        }

        private static int dist(int a, int b) {
            return Math.abs(Geom.red(a) - Geom.red(b)) + Math.abs(Geom.green(a) - Geom.green(b)) + Math.abs(Geom.blue(a) - Geom.blue(b));
        }

        /** Warna piksel dalam kawasan yang paling berbeza dari latar = warna teks. */
        public static int text(BufferedImage bmp, RectF r, float ppp, int bg) {
            int w = bmp.getWidth() - 1, h = bmp.getHeight() - 1;
            int l = Math.max(0, Math.min(w, (int) (r.left * ppp))), t = Math.max(0, Math.min(h, (int) (r.top * ppp)));
            int rr = Math.max(l, Math.min(w, (int) (r.right * ppp))), b = Math.max(t, Math.min(h, (int) (r.bottom * ppp)));
            int stepX = Math.max(1, (rr - l) / 40), stepY = Math.max(1, (b - t) / 40);
            int best = bg, bestD = -1;
            for (int y = t; y <= b; y += stepY) {
                for (int x = l; x <= rr; x += stepX) {
                    int c = bmp.getRGB(x, y);
                    int d = dist(c, bg);
                    if (d > bestD) { bestD = d; best = c; }
                }
            }
            if (bestD < 90) {
                int lum = (Geom.red(bg) * 299 + Geom.green(bg) * 587 + Geom.blue(bg) * 114) / 1000;
                return lum > 128 ? Geom.BLACK : Geom.WHITE;
            }
            return Geom.rgb(Geom.red(best), Geom.green(best), Geom.blue(best));
        }
    }
}
