package com.smartkeyboard.releve;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * Rattache a un compteur une photo venue de Smart RV2 (ZIP ou transfert automatique).
 * Photo propre: copie SANS texte dans le dossier prive (pour Smart Photo Bridge) + version avec bandeau
 * dans Pictures/Releve (galerie / tableau). Photo deja marquee par RV2: gardee telle quelle, signalee.
 */
final class PhotoIngest {
    static final int FAIL = 0, CLEAN = 1, BANDED = 2;

    private PhotoIngest() {
    }

    static String cleanName(Meters.Row r) {
        return "meter_rv2_" + r.key.replaceAll("[^A-Za-z0-9]", "") + ".jpg";
    }

    static String bandName(Meters.Row r) {
        return "meter_rv2b_" + r.key.replaceAll("[^A-Za-z0-9]", "") + ".jpg";
    }

    static boolean has(Meters.Row r) {
        return r.photos != null && (r.photos.contains(cleanName(r)) || r.photos.contains(bandName(r)));
    }

    /** Remplace la photo precedente de RV2 pour ce compteur (nouvelle prise de vue). */
    static void forget(Context c, Meters.Row r) {
        for (String n : new String[]{cleanName(r), bandName(r)}) {
            if (r.photos != null && r.photos.contains(n)) {
                Meters.deletePhotoFile(c, n);
                Meters.removePhotoNames(r, n);
            }
        }
    }

    static Meters.Row rowFor(String meter, String contract) {
        Meters.Row r = null;
        try {
            if (meter != null && !meter.trim().isEmpty()) r = Meters.find(Meters.key(meter));
            if (r == null && contract != null && !contract.trim().isEmpty()) {
                String k = Meters.key(contract);
                for (Meters.Row x : Meters.ROWS) {
                    String ct = Meters.contractOf(x);
                    if (ct != null && !ct.isEmpty() && Meters.key(ct).equals(k)) return x;
                }
            }
        } catch (Throwable ignored) {
        }
        return r;
    }

    static int ingest(Context c, Meters.Row r, byte[] bytes) {
        try {
            if (bytes == null || bytes.length < 100) return FAIL;
            boolean jpeg = (bytes[0] & 255) == 0xFF && (bytes[1] & 255) == 0xD8;
            if (!jpeg) {
                Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bm == null) return FAIL;
                ByteArrayOutputStream jo = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, 95, jo);
                bm.recycle();
                bytes = jo.toByteArray();
            }
            boolean banded = looksBanded(bytes);
            if (!banded && squareOn(c)) bytes = square(bytes);
            forget(c, r);
            String name = banded ? bandName(r) : cleanName(r);
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Releve");
            Uri u = c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (u == null) return FAIL;
            try (OutputStream os = c.getContentResolver().openOutputStream(u, "w")) {
                os.write(bytes);
            }
            if (!banded) {
                try (FileOutputStream fo = new FileOutputStream(CleanPhotos.file(c, name))) {
                    fo.write(bytes);
                }
                String when = PhotoStamp.validWhen(r.readAt) ? r.readAt.trim() : "";
                PhotoStamp.stampFresh(c, u, r, when, r.anomaly);
                if (!when.isEmpty()) PhotoStamp.saveWhen(c, name, when);
            }
            r.photos = r.photos == null || r.photos.isEmpty() ? name : r.photos + "; " + name;
            return banded ? BANDED : CLEAN;
        } catch (Throwable t) {
            return FAIL;
        }
    }

    static boolean squareOn(Context c) {
        try {
            return c.getSharedPreferences("pb", Context.MODE_PRIVATE).getBoolean("square", true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void setSquare(Context c, boolean on) {
        c.getSharedPreferences("pb", Context.MODE_PRIVATE).edit().putBoolean("square", on).apply();
    }

    /** Recadre au centre en carre (1:1), comme les photos de l'application d'origine. Photo deja carree: inchangee. */
    static byte[] square(byte[] b) {
        try {
            Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (bm == null) return b;
            int w = bm.getWidth(), h = bm.getHeight();
            if (Math.abs(w - h) * 50 <= Math.max(w, h)) {
                bm.recycle();
                return b;
            }
            int side = Math.min(w, h);
            Bitmap sq = Bitmap.createBitmap(bm, (w - side) / 2, (h - side) / 2, side, side);
            ByteArrayOutputStream jo = new ByteArrayOutputStream();
            sq.compress(Bitmap.CompressFormat.JPEG, 95, jo);
            if (sq != bm) sq.recycle();
            bm.recycle();
            return jo.toByteArray();
        } catch (Throwable t) {
            return b;
        }
    }

    /** Reconnait le bandeau sombre (#0B1220) que Smart RV2 ajoute en bas des photos exportees. */
    static boolean looksBanded(byte[] b) {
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
}
