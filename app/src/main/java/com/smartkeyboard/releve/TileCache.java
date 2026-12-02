package com.smartkeyboard.releve;

import android.content.Context;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Cache disque des tuiles/styles de la carte 3D: une tuile vue (ou telechargee) une fois reste disponible sans
 * Internet. Seuls les serveurs de cartes connus sont concernes; le reste de la page n'est pas touche.
 */
final class TileCache {
    private TileCache() {
    }

    private static final long MAX_BYTES = 900L * 1024 * 1024;
    private static final long KEEP_BYTES = 750L * 1024 * 1024;
    private static int writes = 0;

    private static boolean allowed(String host) {
        return host != null && (host.endsWith("arcgisonline.com") || host.endsWith("cartocdn.com")
                || host.endsWith("openfreemap.org"));
    }

    static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "tilecache");
        d.mkdirs();
        return d;
    }

    private static String hash(String s) {
        try {
            byte[] b = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static Map<String, String> cors() {
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "max-age=86400");
        return h;
    }

    private static WebResourceResponse resp(String mime, byte[] data) {
        return new WebResourceResponse(mime, null, 200, "OK", cors(), new ByteArrayInputStream(data));
    }

    /** Null = laisser le WebView faire (page locale, autres hotes). */
    static WebResourceResponse get(Context c, WebResourceRequest rq) {
        try {
            if (rq == null || !"GET".equalsIgnoreCase(rq.getMethod())) return null;
            String url = rq.getUrl().toString();
            if (!url.startsWith("https://") || !allowed(rq.getUrl().getHost())) return null;
            File d = dir(c);
            String k = hash(url);
            File bin = new File(d, k + ".bin"), meta = new File(d, k + ".mime");
            if (bin.exists() && meta.exists()) {
                String mime = new String(readAll(new FileInputStream(meta)), "UTF-8").trim();
                byte[] data = readAll(new FileInputStream(bin));
                bin.setLastModified(System.currentTimeMillis());
                return resp(mime.isEmpty() ? "application/octet-stream" : mime, data);
            }
            HttpURLConnection cn = (HttpURLConnection) new URL(url).openConnection();
            cn.setConnectTimeout(6000);
            cn.setReadTimeout(15000);
            cn.setRequestProperty("User-Agent", "ReleveClavier/1.0 (offline map cache)");
            if (cn.getResponseCode() != 200) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", cors(),
                        new ByteArrayInputStream(new byte[0]));
            }
            String mime = cn.getContentType();
            if (mime == null) mime = "application/octet-stream";
            int sc = mime.indexOf(';');
            if (sc > 0) mime = mime.substring(0, sc);
            byte[] data = readAll(cn.getInputStream());
            if (data.length > 0 && data.length < 8 * 1024 * 1024) {
                File t = new File(d, k + ".tmp");
                try (FileOutputStream o = new FileOutputStream(t)) {
                    o.write(data);
                }
                try (FileOutputStream o = new FileOutputStream(meta)) {
                    o.write(mime.getBytes("UTF-8"));
                }
                if (!t.renameTo(bin)) {
                    bin.delete();
                    t.renameTo(bin);
                }
                if (++writes % 200 == 0) trim(d);
            }
            return resp(mime, data);
        } catch (Throwable t) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", cors(),
                    new ByteArrayInputStream(new byte[0]));
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (InputStream i = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = i.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    static long size(Context c) {
        long n = 0;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    static void clear(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
    }

    private static synchronized void trim(File d) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        long total = 0;
        for (File f : fs) total += f.length();
        if (total <= MAX_BYTES) return;
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : fs) {
            if (total <= KEEP_BYTES) break;
            total -= f.length();
            f.delete();
        }
    }
}
