package com.elena.pdfviewer.conv;

import java.util.ArrayList;
import java.util.List;

/** Tukar teks biasa kepada halaman PDF (fon lebar tetap, baris asal dikekalkan). */
public final class TextToPdf {
    private TextToPdf() {}

    public static void convert(String text, PageSink m) {
        final float pw = 595.3f, ph = 841.9f, mg = 48f, size = 10.5f;
        float width = pw - 2 * mg;
        float y = mg;
        boolean open = false;
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (String line : lines) {
            line = line.replace("\t", "    ");
            List<TextFlow.Run> runs = new ArrayList<>();
            TextFlow.Run r = new TextFlow.Run();
            r.size = size;
            r.family = PageSink.MONO;
            r.text = line;
            runs.add(r);
            TextFlow f = TextFlow.layout(m, runs, width, 0, 1.2f, 0, 36f, "left");
            for (int i = 0; i < f.lineCount(); i++) {
                float h = f.lineHeight(i);
                if (!open || y + h > ph - mg) {
                    m.newPage(pw, ph);
                    open = true;
                    y = mg;
                }
                f.drawLine(m, i, mg, y);
                y += h;
            }
        }
        if (!open) m.newPage(pw, ph);
    }
}
