package com.smartkeyboard.releve;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Points GPS tires du journal de l'application d'origine: elle enregistre elle-meme la position du telephone toutes
 * les ~5 s (precision de quelques metres). Pour chaque cloture (TRACE_CLOTURE_RELEVE) on retient la position
 * enregistree autour de l'heure de la cloture. Jamais pour les compteurs envoyes par l'automatisation groupee.
 */
final class GpsLog {
    private GpsLog() {
    }

    private static final long WINDOW_S = 20;      // secondes autour de la cloture
    private static final double MAX_ACC = 20;     // metres
    private static final double MAX_SPREAD = 50;  // metres: au-dela l'utilisateur etait en deplacement
    private static final Pattern GPS = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2});(-?\\d+(?:\\.\\d+)?);(-?\\d+(?:\\.\\d+)?);[^;]*;(\\d+(?:\\.\\d+)?);.*$");
    private static final Pattern DMY = Pattern.compile("(\\d{2})/(\\d{2})/(\\d{4}) (\\d{2}:\\d{2}:\\d{2})");

    private static final class P {
        long t;
        double la, lo, acc;
    }

    private static long secs(String iso) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f.parse(iso.trim()).getTime() / 1000;
        } catch (Throwable t) {
            return Long.MIN_VALUE;
        }
    }

    private static String iso(String s) {
        if (s == null) return "";
        Matcher m = DMY.matcher(s.trim());
        if (m.matches()) return m.group(3) + "-" + m.group(2) + "-" + m.group(1) + " " + m.group(4);
        return s.trim();
    }

    private static double dist(double la1, double lo1, double la2, double lo2) {
        double k = Math.cos(la1 * Math.PI / 180);
        return Math.hypot((lo2 - lo1) * 111320 * k, (la2 - la1) * 110540);
    }

    /** Lit les fichiers du journal et applique les points. Retourne un resume, ou null si rien a dire. */
    static String process(ContentResolver cr, List<Uri> uris, Context c) {
        try {
            if (!GpsTrack.enabled(c) || Meters.ROWS.isEmpty()) return null;
            int purged = GpsTrack.purgeLive(c);
            ArrayList<P> pts = new ArrayList<>();
            HashMap<String, Long> lastClo = new HashMap<>();
            HashMap<String, Long> lastCan = new HashMap<>();
            for (Uri u : uris) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(cr.openInputStream(u), "UTF-8"))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.startsWith("TRACE_CLOTURE_RELEVE")) {
                            String[] p = line.split("\t", -1);
                            if (p.length < 10) continue;
                            String k = LogParse.keyOf(p[3]);
                            long t = secs(iso(p[1]));
                            if (k.isEmpty() || t == Long.MIN_VALUE) continue;
                            Long o = lastClo.get(k);
                            if (o == null || t > o) lastClo.put(k, t);
                        } else if (line.startsWith("TRACE_ANNULER")) {
                            String[] p = line.split("\t", -1);
                            if (p.length < 3) continue;
                            Matcher m = Pattern.compile("R_(\\d+)_\\d+").matcher(p[p.length - 1]);
                            if (!m.find()) continue;
                            String k = LogParse.keyOf(m.group(1));
                            long t = secs(iso(p[1]));
                            if (k.isEmpty() || t == Long.MIN_VALUE) continue;
                            Long o = lastCan.get(k);
                            if (o == null || t > o) lastCan.put(k, t);
                        } else if (line.length() > 20 && line.charAt(4) == '-') {
                            Matcher m = GPS.matcher(line);
                            if (!m.matches()) continue;
                            P q = new P();
                            q.t = secs(m.group(1));
                            q.la = Double.parseDouble(m.group(2));
                            q.lo = Double.parseDouble(m.group(3));
                            q.acc = Double.parseDouble(m.group(4));
                            if (q.t != Long.MIN_VALUE && q.acc <= MAX_ACC) pts.add(q);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (lastClo.isEmpty()) return purged > 0 ? purged + " anciens points GPS (ecoute du telephone) supprimes" : null;
            Collections.sort(pts, (a, b) -> Long.compare(a.t, b.t));

            HashMap<String, Meters.Row> byContract = new HashMap<>();
            HashSet<String> dups = new HashSet<>();
            for (Meters.Row r : Meters.ROWS) {
                if (r.extra) continue;
                String k = LogParse.keyOf(Meters.contractOf(r));
                if (k.isEmpty()) continue;
                if (byContract.containsKey(k)) dups.add(k);
                else byContract.put(k, r);
            }
            int added = 0, fixed = 0, kept = 0, noPt = 0, moving = 0, auto = 0, removed = 0;
            for (java.util.Map.Entry<String, Long> e : lastClo.entrySet()) {
                String k = e.getKey();
                Meters.Row r = dups.contains(k) ? null : byContract.get(k);
                if (r == null) continue;
                long t = e.getValue();
                Long can = lastCan.get(k);
                if (can != null && can >= t) {
                    if (GpsTrack.removeLog(c, r.key)) removed++;
                    continue;
                }
                if (GpsTrack.isAuto(c, r)) {
                    auto++;
                    continue;
                }
                ArrayList<P> w = new ArrayList<>();
                int lo = lowerBound(pts, t - WINDOW_S);
                for (int i = lo; i < pts.size() && pts.get(i).t <= t + WINDOW_S; i++) w.add(pts.get(i));
                if (w.isEmpty()) {
                    noPt++;
                    continue;
                }
                P med = w.get(0);
                double bestSum = Double.MAX_VALUE;
                for (P a : w) {
                    double sum = 0;
                    for (P b : w) sum += dist(a.la, a.lo, b.la, b.lo);
                    if (sum < bestSum) {
                        bestSum = sum;
                        med = a;
                    }
                }
                double spread = 0;
                for (P b : w) spread = Math.max(spread, dist(med.la, med.lo, b.la, b.lo));
                if (spread > MAX_SPREAD) {
                    moving++;
                    continue;
                }
                String res = GpsTrack.applyLogPoint(c, r, med.la, med.lo, med.acc);
                if ("N".equals(res)) added++;
                else if ("C".equals(res)) fixed++;
                else if ("K".equals(res)) kept++;
            }
            if (added + fixed + removed > 0 || purged > 0) ScanService.saveTable(c);
            if (added + fixed + removed + purged == 0) return null;
            return "GPS (journal): " + added + " enregistres, " + fixed + " corriges, " + kept + " conserves"
                    + (removed > 0 ? ", " + removed + " annules" : "")
                    + (purged > 0 ? ", " + purged + " anciens points supprimes" : "")
                    + " (sans point: " + noPt + ", en deplacement: " + moving + ", automatisation: " + auto + ")";
        } catch (Throwable t) {
            return null;
        }
    }

    private static int lowerBound(ArrayList<P> a, long t) {
        int lo = 0, hi = a.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a.get(mid).t < t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
