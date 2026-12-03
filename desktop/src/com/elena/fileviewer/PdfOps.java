package com.elena.fileviewer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Alat Organize: gabung, pecah, buang, ekstrak dan susun semula halaman. */
public final class PdfOps {
    private PdfOps() {}

    /** Satu halaman dalam susunan baharu: asal (indeks 0, atau -1 = halaman kosong) + putaran tambahan. */
    public static final class PageSpec {
        public final int source;
        public int extraRotation;
        public float blankW = 595f, blankH = 842f;

        public PageSpec(int source, int extraRotation) { this.source = source; this.extraRotation = extraRotation; }
    }

    /** "1-3, 5, 8-" -> indeks 0 (mengikut urutan ditaip, tanpa pendua dibuang). Lontar IllegalArgumentException jika salah. */
    public static List<Integer> parseRanges(String spec, int pageCount) {
        List<Integer> out = new ArrayList<>();
        if (spec == null || spec.trim().isEmpty()) throw new IllegalArgumentException("Enter page numbers, for example 1-3, 5");
        for (String part : spec.split("[,;]")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int a, b;
            try {
                if (p.contains("-")) {
                    String[] ab = p.split("-", -1);
                    a = ab[0].trim().isEmpty() ? 1 : Integer.parseInt(ab[0].trim());
                    b = ab.length < 2 || ab[1].trim().isEmpty() ? pageCount : Integer.parseInt(ab[1].trim());
                } else {
                    a = b = Integer.parseInt(p);
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("\"" + p + "\" is not a valid page or range");
            }
            if (a < 1 || b < 1 || a > pageCount || b > pageCount) {
                throw new IllegalArgumentException("Pages must be between 1 and " + pageCount);
            }
            if (a <= b) for (int i = a; i <= b; i++) out.add(i - 1);
            else for (int i = a; i >= b; i--) out.add(i - 1);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("Enter page numbers, for example 1-3, 5");
        return out;
    }

    public static int pageCount(File f) throws IOException {
        try (PDDocument d = Pdf.load(f)) {
            return d.getNumberOfPages();
        }
    }

    public static void merge(List<File> files, File dst) throws IOException {
        PDFMergerUtility m = new PDFMergerUtility();
        for (File f : files) m.addSource(f);
        m.setDestinationFileName(dst.getAbsolutePath());
        m.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly());
    }

    /** Ekstrak halaman (ikut urutan diberi) ke fail baharu. */
    public static void extract(File src, File dst, List<Integer> pages) throws IOException {
        List<PageSpec> specs = new ArrayList<>();
        for (int p : pages) specs.add(new PageSpec(p, 0));
        organize(src, dst, specs);
    }

    /** Buang halaman; sekurang-kurangnya satu halaman mesti tinggal. */
    public static void remove(File src, File dst, List<Integer> pages) throws IOException {
        try (PDDocument d = Pdf.load(src)) {
            java.util.TreeSet<Integer> del = new java.util.TreeSet<>(pages);
            if (del.size() >= d.getNumberOfPages()) throw new IllegalArgumentException("You cannot remove every page");
            for (int i : del.descendingSet()) d.removePage(i);
            d.save(dst);
        }
    }

    /** Pecah mengikut kumpulan halaman; setiap kumpulan jadi satu fail. Pulangkan fail yang dihasilkan. */
    public static List<File> split(File src, File outDir, String base, List<List<Integer>> groups) throws IOException {
        List<File> out = new ArrayList<>();
        if (!outDir.exists() && !outDir.mkdirs()) throw new IOException("Could not create " + outDir);
        int n = 1;
        for (List<Integer> g : groups) {
            File f = new File(outDir, base + "_part" + n + ".pdf");
            extract(src, f, g);
            out.add(f);
            n++;
        }
        return out;
    }

    /** Pecah setiap N halaman. */
    public static List<List<Integer>> everyN(int pageCount, int n) {
        List<List<Integer>> g = new ArrayList<>();
        for (int i = 0; i < pageCount; i += n) {
            List<Integer> l = new ArrayList<>();
            for (int k = i; k < Math.min(pageCount, i + n); k++) l.add(k);
            g.add(l);
        }
        return g;
    }

    /** Bina PDF baharu daripada senarai halaman (susun semula, putar, sisip kosong, duplikasi). */
    public static void organize(File src, File dst, List<PageSpec> specs) throws IOException {
        if (specs.isEmpty()) throw new IllegalArgumentException("The document needs at least one page");
        try (PDDocument s = Pdf.load(src); PDDocument d = new PDDocument()) {
            for (PageSpec sp : specs) {
                if (sp.source < 0) {
                    d.addPage(new PDPage(new PDRectangle(sp.blankW, sp.blankH)));
                } else {
                    PDPage p = d.importPage(s.getPage(sp.source));
                    p.setRotation(((p.getRotation() + sp.extraRotation) % 360 + 360) % 360);
                }
            }
            d.save(dst);
        }
    }
}
