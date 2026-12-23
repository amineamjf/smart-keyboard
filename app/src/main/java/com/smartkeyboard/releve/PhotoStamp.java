package com.smartkeyboard.releve;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;

import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Regrave le bandeau d'une photo existante (date / anomalie modifiees a la main). */
final class PhotoStamp {
    private PhotoStamp() {
    }

    private static String nz(String v) {
        return v == null ? "" : v.trim();
    }

    /** Date affichee pour une photo: valeur modifiee a la main, sinon celle du nom du fichier, sinon maintenant. */
    static String whenOf(Context c, String name) {
        try {
            String v = c.getSharedPreferences("photo_meta", Context.MODE_PRIVATE).getString("when_" + name, null);
            if (v != null && !v.isEmpty()) return v;
        } catch (Throwable ignored) {
        }
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})").matcher(name);
            if (m.find())
                return m.group(3) + "/" + m.group(2) + "/" + m.group(1) + " " + m.group(4) + ":" + m.group(5);
        } catch (Throwable ignored) {
        }
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(new Date());
    }

    /** Date saisie a la main pour la photo, sinon vide (le bandeau n'affiche jamais de date automatique). */
    static String manualWhen(Context c, String name) {
        try {
            String v = c.getSharedPreferences("photo_meta", Context.MODE_PRIVATE).getString("when_" + name, null);
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    static void saveWhen(Context c, String name, String when) {
        try {
            c.getSharedPreferences("photo_meta", Context.MODE_PRIVATE).edit().putString("when_" + name, when).apply();
        } catch (Throwable ignored) {
        }
    }

    static boolean validWhen(String s) {
        return s != null && s.trim().matches("\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}");
    }

    /** Dessine un nouveau bandeau opaque par-dessus l'ancien (assez haut pour le recouvrir entierement). */
    static boolean restamp(Context ctx, Uri uri, Meters.Row r, String when, String anomaly) {
        return stamp(ctx, uri, uri, r, when, anomaly, false);
    }

    /** Preferred: repart de la copie propre (sans bandeau) quand elle existe -> un seul bandeau, jamais de texte sur texte. */
    static boolean restamp(Context ctx, Uri uri, String name, Meters.Row r, String when, String anomaly) {
        try {
            java.io.File f = CleanPhotos.file(ctx, name);
            if (f.isFile() && f.length() > 0) return stamp(ctx, uri, Uri.fromFile(f), r, when, anomaly, true);
        } catch (Throwable ignored) {
        }
        return stamp(ctx, uri, uri, r, when, anomaly, false);
    }

    /** Premier bandeau sur une photo propre (sans recouvrir d'ancien bandeau). */
    static boolean stampFresh(Context ctx, Uri uri, Meters.Row r, String when, String anomaly) {
        return stamp(ctx, uri, uri, r, when, anomaly, true);
    }

    private static boolean stamp(Context ctx, Uri uri, Uri srcUri, Meters.Row r, String when, String anomaly, boolean fresh) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(srcUri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int big = Math.max(o.outWidth, o.outHeight), sample = 1;
            while (big / sample > 2600) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap src;
            try (InputStream in = ctx.getContentResolver().openInputStream(srcUri)) {
                src = BitmapFactory.decodeStream(in, null, o);
            }
            if (src == null) return false;
            Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
            if (out != src) src.recycle();
            int w = out.getWidth(), h = out.getHeight();

            ArrayList<String> lines = new ArrayList<>();
            ArrayList<Integer> cols = new ArrayList<>();
            lines.add("Compteur  " + nz(r.compteur));
            cols.add(0xFFFFFFFF);
            String ct = nz(Meters.contractOf(r));
            if (!ct.isEmpty()) { lines.add("Contrat  " + ct); cols.add(0xFFFDE68A); }
            String nm = nz(Meters.nameOf(r));
            if (!nm.isEmpty()) { lines.add("Client  " + nm); cols.add(0xFFE2E8F0); }
            String ad = nz(Meters.addressOf(r));
            if (!ad.isEmpty()) { lines.add("Adresse  " + ad); cols.add(0xFFCBD5E1); }
            String an = Meters.noAnomaly(anomaly) ? "" : nz(anomaly);
            StringBuilder last = new StringBuilder();
            if (!nz(when).isEmpty()) last.append(when);
            if (!an.isEmpty()) last.append(last.length() > 0 ? "   |   " : "").append("Anomalie : ").append(an);
            if (last.length() > 0) { lines.add(last.toString()); cols.add(0xFFCBD5E1); }

            Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
            pt.setTypeface(Typeface.DEFAULT_BOLD);
            float pad = Math.max(16, w / 34f);
            float avail = w - 2 * pad;
            float[] sz = new float[lines.size()];
            float total = pad * 1.6f;
            float maxTotal = pad * 1.6f + (w / 11f) * 1.28f + 5 * (w / 24f) * 1.28f;
            for (int i = 0; i < lines.size(); i++) {
                float max = i == 0 ? w / 20f : (i == 1 && lines.get(1).startsWith("Contrat") ? w / 31f : w / 37f);
                float min = i == 0 ? w / 32f : w / 56f;
                float x = max;
                while (x > min) {
                    pt.setTextSize(x);
                    if (pt.measureText(lines.get(i)) <= avail) break;
                    x -= 1f;
                }
                sz[i] = x;
                total += x * 1.28f;
            }
            float coverTop = fresh ? Math.max(0, h - total - pad * 1.2f) : Math.max(0, h - maxTotal - pad * 1.2f);
            int bandCol = fresh ? 0x6610141C : 0xF210141C;
            Canvas c = new Canvas(out);
            Paint solid = new Paint();
            solid.setColor(bandCol);
            c.drawRect(0, coverTop + pad, w, h, solid);
            Paint sh = new Paint();
            sh.setShader(new LinearGradient(0, coverTop, 0, coverTop + pad, 0x0010141C, bandCol, Shader.TileMode.CLAMP));
            c.drawRect(0, coverTop, w, coverTop + pad, sh);
            float y = Math.max(coverTop + pad, h - total) + pad * 0.8f;
            pt.setShadowLayer(Math.max(2f, w / 400f), 0, 0, 0xFF000000);
            for (int i = 0; i < lines.size(); i++) {
                pt.setTextSize(sz[i]);
                pt.setColor(cols.get(i));
                y += sz[i];
                c.drawText(lines.get(i), pad, y, pt);
                y += sz[i] * 0.28f;
            }
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri, "wt")) {
                out.compress(Bitmap.CompressFormat.JPEG, 92, os);
            }
            out.recycle();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
