package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Prend la photo d'un compteur depuis le clavier: l'enregistre dans Pictures/Releve et la rattache au compteur. */
public class CaptureActivity extends Activity {
    static final String EXTRA_KEY = "key";
    static final String EXTRA_NAME = "name";
    private Uri uri;
    private String photoName = "";
    private String key = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        key = getIntent().getStringExtra(EXTRA_KEY);
        if (key == null) key = "";
        String label = getIntent().getStringExtra(EXTRA_NAME);
        if (label == null || label.isEmpty()) label = key;
        try {
            if (Build.VERSION.SDK_INT < 29) {
                Toast.makeText(this, "Photo non disponible sur cette version d'Android", Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            String safe = label.replaceAll("[^A-Za-z0-9_-]", "");
            if (safe.isEmpty()) safe = "compteur";
            photoName = safe + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.FRANCE).format(new Date()) + ".jpg";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, photoName);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Releve");
            uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IllegalStateException("enregistrement impossible");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, 41);
        } catch (Throwable t) {
            Toast.makeText(this, "Appareil photo indisponible", Toast.LENGTH_LONG).show();
            drop();
            finish();
        }
    }

    private void drop() {
        try {
            if (uri != null) getContentResolver().delete(uri, null, null);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        try {
            boolean ok = res == RESULT_OK && uri != null;
            if (ok) {
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    ok = in != null && in.read() >= 0;
                } catch (Throwable t) {
                    ok = false;
                }
            }
            if (!ok) {
                drop();
            } else {
                Meters.Row r = key.isEmpty() ? null : Meters.find(key);
                CleanPhotos.keep(this, uri, photoName);   // copie sans bandeau pour Smart Photo Bridge
                try {
                    stamp(r);
                } catch (Throwable t) {
                    // la photo reste enregistree sans bandeau
                }
                if (r != null) {
                    r.photos = r.photos.isEmpty() ? photoName : r.photos + "; " + photoName;
                    ScanService.saveTable(this);
                }
                Toast.makeText(this, "\uD83D\uDCF7 Photo enregistr\u00E9e" + (r == null ? "" : " pour " + r.compteur), Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
        finish();
    }

    private static String nz(String v) {
        return v == null ? "" : v.trim();
    }

    /** Grave sur la photo un bandeau sombre (ombre) en bas: numero en jaune, contrat, client, adresse, tournee, anomalie. */
    private void stamp(Meters.Row r) throws Exception {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            android.graphics.BitmapFactory.decodeStream(in, null, o);
        }
        int big = Math.max(o.outWidth, o.outHeight);
        int sample = 1;
        while (big / sample > 2600) sample *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = sample;
        android.graphics.Bitmap src;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            src = android.graphics.BitmapFactory.decodeStream(in, null, o);
        }
        if (src == null) return;
        int deg = 0;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            android.media.ExifInterface ex = new android.media.ExifInterface(in);
            int or = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            deg = or == 6 ? 90 : or == 3 ? 180 : or == 8 ? 270 : 0;
        } catch (Throwable ignored) {
        }
        android.graphics.Bitmap bmp = src;
        if (deg != 0) {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(deg);
            bmp = android.graphics.Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (bmp != src) src.recycle();
        }
        if (PhotoIngest.squareOn(this) && bmp.getWidth() != bmp.getHeight()) {   // photo carree 1:1, recadree au centre
            int side = Math.min(bmp.getWidth(), bmp.getHeight());
            android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(bmp,
                    (bmp.getWidth() - side) / 2, (bmp.getHeight() - side) / 2, side, side);
            if (sq != bmp) bmp.recycle();
            bmp = sq;
        }
        android.graphics.Bitmap out = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
        if (out != bmp) bmp.recycle();
        int w = out.getWidth(), h = out.getHeight();

        String num = r == null ? key : nz(r.compteur);
        java.util.ArrayList<String> rest = new java.util.ArrayList<>();
        if (r != null) {
            String ct = nz(Meters.contractOf(r));
            String cl = nz(Meters.colValue(r, "N CLIENT*", "NUM CLIENT*", "CODE CLIENT*", "REF CLIENT*", "REFERENCE CLIENT*", "NUMERO CLIENT*"));
            StringBuilder l1 = new StringBuilder();
            if (!ct.isEmpty()) l1.append("Contrat ").append(ct);
            if (l1.length() > 0) rest.add(l1.toString());
            String nm = nz(Meters.nameOf(r));
            if (!nm.isEmpty()) rest.add(nm);
            String ad = nz(Meters.addressOf(r));
            if (!ad.isEmpty()) rest.add(ad);
        }
        // date, coordonnees et anomalie: uniquement a la main (depuis l'affichage de la photo), jamais automatiquement

        android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        pt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        float pad = Math.max(16, w / 34f);
        float avail = w - 2 * pad;
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        lines.add("N\u00B0 " + num);
        lines.addAll(rest);
        float[] sz = new float[lines.size()];
        float total = pad * 1.6f;
        for (int i = 0; i < lines.size(); i++) {
            float max = i == 0 ? w / 18f : w / 36f;
            float min = i == 0 ? w / 30f : w / 56f;
            float x = max;
            while (x > min) {
                pt.setTextSize(x);
                if (pt.measureText(lines.get(i)) <= avail) break;
                x -= 1f;
            }
            sz[i] = x;
            total += x * 1.28f;
        }
        float top = h - total;
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        android.graphics.Paint sh = new android.graphics.Paint();
        sh.setShader(new android.graphics.LinearGradient(0, top - pad * 1.2f, 0, top + pad,
                0x00000000, 0x66000000, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, top - pad * 1.2f, w, top + pad, sh);
        android.graphics.Paint solid = new android.graphics.Paint();
        solid.setColor(0x66000000);
        c.drawRect(0, top + pad, w, h, solid);
        float y = top + pad * 0.8f;
        pt.setShadowLayer(Math.max(2f, w / 400f), 0, 0, 0xFF000000);
        for (int i = 0; i < lines.size(); i++) {
            pt.setTextSize(sz[i]);
            pt.setColor(i == 0 ? 0xFFFFD60A : (i == lines.size() - 1 ? 0xFFE2E8F0 : 0xFFFFFFFF));
            y += sz[i] * 1.0f;
            c.drawText(lines.get(i), pad, y, pt);
            y += sz[i] * 0.28f;
        }
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
            out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, os);
        }
        out.recycle();
    }
}
