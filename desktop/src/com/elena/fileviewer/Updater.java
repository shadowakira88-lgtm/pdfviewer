package com.elena.fileviewer;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Semak versi terkini di GitHub Releases dan muat turun pemasang/zip Windows. */
public final class Updater {
    private Updater() {}

    public static final String API = "https://api.github.com/repos/shadowakira88-lgtm/pdfviewer/releases/latest";

    public static final class Info {
        public final String tag, url, assetName, notes;
        public final boolean newer;

        Info(String tag, String url, String assetName, String notes, boolean newer) {
            this.tag = tag; this.url = url; this.assetName = assetName; this.notes = notes; this.newer = newer;
        }
    }

    public static String currentVersion() {
        try (InputStream in = Updater.class.getResourceAsStream("/version.txt")) {
            if (in != null) return new String(in.readAllBytes()).trim();
        } catch (Exception ignored) {}
        return "dev";
    }

    static int[] parse(String v) {
        Matcher m = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)").matcher(v == null ? "" : v);
        if (!m.find()) return null;
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
    }

    public static boolean isNewer(String latest, String current) {
        int[] a = parse(latest), b = parse(current);
        if (a == null) return false;
        if (b == null) return true;
        for (int i = 0; i < 3; i++) if (a[i] != b[i]) return a[i] > b[i];
        return false;
    }

    private static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        return m.find() ? m.group(1).replace("\\n", "\n").replace("\\r", "").replace("\\\"", "\"").replace("\\\\", "\\") : null;
    }

    /** Pilih aset Windows: pemasang .exe dahulu, jika tiada fail zip. */
    public static Info check() throws Exception {
        HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpResponse<String> r = c.send(HttpRequest.newBuilder(URI.create(API)).header("Accept", "application/vnd.github+json")
                .timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new java.io.IOException("GitHub answered " + r.statusCode());
        String body = r.body();
        String tag = field(body, "tag_name");
        String notes = field(body, "body");
        String exe = null, zip = null;
        Matcher m = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
        while (m.find()) {
            String u = m.group(1);
            String lower = u.toLowerCase();
            if (lower.endsWith(".exe")) exe = u;
            else if (lower.endsWith("windows.zip") || lower.endsWith("-windows.zip")) zip = u;
        }
        String url = exe != null ? exe : zip;
        String name = url == null ? null : url.substring(url.lastIndexOf('/') + 1);
        return new Info(tag, url, name, notes, tag != null && isNewer(tag, currentVersion()));
    }

    public static File download(Info info, java.util.function.IntConsumer progress) throws Exception {
        File dir = new File(System.getProperty("user.home"), "Downloads");
        if (!dir.isDirectory()) dir = new File(System.getProperty("java.io.tmpdir"));
        File out = new File(dir, info.assetName);
        HttpClient c = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.ALWAYS).connectTimeout(Duration.ofSeconds(15)).build();
        HttpResponse<InputStream> r = c.send(HttpRequest.newBuilder(URI.create(info.url)).build(), HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() != 200) throw new java.io.IOException("Download failed (" + r.statusCode() + ")");
        long total = r.headers().firstValueAsLong("Content-Length").orElse(-1);
        File tmp = new File(out.getPath() + ".part");
        try (InputStream in = r.body(); java.io.OutputStream o = Files.newOutputStream(tmp.toPath())) {
            byte[] buf = new byte[65536];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                if (total > 0 && progress != null) progress.accept((int) (done * 100 / total));
            }
        }
        Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return out;
    }
}
