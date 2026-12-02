package com.smartkeyboard.releve;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.speech.tts.TextToSpeech;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;

/**
 * Carte 3D (MapLibre GL JS): inclinaison, rotation, batiments en 3D, regroupement des compteurs, cache hors ligne.
 * Ecran separe: la carte existante (MapActivity) reste inchangee.
 */
public class Map3dActivity extends Activity {

    private WebView web;
    private GeolocationPermissions.Callback pendingGeo;
    private String pendingOrigin;
    private TextToSpeech tts;
    private boolean ttsOk;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean lib = false;
        try {
            String[] fs = getAssets().list("map3d");
            if (fs != null) for (String f : fs) if (f.equals("maplibre-gl.js")) lib = true;
        } catch (Throwable ignored) {
        }
        if (!lib) {
            Toast.makeText(this, "Carte 3D indisponible: bibliothèque non incluse dans cette version", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#1b1f27"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        try {
            tts = new TextToSpeech(getApplicationContext(), st -> {
                if (st != TextToSpeech.SUCCESS) return;
                try {
                    int r = tts.setLanguage(Locale.FRANCE);
                    ttsOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                    if (!ttsOk) ttsOk = true; // voix par defaut du telephone
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
        web.addJavascriptInterface(new Bridge(), "KB");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest rq) {
                if ("https://kb.local/rtl.js".equals(rq.getUrl().toString())) {
                    try {
                        InputStream in = getAssets().open("map3d/rtl.js");
                        HashMap<String, String> h = new HashMap<>();
                        h.put("Access-Control-Allow-Origin", "*");
                        return new WebResourceResponse("application/javascript", "utf-8", 200, "OK", h, in);
                    } catch (Throwable e) {
                        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(),
                                new ByteArrayInputStream(new byte[0]));
                    }
                }
                WebResourceResponse r = TileCache.get(Map3dActivity.this, rq);
                return r != null ? r : super.shouldInterceptRequest(v, rq);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (hasLocation()) {
                    cb.invoke(origin, true, false);
                } else {
                    pendingGeo = cb;
                    pendingOrigin = origin;
                    if (Build.VERSION.SDK_INT >= 23) {
                        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION}, 77);
                    }
                }
            }
        });
        setContentView(web, new ViewGroup.LayoutParams(-1, -1));
        web.loadUrl("file:///android_asset/map3d/map3d.html");
    }

    private boolean hasLocation() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 77 && pendingGeo != null) {
            boolean ok = false;
            for (int r : res) if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            pendingGeo.invoke(pendingOrigin, ok, false);
            pendingGeo = null;
        }
    }

    @Override
    public void onBackPressed() {
        finish();
    }

    @Override
    protected void onDestroy() {
        try {
            if (tts != null) {
                tts.stop();
                tts.shutdown();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (web != null) web.destroy();
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private class Bridge {
        @JavascriptInterface
        public String focusId() {
            String k = getIntent().getStringExtra(MapActivity.EXTRA_KEY);
            return k == null ? "" : k;
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(Map3dActivity.this::finish);
        }

        @JavascriptInterface
        public String meters() {
            return MapActivity.metersJson();
        }

        @JavascriptInterface
        public void gmaps(double lat, double lon) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void speak(String t) {
            try {
                if (tts != null && ttsOk && t != null && !t.isEmpty())
                    tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "nav");
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void stopSpeak() {
            try {
                if (tts != null) tts.stop();
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public String roadsGet() {
            try {
                File f = new File(getFilesDir(), "roads3d.json");
                if (!f.exists()) return "";
                byte[] b = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int o = 0;
                    while (o < b.length) {
                        int n = in.read(b, o, b.length - o);
                        if (n < 0) break;
                        o += n;
                    }
                }
                return new String(b, "UTF-8");
            } catch (Throwable e) {
                return "";
            }
        }

        @JavascriptInterface
        public void roadsPut(String json) {
            try {
                File f = new File(getFilesDir(), "roads3d.json.tmp");
                try (FileOutputStream o = new FileOutputStream(f)) {
                    o.write(json.getBytes("UTF-8"));
                }
                f.renameTo(new File(getFilesDir(), "roads3d.json"));
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public String cacheInfo() {
            return String.valueOf(TileCache.size(Map3dActivity.this) / (1024 * 1024));
        }

        @JavascriptInterface
        public void clearCache() {
            TileCache.clear(Map3dActivity.this);
        }
    }
}
