package com.smartkeyboard.releve;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Importe les photos de compteurs d'un export ZIP de Smart RV2 (dossier Photos/<compteur>/Photo_<compteur>.jpg):
 * chaque photo est rattachee au compteur correspondant, sans aucun texte ajoute (images telles quelles).
 */
public class PhotoImportActivity extends Activity {
    private static final int REQ = 77;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ);
        } catch (Throwable t) {
            finish();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ || res != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        final Uri zip = data.getData();
        new Thread(() -> {
            final int[] c = importZip(zip);
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Photos Smart RV2")
                    .setMessage(c[0] + " photo(s) importée(s)  (" + c[3] + " avec bandeau Smart RV2 seulement)\n"
                            + c[1] + " déjà présente(s)\n"
                            + c[2] + " sans compteur correspondant dans le tableau"
                            + (c[3] > 0 ? "\n\nPour obtenir aussi la version SANS texte : dans Smart RV2, désactivez "
                            + "« Bandeau sur les photos » (Relevés › Autres), refaites Export ZIP puis réimportez."
                            : ""))
                    .setPositiveButton("OK", (d, w) -> finish())
                    .setOnCancelListener(d -> finish())
                    .show());
        }).start();
    }

    private static String meterOf(String entry) {
        String[] parts = entry.replace('\\', '/').split("/");
        String file = parts[parts.length - 1];
        String base = file.replaceFirst("(?i)\\.(jpe?g|png)$", "").replaceFirst("(?i)^photo_", "");
        if (parts.length >= 2 && !parts[parts.length - 2].equalsIgnoreCase("Photos")) return parts[parts.length - 2];
        return base;
    }

    /** Reconnait le bandeau sombre (#0B1220) que Smart RV2 ajoute en bas des photos exportees. */
    private static boolean looksBanded(byte[] b) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 4;
            Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (bm == null) return false;
            int w = bm.getWidth(), h = bm.getHeight(), hit = 0, tot = 0;
            for (int y = Math.max(0, h - 3); y < h; y++) {
                for (int x = w / 20; x < w - w / 20; x += Math.max(1, w / 40)) {
                    int p = bm.getPixel(x, y);
                    tot++;
                    if (Math.abs(((p >> 16) & 255) - 0x0B) < 12 && Math.abs(((p >> 8) & 255) - 0x12) < 12
                            && Math.abs((p & 255) - 0x20) < 14) hit++;
                }
            }
            bm.recycle();
            return tot > 0 && hit * 10 >= tot * 8;
        } catch (Throwable t) {
            return false;
        }
    }

    /** @return {importees, deja presentes, sans compteur, avec bandeau Smart RV2 seulement} */
    private int[] importZip(Uri zip) {
        int ok = 0, dup = 0, miss = 0, band = 0;
        try (InputStream raw = getContentResolver().openInputStream(zip);
             ZipInputStream zin = new ZipInputStream(raw)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String nm = e.getName();
                if (e.isDirectory() || !nm.toLowerCase().matches(".*\\.(jpe?g|png)$")) continue;
                String meter = meterOf(nm);
                Meters.Row r = Meters.find(Meters.key(meter));
                if (r == null) {
                    miss++;
                    continue;
                }
                String k2 = r.key.replaceAll("[^A-Za-z0-9]", "");
                String nameClean = "meter_rv2_" + k2 + ".jpg", nameBand = "meter_rv2b_" + k2 + ".jpg";
                if (r.photos != null && (r.photos.contains(nameClean) || r.photos.contains(nameBand))) {
                    dup++;
                    continue;
                }
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = zin.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 40 * 1024 * 1024) break;
                }
                byte[] bytes = bo.toByteArray();
                if (nm.toLowerCase().endsWith(".png")) {
                    Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bm == null) continue;
                    ByteArrayOutputStream jo = new ByteArrayOutputStream();
                    bm.compress(Bitmap.CompressFormat.JPEG, 95, jo);
                    bm.recycle();
                    bytes = jo.toByteArray();
                }
                boolean banded = looksBanded(bytes);
                String name = banded ? nameBand : nameClean;
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Releve");
                Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (u == null) continue;
                try (OutputStream os = getContentResolver().openOutputStream(u, "w")) {
                    os.write(bytes);
                }
                if (!banded) {
                    // version propre (pour Smart Photo Bridge) + version avec bandeau (galerie / tableau)
                    try (java.io.FileOutputStream fo = new java.io.FileOutputStream(CleanPhotos.file(this, name))) {
                        fo.write(bytes);
                    }
                    String when = PhotoStamp.validWhen(r.readAt) ? r.readAt.trim() : "";
                    PhotoStamp.stampFresh(this, u, r, when, r.anomaly);
                    if (!when.isEmpty()) PhotoStamp.saveWhen(this, name, when);
                } else {
                    band++;
                }
                r.photos = r.photos == null || r.photos.isEmpty() ? name : r.photos + "; " + name;
                ok++;
            }
        } catch (Throwable t) {
            // on garde ce qui a deja ete importe
        }
        if (ok > 0) ScanService.saveTable(this);
        return new int[]{ok, dup, miss, band};
    }
}
