package android.print;

import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import java.io.File;

/** Menulis kandungan WebView terus ke fail PDF tanpa dialog cetak (perlu berada dalam pakej android.print). */
public final class PdfPrint {
    public interface Done {
        void ok();
        void fail(String message);
    }

    private PdfPrint() {}

    public static void print(final PrintDocumentAdapter adapter, final File out, final Done cb) {
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                .setMinMargins(new PrintAttributes.Margins(400, 400, 400, 400))
                .build();
        adapter.onStart();
        adapter.onLayout(null, attrs, new CancellationSignal(), new PrintDocumentAdapter.LayoutResultCallback() {
            @Override
            public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                try {
                    final ParcelFileDescriptor fd = ParcelFileDescriptor.open(out,
                            ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
                    adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, fd, new CancellationSignal(),
                            new PrintDocumentAdapter.WriteResultCallback() {
                                @Override
                                public void onWriteFinished(PageRange[] pages) {
                                    try { fd.close(); } catch (Exception ignored) { }
                                    adapter.onFinish();
                                    cb.ok();
                                }

                                @Override
                                public void onWriteFailed(CharSequence error) {
                                    try { fd.close(); } catch (Exception ignored) { }
                                    cb.fail(String.valueOf(error));
                                }
                            });
                } catch (Exception e) {
                    cb.fail(String.valueOf(e.getMessage()));
                }
            }

            @Override
            public void onLayoutFailed(CharSequence error) {
                cb.fail(String.valueOf(error));
            }
        }, null);
    }
}
