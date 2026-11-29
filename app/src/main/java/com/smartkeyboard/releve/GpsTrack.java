package com.smartkeyboard.releve;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.concurrent.ConcurrentHashMap;

/**
 * GPS relevé sur le terrain. Regles: actif seulement pour la saisie manuelle (jamais pendant l'automatisation
 * groupee); un point valide du tableau n'est jamais remplace; il n'est corrige que s'il est faux (ecart > 120 m);
 * un compteur sans point valide recoit le point releve. Les points releves sont gardes a part (gps_fix.tsv), le
 * tableau importe n'est pas modifie.
 */
final class GpsTrack {
    private GpsTrack() {
    }

    static final double MAX_ACC = 30;      // metres: au-dela le point est ignore
    static final double WRONG_DIST = 120;  // metres: ecart a partir duquel le point du tableau est juge faux

    private static final ConcurrentHashMap<String, String[]> FIX = new ConcurrentHashMap<>();
    private static boolean loaded = false;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static LocationManager lm;
    private static LocationListener ll;
    private static Location best;
    private static long armT = 0;

    static boolean enabled(Context c) {
        try {
            return c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("gpsAuto", false);
        } catch (Throwable t) {
            return false;
        }
    }

    static void setEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean("gpsAuto", on).apply();
        } catch (Throwable ignored) {
        }
        if (!on) disarm();
    }

    static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean hasBackground(Context c) {
        return Build.VERSION.SDK_INT < 29
                || c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------------------------------------------------------------- points releves

    static synchronized void load(Context c) {
        if (loaded) return;
        loaded = true;
        File f = new File(c.getApplicationContext().getFilesDir(), "gps_fix.tsv");
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length >= 4) FIX.put(p[0], new String[]{p[1], p[2], p[3], p.length > 4 ? p[4] : ""});
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void save(Context c) {
        File f = new File(c.getApplicationContext().getFilesDir(), "gps_fix.tsv");
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8")) {
            for (java.util.Map.Entry<String, String[]> e : FIX.entrySet()) {
                String[] v = e.getValue();
                w.write(e.getKey() + "\t" + v[0] + "\t" + v[1] + "\t" + v[2] + "\t" + v[3] + "\n");
            }
        } catch (Throwable t) {
            return;
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            tmp.renameTo(f);
        }
    }

    /** Point releve pour ce compteur ({lat, lon}) ou null. */
    static String[] override(String key) {
        String[] v = FIX.get(key);
        return v == null ? null : new String[]{v[0], v[1]};
    }

    // ---------------------------------------------------------------- ecoute

    /** Demarre l'ecoute (a l'arrivee sur un compteur, en saisie manuelle). S'arrete seule apres 90 s. */
    static void arm(final Context c) {
        try {
            if (!enabled(c) || !hasPermission(c)) return;
            armT = android.os.SystemClock.uptimeMillis();
            if (ll != null) return;
            lm = (LocationManager) c.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            ll = new LocationListener() {
                @Override
                public void onLocationChanged(Location l) {
                    if (l == null) return;
                    if (best == null || l.getAccuracy() <= best.getAccuracy() * 1.3
                            || l.getTime() - best.getTime() > 20000) best = l;
                }

                @Override
                public void onStatusChanged(String p, int s, Bundle e) {
                }

                @Override
                public void onProviderEnabled(String p) {
                }

                @Override
                public void onProviderDisabled(String p) {
                }
            };
            try {
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                    lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, ll, Looper.getMainLooper());
            } catch (Throwable ignored) {
            }
            H.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (android.os.SystemClock.uptimeMillis() - armT >= 90000) disarm();
                    else H.postDelayed(this, 15000);
                }
            }, 15000);
        } catch (Throwable ignored) {
        }
    }

    static void disarm() {
        try {
            if (lm != null && ll != null) lm.removeUpdates(ll);
        } catch (Throwable ignored) {
        }
        ll = null;
        best = null;
    }

    private static double meters(double la1, double lo1, double la2, double lo2) {
        double k = Math.cos(la1 * Math.PI / 180);
        return Math.hypot((lo2 - lo1) * 111320 * k, (la2 - la1) * 110540);
    }

    // ---------------------------------------------------------------- decisions

    /**
     * Appelee quand la saisie manuelle d'un index est enregistree. Renvoie un message pour le journal, ou null.
     * Jamais pendant l'automatisation groupee.
     */
    static String onSent(Context c, Meters.Row r) {
        try {
            if (!enabled(c) || ScanService.autoRunning || r == null) return null;
            load(c);
            Location f = best;
            if (f == null) return "GPS: aucun point recu (" + (hasPermission(c) ? "pas de fix" : "autorisation absente") + ")";
            if (System.currentTimeMillis() - f.getTime() > 60000) return "GPS: dernier point trop ancien, ignore";
            if (f.getAccuracy() > MAX_ACC) return "GPS: precision " + Math.round(f.getAccuracy()) + " m insuffisante, ignore";
            double la = f.getLatitude(), lo = f.getLongitude();
            String[] cur = TableActivity.mapPoint(Meters.gpsOf(r));
            String ds = String.valueOf(System.currentTimeMillis());
            if (cur == null) {
                FIX.put(r.key, new String[]{fmt(la), fmt(lo), ds, "auto"});
                save(c);
                r.note = (r.note == null || r.note.isEmpty() ? "" : r.note + " | ") + "GPS enregistre (±" + Math.round(f.getAccuracy()) + " m)";
                return "GPS: point enregistre pour " + r.key + " (±" + Math.round(f.getAccuracy()) + " m)";
            }
            double d = meters(la, lo, Double.parseDouble(cur[0]), Double.parseDouble(cur[1]));
            if (d <= WRONG_DIST) return "GPS: point existant correct (ecart " + Math.round(d) + " m), conserve";
            FIX.put(r.key, new String[]{fmt(la), fmt(lo), ds, "auto"});
            save(c);
            r.note = (r.note == null || r.note.isEmpty() ? "" : r.note + " | ") + "GPS corrige (ecart " + Math.round(d) + " m)";
            return "GPS: point corrige pour " + r.key + " (ecart " + Math.round(d) + " m)";
        } catch (Throwable t) {
            return "GPS: erreur " + t;
        }
    }

    /** Lecture annulee / corrigee: le point releve avec elle est supprime (le point d'origine du tableau revient). */
    static String cancel(Context c, String key) {
        try {
            load(c);
            String[] v = FIX.get(key);
            if (v == null || !"auto".equals(v[3])) return null;
            FIX.remove(key);
            save(c);
            return "GPS: point releve annule pour " + key;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.US, "%.6f", v);
    }
}
