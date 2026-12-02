package com.smartkeyboard.releve;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Carte integree (copie de la carte de Smart Remplacement): fond de carte en cache, rotation a deux doigts,
 * position GPS, itineraire hors ligne. La page est dans assets/map/map.html; les compteurs viennent du tableau.
 */
public class MapActivity extends Activity {

    static final String EXTRA_KEY = "key";
    private WebView web;
    private GeolocationPermissions.Callback pendingGeo;
    private String pendingOrigin;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#e8e6df"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.addJavascriptInterface(new Bridge(), "KB");
        web.setWebViewClient(new WebViewClient());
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
        web.loadUrl("file:///android_asset/map/map.html");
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
            if (web != null) {
                web.destroy();
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private static String noZeros(String t) {
        String s = t == null ? "" : t.trim().replaceFirst("^0+(?=\\d)", "");
        return s;
    }

    static String metersJson() {
    JSONArray out = new JSONArray();
    try {
        for (Meters.Row r : Meters.ROWS) {
            try {
                String[] g = TableActivity.mapPoint(Meters.gpsOf(r));
                if (g == null) continue;
                boolean on = r.oldIdx.matches("\\d{1,9}"), nn = r.newIdx.matches("\\d{1,9}");
                boolean bad = false;
                if (on && nn) {
                    long cons = Long.parseLong(r.newIdx) - Long.parseLong(r.oldIdx);
                    bad = cons < 0 || Smart.high(r, cons);
                }
                JSONObject o = new JSONObject();
                o.put("id", r.key);
                o.put("num", noZeros(r.compteur));
                o.put("contrat", Meters.contractOf(r));
                o.put("nom", Meters.nameOf(r));
                o.put("adresse", Meters.addressOf(r));
                o.put("gps", g[0] + ", " + g[1]);
                o.put("tour", Meters.tourneeOf(r).trim());
                o.put("ancien", noZeros(r.oldIdx));
                o.put("nouveau", noZeros(r.newIdx));
                o.put("conso", on && nn ? String.valueOf(Long.parseLong(r.newIdx) - Long.parseLong(r.oldIdx)) : "");
                o.put("etat", bad ? "Problème" : (nn ? "Terminé" : "À faire"));
                if (nn) o.put("rep", new JSONObject());
                out.put(o);
            } catch (Throwable ignored) {
            }
        }
    } catch (Throwable ignored) {
    }
    return out.toString();
}

    /** Methodes appelees par la page de la carte. */
    private class Bridge {
        @JavascriptInterface
        public String focusId() {
            String k = getIntent().getStringExtra(EXTRA_KEY);
            return k == null ? "" : k;
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(MapActivity.this::finish);
        }

        @JavascriptInterface
        public String meters() {
            return metersJson();
        }

        @JavascriptInterface
        public void open3d() {
            runOnUiThread(() -> startActivity(new android.content.Intent(MapActivity.this, Map3dActivity.class)
                    .putExtra(EXTRA_KEY, getIntent().getStringExtra(EXTRA_KEY))));
        }
    }
}
