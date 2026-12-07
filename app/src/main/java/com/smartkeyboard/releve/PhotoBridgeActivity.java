package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Smart Photo Bridge: repond a ACTION_IMAGE_CAPTURE en proposant les photos deja prises avec Releve Clavier
 * (Pictures/Releve). La photo choisie est renvoyee a l'application appelante via EXTRA_OUTPUT (octets copies
 * tels quels, sans recompression), ou en miniature dans "data" si aucun URI n'est fourni.
 * Aucune permission de stockage: seules les photos creees par cette application sont lisibles.
 * Le composant est desactive par defaut (voir setEnabled) pour ne pas changer le comportement habituel de la camera.
 */
public class PhotoBridgeActivity extends Activity {
    private static final int REQ_GALLERY = 7401;
    private static final class Item {
        String name;
        Uri uri;
        long date;
        String label = "";
        boolean current;
        boolean clean;
        Meters.Row row;
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private int sel = -1;
    private float d;
    private GridView grid;
    private BaseAdapter adapter;
    private TextView confirm;
    private TextView hint;
    private Uri outUri;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<Long, Bitmap> cache = new LruCache<>(60);

    static boolean isEnabled(Context c) {
        try {
            return c.getPackageManager().getComponentEnabledSetting(new ComponentName(c, PhotoBridgeActivity.class))
                    == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean autoOn(Context c) {
        try {
            return c.getSharedPreferences("pb", Context.MODE_PRIVATE).getBoolean("auto", true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void setAuto(Context c, boolean on) {
        c.getSharedPreferences("pb", Context.MODE_PRIVATE).edit().putBoolean("auto", on).apply();
    }

    private InputStream open(Item it) throws java.io.IOException {
        java.io.File f = CleanPhotos.file(this, it.name);
        if (f.isFile()) return new java.io.FileInputStream(f);
        InputStream in = getContentResolver().openInputStream(it.uri);
        if (in == null) throw new java.io.IOException("flux indisponible");
        return in;
    }

    static void setEnabled(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, PhotoBridgeActivity.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        setResult(RESULT_CANCELED);
        Intent in = getIntent();
        try {
            outUri = in == null ? null : (Uri) in.getParcelableExtra(MediaStore.EXTRA_OUTPUT);
        } catch (Throwable t) {
            outUri = null;
        }
        loadItems();
        PhotoLog.add(this, "Pont lance par " + getCallingPackage() + " | action=" + (in == null ? "?" : in.getAction())
                + " | sortie=" + (outUri == null ? "aucune (miniature)" : outUri.getScheme() + "://" + outUri.getAuthority())
                + " | photos=" + items.size() + " | auto=" + autoOn(this));
        if (autoOn(this)) {
            // mode automatique: la photo propre du compteur demande est renvoyee sans rien afficher
            Item best = null;
            for (Item it : items) if (it.current && it.clean) {
                best = it;
                break;
            }
            if (best != null) {
                setContentView(new View(this));
                deliver(best);
                return;
            }
        }
        build();
    }

    private void loadItems() {
        String cur = "";
        try {
            ScanService s = ScanService.instance;
            if (s != null) cur = s.photoMeterId();
        } catch (Throwable ignored) {
        }
        Meters.Row curRow = cur == null || cur.isEmpty() ? null : Meters.find(Meters.key(cur));
        java.util.HashMap<String, Meters.Row> owner = new java.util.HashMap<>();
        try {
            for (Meters.Row r : Meters.ROWS) for (String n : Meters.photoNames(r)) owner.put(n, r);
        } catch (Throwable ignored) {
        }
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.DATE_ADDED},
                MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?", new String[]{"meter_%.jpg"},
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            while (c != null && c.moveToNext()) {
                Item it = new Item();
                it.name = c.getString(1);
                it.date = c.getLong(2);
                it.uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                Meters.Row r = owner.get(it.name);
                it.clean = CleanPhotos.isClean(this, it.name);
                it.row = r;
                if (r != null) {
                    it.label = r.compteur;
                    it.current = r == curRow;
                }
                items.add(it);
            }
        } catch (Throwable ignored) {
        }
        // les photos du compteur ouvert dans l'application d'origine d'abord
        java.util.Collections.sort(items, (a, b2) -> a.current == b2.current ? 0 : (a.current ? -1 : 1));
        for (int i = 0; i < items.size(); i++) if (items.get(i).current) {
            sel = i;
            break;
        }
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0D12);
        root.setPadding(dp(10), dp(28), dp(10), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = tv("Smart Photo Bridge", 18, 0xFFFFFFFF, true);
        hint = tv("", 12, 0xFFB6BFD2, false);
        tt.addView(t1);
        tt.addView(hint);
        top.addView(tt, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView x = pill("✕", 0xFF262B36, 0xFFFFFFFF);
        x.setOnClickListener(v -> cancel());
        top.addView(x, new LinearLayout.LayoutParams(dp(44), dp(40)));
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(52)));

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(6));
        grid.setVerticalSpacing(dp(6));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return items.size();
            }

            @Override
            public Object getItem(int i) {
                return items.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(final int i, View v, ViewGroup p) {
                FrameLayout f = new FrameLayout(PhotoBridgeActivity.this);
                int w = (p.getWidth() - dp(12)) / 3;
                f.setLayoutParams(new GridView.LayoutParams(-1, Math.max(w, dp(90))));
                final Item it = items.get(i);
                final ImageView im = new ImageView(PhotoBridgeActivity.this);
                im.setScaleType(ImageView.ScaleType.CENTER_CROP);
                GradientDrawable g = new GradientDrawable();
                g.setColor(0xFF1A1F29);
                g.setCornerRadius(dp(12));
                g.setStroke(dp(3), i == sel ? 0xFFFFD60A : 0x00000000);
                f.setBackground(g);
                f.setPadding(dp(3), dp(3), dp(3), dp(3));
                f.addView(im, new FrameLayout.LayoutParams(-1, -1));
                final long key = ContentUris.parseId(it.uri);
                Bitmap bm = cache.get(key);
                if (bm != null) {
                    im.setImageBitmap(bm);
                } else {
                    pool.execute(() -> {
                        final Bitmap bb = decodeItem(it, 320);
                        if (bb != null) cache.put(key, bb);
                        ui.post(() -> im.setImageBitmap(bb));
                    });
                }
                String lab = (it.label.isEmpty() ? "" : it.label) + (it.clean ? "" : (it.label.isEmpty() ? "bandeau" : "  \u2022 bandeau"));
                if (!lab.isEmpty()) {
                    TextView tg = tv(lab, 10, it.current ? 0xFF111111 : 0xFFFFFFFF, true);
                    tg.setPadding(dp(6), dp(2), dp(6), dp(2));
                    GradientDrawable tgb = new GradientDrawable();
                    tgb.setColor(it.current ? 0xFFFFD60A : 0xCC0B0D12);
                    tgb.setCornerRadius(dp(8));
                    tg.setBackground(tgb);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                    lp.setMargins(dp(4), 0, 0, dp(4));
                    f.addView(tg, lp);
                }
                return f;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            sel = pos;
            adapter.notifyDataSetChanged();
            refreshBar();
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView browse = pill("Choisir une photo dans toute la galerie du téléphone", 0xFF263449, 0xFFFFFFFF);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(46));
        bl.setMargins(0, dp(8), 0, 0);
        root.addView(browse, bl);
        browse.setOnClickListener(v -> openGallery());

        confirm = pill("", 0xFF16A34A, 0xFFFFFFFF);
        confirm.setTextSize(15);
        confirm.setOnClickListener(v -> confirmPick());
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, dp(52));
        cl.setMargins(0, dp(8), 0, 0);
        root.addView(confirm, cl);
        setContentView(root);
        refreshBar();
    }

