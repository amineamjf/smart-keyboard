package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/** Photos d'un compteur: vignettes + grande image, ouvrir / partager / enregistrer une copie / nouvelle photo. */
public class PhotoViewerActivity extends Activity {
    static final String EXTRA_KEY = "key";

    private Meters.Row row;
    private final ArrayList<String> names = new ArrayList<>();
    private final ArrayList<Uri> uris = new ArrayList<>();
    private int cur = 0;
    private ImageView big;
    private TextView info;
    private LinearLayout thumbs;
    private float d;

    private int dp(float v) {
        return Math.round(v * d);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        String key = getIntent().getStringExtra(EXTRA_KEY);
        row = key == null ? null : Meters.find(key);
        if (row == null) {
            finish();
            return;
        }
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (row != null) load();
    }

    private TextView btn(String t, int bg, int fg, final Runnable a) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(13);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(fg);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(14));
        v.setBackground(g);
        v.setClickable(true);
        v.setOnClickListener(x -> a.run());
        return v;
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0D12);
        root.setPadding(dp(10), dp(28), dp(10), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("N° " + row.compteur);
        title.setTextColor(0xFFFFD60A);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(btn("✕", 0xFF262B36, 0xFFFFFFFF, this::finish), new LinearLayout.LayoutParams(dp(44), dp(40)));
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(44)));

        big = new ImageView(this);
        big.setScaleType(ImageView.ScaleType.FIT_CENTER);
        big.setBackgroundColor(0xFF000000);
        big.setOnClickListener(v -> openExternal());
        root.addView(big, new LinearLayout.LayoutParams(-1, 0, 1f));

        info = new TextView(this);
        info.setTextColor(0xFFB6BFD2);
        info.setTextSize(12);
        info.setPadding(dp(4), dp(6), dp(4), dp(2));
        root.addView(info, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        thumbs = new LinearLayout(this);
        hs.addView(thumbs);
        root.addView(hs, new LinearLayout.LayoutParams(-1, dp(78)));

        LinearLayout acts = new LinearLayout(this);
        acts.setPadding(0, dp(8), 0, 0);
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        a1.setMargins(dp(2), 0, dp(2), 0);
        acts.addView(btn("Nouvelle photo", 0xFF16A34A, 0xFFFFFFFF, this::newPhoto), a1);
        acts.addView(btn("Ouvrir", 0xFF262B36, 0xFFFFFFFF, this::openExternal), new LinearLayout.LayoutParams(a1));
        acts.addView(btn("Partager", 0xFF262B36, 0xFFFFFFFF, this::share), new LinearLayout.LayoutParams(a1));
        acts.addView(btn("Enregistrer", 0xFF2F6BFF, 0xFFFFFFFF, this::saveCopy), new LinearLayout.LayoutParams(a1));
        root.addView(acts, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private void load() {
        names.clear();
        uris.clear();
        for (String p : row.photos.split(";")) {
            String n = p.trim();
            if (!n.toLowerCase().endsWith(".jpg")) continue;
            Uri u = find(n);
            if (u != null) {
                names.add(n);
                uris.add(u);
            }
        }
        if (cur >= uris.size()) cur = Math.max(0, uris.size() - 1);
        thumbs.removeAllViews();
        for (int i = 0; i < uris.size(); i++) {
            final int idx = i;
            ImageView t = new ImageView(this);
            t.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Bitmap bm = decode(uris.get(i), dp(120));
            if (bm != null) t.setImageBitmap(bm);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFF000000);
            g.setCornerRadius(dp(10));
            g.setStroke(dp(2), i == cur ? 0xFFFFD60A : 0xFF343B4B);
            t.setBackground(g);
            t.setPadding(dp(2), dp(2), dp(2), dp(2));
            t.setOnClickListener(v -> {
                cur = idx;
                load();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(74), dp(74));
            lp.setMargins(dp(2), dp(2), dp(2), dp(2));
            thumbs.addView(t, lp);
        }
        if (uris.isEmpty()) {
            big.setImageDrawable(null);
            info.setText("Aucune photo trouvée dans Pictures/Releve pour ce compteur.");
        } else {
            big.setImageBitmap(decode(uris.get(cur), 2000));
            info.setText((cur + 1) + " / " + uris.size() + "   " + names.get(cur) + "   (toucher l'image pour zoomer)");
        }
    }

    private Uri find(String name) {
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID}, MediaStore.Images.Media.DISPLAY_NAME + "=?",
                new String[]{name}, null)) {
            if (c != null && c.moveToFirst())
                return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Bitmap decode(Uri u, int maxSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > maxSide * 1.5f) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private Uri current() {
        if (uris.isEmpty()) {
            Toast.makeText(this, "Aucune photo", Toast.LENGTH_SHORT).show();
            return null;
        }
        return uris.get(cur);
    }

    private void openExternal() {
        Uri u = current();
        if (u == null) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "image/jpeg");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "Aucune application pour ouvrir l'image", Toast.LENGTH_SHORT).show();
        }
    }

    private void share() {
        Uri u = current();
        if (u == null) return;
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/jpeg");
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Partager la photo"));
        } catch (Throwable t) {
            Toast.makeText(this, "Partage impossible", Toast.LENGTH_SHORT).show();
        }
    }

    /** Copie la photo dans Telechargements/Releve (visible dans "Fichiers"). */
    private void saveCopy() {
        Uri u = current();
        if (u == null) return;
        try {
            if (Build.VERSION.SDK_INT < 29) {
                Toast.makeText(this, "La photo est déjà dans Pictures/Releve", Toast.LENGTH_LONG).show();
                return;
            }
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, names.get(cur));
            cv.put(MediaStore.Downloads.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Releve");
            Uri dst = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (dst == null) throw new IllegalStateException();
            try (InputStream in = getContentResolver().openInputStream(u);
                 OutputStream os = getContentResolver().openOutputStream(dst)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            Toast.makeText(this, "Copie enregistrée : Téléchargements/Releve", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Enregistrement impossible", Toast.LENGTH_SHORT).show();
        }
    }

    private void newPhoto() {
        try {
            Intent i = new Intent(this, CaptureActivity.class);
            i.putExtra(CaptureActivity.EXTRA_KEY, row.key);
            i.putExtra(CaptureActivity.EXTRA_NAME, row.compteur);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "Appareil photo indisponible", Toast.LENGTH_SHORT).show();
        }
    }
}
