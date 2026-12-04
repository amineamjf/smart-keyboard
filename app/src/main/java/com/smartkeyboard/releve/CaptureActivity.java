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
}
