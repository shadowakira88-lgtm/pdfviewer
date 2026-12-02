package com.elena.pdfviewer.conv;

/** Sasaran lukisan yang diabstrakkan: pada Android ia PdfDocument, dalam ujian ia gambar AWT. */
public interface PageSink {
    int SANS = 0, SERIF = 1, MONO = 2;

    void newPage(float w, float h);

    float measure(String s, float size, boolean bold, boolean italic, int family);

    /** Teks dengan garis asas di y. */
    void text(String s, float x, float baseline, float size, boolean bold, boolean italic,
              int family, int argb, boolean underline, boolean strike);

    void line(float x1, float y1, float x2, float y2, float width, int argb);

    /** fill/stroke = 0 bermakna tiada. */
    void rect(float x, float y, float w, float h, int fillArgb, int strokeArgb, float strokeWidth);

    void ellipse(float x, float y, float w, float h, int fillArgb, int strokeArgb, float strokeWidth);

    void image(byte[] data, float x, float y, float w, float h);

    /** Saiz piksel semula jadi {w, h}, atau null jika format tidak disokong. */
    float[] imageSize(byte[] data);

    void clip(float x, float y, float w, float h);

    void unclip();

    /**
     * Kawasan boleh diketuk untuk suntingan terus (koordinat pt pada halaman semasa).
     * id: perenggan (docx) atau sel (xlsx, lihat XlsxToPdf.cellId). size: saiz fon pt.
     */
    default void hit(long id, float x, float y, float w, float h, float size) {}
}