    private void refreshBar() {
        if (items.isEmpty()) {
            hint.setText("Aucune photo trouvee (prises avec Releve Clavier ou importees de Smart RV2).");
            confirm.setText("Fermer");
            confirm.setOnClickListener(v -> cancel());
            return;
        }
        hint.setText(items.size() + " photo(s)  •  toucher pour choisir");
        confirm.setEnabled(sel >= 0);
        confirm.setAlpha(sel >= 0 ? 1f : 0.45f);
        confirm.setText(sel >= 0 ? "Utiliser cette photo" : "Choisissez une photo");
    }

    private void openGallery() {
        try {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pick, "Choisir une photo du compteur"), REQ_GALLERY);
        } catch (Throwable t) {
            Toast.makeText(this, "Galerie indisponible: " + t.getMessage(), Toast.LENGTH_LONG).show();
            PhotoLog.add(this, "Ouverture galerie impossible: " + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_GALLERY) return;
        Uri selected = data == null ? null : data.getData();
        if (resultCode != RESULT_OK || selected == null) {
            PhotoLog.add(this, "Choix galerie annule");
            return;
        }
        PhotoLog.add(this, "Photo choisie depuis la galerie Android: " + selected.getAuthority());
        deliver(selected);
    }

    /** Transfere les octets de la photo explicitement choisie dans la galerie. */
    private void deliver(final Uri source) {
        if (confirm != null) confirm.setEnabled(false);
        pool.execute(() -> {
            String err = null;
            Intent res = new Intent();
            try {
                if (outUri != null) {
                    try (InputStream in = getContentResolver().openInputStream(source);
                         OutputStream os = getContentResolver().openOutputStream(outUri, "wt")) {
                        if (in == null || os == null) throw new java.io.IOException("flux source ou destination indisponible");
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        os.flush();
                    }
                    res.setData(outUri);
                } else {
                    Bitmap bm = decode(source, 480);
                    if (bm == null) throw new java.io.IOException("image illisible");
                    res.putExtra("data", bm);
                }
            } catch (Throwable t) {
                err = String.valueOf(t.getMessage());
            }
            final String e = err;
            ui.post(() -> {
                if (e != null) {
                    PhotoLog.add(this, "ECHEC envoi galerie: " + e);
                    Toast.makeText(this, "Impossible d'envoyer la photo: " + e, Toast.LENGTH_LONG).show();
                    if (confirm != null) confirm.setEnabled(true);
                } else {
                    PhotoLog.add(this, "Photo galerie envoyee a l'application appelante");
                    setResult(RESULT_OK, res);
                    finish();
                }
            });
        });
    }

    private void cancel() {
        setResult(RESULT_CANCELED);
        finish();
    }

    private void confirmPick() {
        if (sel < 0 || sel >= items.size()) return;
        final Item it = items.get(sel);
        if (it.clean) {
            deliver(it);
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Photo avec bandeau")
                .setMessage("Cette photo porte un bandeau de texte (prise avant cette version). Elle sera envoy\u00E9e telle quelle. Continuer ?")
                .setPositiveButton("Envoyer", (d2, w2) -> deliver(it))
                .setNegativeButton("Annuler", null)
                .show();
    }

    /** Renvoie la photo a l'application appelante (octets d'origine copies vers EXTRA_OUTPUT). */
    private void deliver(final Item it) {
        if (confirm != null) confirm.setEnabled(false);
        pool.execute(() -> {
            String err = null;
            Intent res = new Intent();
            try {
                if (outUri != null) {
                    try (InputStream in = open(it);
                         OutputStream os = getContentResolver().openOutputStream(outUri, "wt")) {
                        if (os == null) throw new java.io.IOException("destination indisponible");
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        os.flush();
                    }
                    res.setData(outUri);
                } else {
                    Bitmap bm = decodeItem(it, 480);
                    if (bm == null) throw new java.io.IOException("image illisible");
                    res.putExtra("data", bm);
                }
            } catch (Throwable t) {
                err = String.valueOf(t.getMessage());
            }
            final String e = err;
            ui.post(() -> {
                if (e != null) {
                    PhotoLog.add(this, "ECHEC envoi: " + e);
                    Toast.makeText(this, "Impossible d'envoyer la photo: " + e, Toast.LENGTH_LONG).show();
                    if (confirm != null) confirm.setEnabled(true);
                } else {
                    if (autoOn(this) && it.row != null)
                        Toast.makeText(this, "\uD83D\uDCF7 Photo du compteur " + it.row.compteur + " envoy\u00E9e", Toast.LENGTH_SHORT).show();
                    PhotoLog.add(this, "Photo envoyee: " + it.name + (it.row != null ? " (compteur " + it.row.compteur + ")" : ""));
                    setResult(RESULT_OK, res);
                    finish();
                }
            });
        });
    }

    private Bitmap decodeItem(Item it, int maxSide) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = open(it)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > maxSide * 1.5f) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            try (InputStream in = open(it)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        } catch (Throwable t) {
            return null;
        }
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

    private TextView tv(String s, float sp, int c, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(c);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView pill(String s, int bg, int fg) {
        TextView t = tv(s, 14, fg, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(16));
        t.setBackground(g);
        t.setClickable(true);
        return t;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
    }
}
