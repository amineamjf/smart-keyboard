package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Galerie de toutes les photos des compteurs: vignettes, recherche (compteur / contrat / client / adresse), selection, envoi. */
public class PhotoGalleryActivity extends Activity {

    private static final class Item {
        Meters.Row row;
        String name;
        String hay;
    }

    private final ArrayList<Item> all = new ArrayList<>();
    private final ArrayList<Item> shown = new ArrayList<>();
    private final HashSet<String> sel = new HashSet<>();
    private boolean selMode = false;
    private boolean onlyAnomaly = false;
    private String query = "";
    private float d;
    private GridView grid;
    private BaseAdapter adapter;
    private TextView count, selBtn, sendBtn;
    private LinearLayout bar;
    private LruCache<String, Bitmap> cache;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int dp(float v) {
        return Math.round(v * d);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        cache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
            @Override
            protected int sizeOf(String k, Bitmap v) {
                return v.getByteCount();
            }
        };
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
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
        root.setPadding(dp(8), dp(28), dp(8), dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Galerie photos");
        title.setTextColor(0xFFFFD60A);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        selBtn = btn("Sélectionner", 0xFF262B36, 0xFFFFFFFF, this::toggleSel);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(110), dp(40));
        sp.rightMargin = dp(6);
        top.addView(selBtn, sp);
        top.addView(btn("✕", 0xFF262B36, 0xFFFFFFFF, this::finish), new LinearLayout.LayoutParams(dp(44), dp(40)));
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(46)));

        EditText et = new EditText(this);
        et.setHint("Rechercher : compteur, contrat, client, adresse");
        et.setHintTextColor(0xFF7C869B);
        et.setTextColor(0xFFFFFFFF);
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        et.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0xFF1A1F2B);
        eg.setCornerRadius(dp(12));
        et.setBackground(eg);
        et.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b2, int c) {
            }

            public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                refilter();
            }
        });
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, dp(46));
        ep.topMargin = dp(6);
        root.addView(et, ep);

        LinearLayout fl = new LinearLayout(this);
        fl.setGravity(Gravity.CENTER_VERTICAL);
        fl.setPadding(0, dp(6), 0, dp(4));
        count = new TextView(this);
        count.setTextColor(0xFFB6BFD2);
        count.setTextSize(12);
        fl.addView(count, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView an = btn("Anomalies", 0xFF262B36, 0xFFFFFFFF, null);
        an.setOnClickListener(v -> {
            onlyAnomaly = !onlyAnomaly;
            GradientDrawable g = new GradientDrawable();
            g.setColor(onlyAnomaly ? 0xFFC77000 : 0xFF262B36);
            g.setCornerRadius(dp(14));
            an.setBackground(g);
            refilter();
        });
        fl.addView(an, new LinearLayout.LayoutParams(dp(100), dp(34)));
        root.addView(fl, new LinearLayout.LayoutParams(-1, -2));

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(4));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter = new BaseAdapter() {
            public int getCount() {
                return shown.size();
            }

            public Object getItem(int i) {
                return shown.get(i);
            }

            public long getItemId(int i) {
                return i;
            }

            public View getView(int i, View cv, ViewGroup p) {
                return cell(i, cv, p);
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, i, id) -> {
            if (i < 0 || i >= shown.size()) return;
            Item it = shown.get(i);
            if (selMode) {
                toggle(it);
            } else {
                Intent in = new Intent(this, PhotoViewerActivity.class);
                in.putExtra(PhotoViewerActivity.EXTRA_KEY, it.row.key);
                startActivity(in);
            }
        });
        grid.setOnItemLongClickListener((p, v, i, id) -> {
            if (i < 0 || i >= shown.size()) return true;
            if (!selMode) setSelMode(true);
            toggle(shown.get(i));
            return true;
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));

        bar = new LinearLayout(this);
        bar.setVisibility(View.GONE);
        bar.setPadding(0, dp(6), 0, 0);
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        a1.setMargins(dp(2), 0, dp(2), 0);
        bar.addView(btn("Tout", 0xFF262B36, 0xFFFFFFFF, this::selectAll), a1);
        sendBtn = btn("Envoyer", 0xFF16A34A, 0xFFFFFFFF, this::sendMenu);
        bar.addView(sendBtn, new LinearLayout.LayoutParams(a1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private void reload() {
        all.clear();
        for (Meters.Row r : Meters.ROWS) {
            for (String n : Meters.photoNames(r)) {
                Item it = new Item();
                it.row = r;
                it.name = n;
                it.hay = (r.compteur + " " + r.contrat + " " + r.client + " " + r.address + " " + r.tournee).toLowerCase(Locale.ROOT);
                all.add(it);
            }
        }
        // plus recentes d'abord
        java.util.Collections.sort(all, (a, b) -> Long.compare(stamp(b), stamp(a)));
        refilter();
    }

    private long stamp(Item it) {
        try {
            File f = CleanPhotos.file(this, it.name);
            if (f.isFile()) return f.lastModified();
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private void refilter() {
        shown.clear();
        String q = query;
        String qd = q.replaceAll("[^0-9]", "");
        for (Item it : all) {
            if (onlyAnomaly && Meters.noAnomaly(it.row.anomaly)) continue;
            if (!q.isEmpty()) {
                boolean ok = true;
                for (String w : q.split("\\s+")) {
                    if (!it.hay.contains(w)) {
                        ok = false;
                        break;
                    }
                }
                if (!ok && qd.length() >= 3 && it.hay.contains(qd)) ok = true;
                if (!ok) continue;
            }
            shown.add(it);
        }
        count.setText(shown.size() + " photo(s)" + (all.size() != shown.size() ? " sur " + all.size() : ""));
        adapter.notifyDataSetChanged();
        updateBar();
    }

    private String id(Item it) {
        return it.row.key + "|" + it.name;
    }

    private void toggle(Item it) {
        String k = id(it);
        if (!sel.remove(k)) sel.add(k);
        adapter.notifyDataSetChanged();
        updateBar();
    }

    private void toggleSel() {
        setSelMode(!selMode);
    }

    private void setSelMode(boolean on) {
        selMode = on;
        if (!on) sel.clear();
        selBtn.setText(on ? "Annuler" : "Sélectionner");
        bar.setVisibility(on ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        updateBar();
    }

    private void selectAll() {
        if (sel.size() >= shown.size()) sel.clear();
        else for (Item it : shown) sel.add(id(it));
        adapter.notifyDataSetChanged();
        updateBar();
    }

    private void updateBar() {
        if (sendBtn != null) sendBtn.setText("Envoyer (" + sel.size() + ")");
    }

    private View cell(int i, View cv, ViewGroup p) {
        FrameLayout f;
        ImageView iv;
        TextView lab, chk;
        if (cv == null) {
            f = new FrameLayout(this) {
                @Override
                protected void onMeasure(int w, int h) {
                    super.onMeasure(w, w);
                }
            };
            f.setBackgroundColor(0xFF161A23);
            iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            lab = new TextView(this);
            lab.setTextColor(0xFFFFFFFF);
            lab.setTextSize(10);
            lab.setSingleLine(true);
            lab.setBackgroundColor(0xAA000000);
            lab.setPadding(dp(4), dp(2), dp(4), dp(2));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
            lp.gravity = Gravity.BOTTOM;
            f.addView(lab, lp);
            chk = new TextView(this);
            chk.setGravity(Gravity.CENTER);
            chk.setTextSize(14);
            chk.setTypeface(Typeface.DEFAULT_BOLD);
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(26), dp(26));
            cp.gravity = Gravity.TOP | Gravity.RIGHT;
            cp.setMargins(0, dp(4), dp(4), 0);
            f.addView(chk, cp);
            f.setTag(new View[]{iv, lab, chk});
        } else {
            f = (FrameLayout) cv;
        }
        View[] vs = (View[]) f.getTag();
        iv = (ImageView) vs[0];
        lab = (TextView) vs[1];
        chk = (TextView) vs[2];
        final Item it = shown.get(i);
        lab.setText(it.row.compteur);
        boolean on = sel.contains(id(it));
        chk.setVisibility(selMode ? View.VISIBLE : View.GONE);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(on ? 0xFFFFD60A : 0x88000000);
        g.setStroke(dp(2), 0xFFFFFFFF);
        chk.setBackground(g);
        chk.setText(on ? "✓" : "");
        chk.setTextColor(0xFF000000);
        final String key = it.name;
        iv.setTag(key);
        Bitmap bm = cache.get(key);
        if (bm != null) {
            iv.setImageBitmap(bm);
        } else {
            iv.setImageDrawable(null);
            final ImageView fiv = iv;
            try {
                pool.execute(() -> {
                    final Bitmap t = thumb(it.name);
                    if (t == null) return;
                    cache.put(key, t);
                    ui.post(() -> {
                        if (key.equals(fiv.getTag())) fiv.setImageBitmap(t);
                    });
                });
            } catch (Throwable ignored) {
            }
        }
        return f;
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

    private InputStream open(String name) throws Exception {
        File f = CleanPhotos.file(this, name);
        if (f.isFile()) return new FileInputStream(f);
        Uri u = find(name);
        if (u == null) return null;
        return getContentResolver().openInputStream(u);
    }

    private Bitmap thumb(String name) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = open(name)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, o);
            }
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > 480) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            try (InputStream in = open(name)) {
                return in == null ? null : BitmapFactory.decodeStream(in, null, o);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private ArrayList<Item> selected() {
        ArrayList<Item> out = new ArrayList<>();
        for (Item it : all) if (sel.contains(id(it))) out.add(it);
        return out;
    }

    private void sendMenu() {
        final ArrayList<Item> s = selected();
        if (s.isEmpty()) {
            Toast.makeText(this, "Sélectionnez d'abord des photos", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(s.size() + " photo(s)")
                .setItems(new String[]{"Partager les photos", "Partager en un seul ZIP (compteur_contrat…)"}, (dl, w) -> {
                    if (w == 0) sharePhotos(s);
                    else shareZip(s);
                })
                .show();
    }

    private void sharePhotos(ArrayList<Item> s) {
        try {
            ArrayList<Uri> us = new ArrayList<>();
            for (Item it : s) {
                Uri u = find(it.name);
                if (u != null) us.add(u);
                if (us.size() >= 30) break;
            }
            if (us.isEmpty()) {
                Toast.makeText(this, "Photos introuvables", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(us.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
            i.setType("image/jpeg");
            if (us.size() == 1) i.putExtra(Intent.EXTRA_STREAM, us.get(0));
            else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, us);
            ClipData cd = ClipData.newRawUri("photos", us.get(0));
            for (int k = 1; k < us.size(); k++) cd.addItem(new ClipData.Item(us.get(k)));
            i.setClipData(cd);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Partager les photos"));
            if (s.size() > 30)
                Toast.makeText(this, "30 premières photos partagées (utilisez le ZIP pour plus)", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Partage impossible", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareZip(final ArrayList<Item> s) {
        Toast.makeText(this, "Préparation du ZIP...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "share");
                if (!dir.exists()) dir.mkdirs();
                File[] old = dir.listFiles();
                if (old != null) for (File o : old) o.delete();
                final String zn = "Photos_" + new java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT)
                        .format(new java.util.Date()) + ".zip";
                StringBuilder csv = new StringBuilder("Fichier;Compteur;Contrat;Client;Adresse;Anomalie\n");
                try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(new File(dir, zn)))) {
                    HashSet<String> used = new HashSet<>();
                    for (Item it : s) {
                        String base = san(it.row.compteur) + (it.row.contrat.isEmpty() ? "" : "_" + san(it.row.contrat));
                        String fn = base + ".jpg";
                        int k = 2;
                        while (!used.add(fn)) fn = base + "_" + (k++) + ".jpg";
                        try (InputStream in = open(it.name)) {
                            if (in == null) continue;
                            z.putNextEntry(new ZipEntry(fn));
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
                            z.closeEntry();
                        }
                        csv.append(fn).append(';').append(c(it.row.compteur)).append(';').append(c(it.row.contrat)).append(';')
                                .append(c(it.row.client)).append(';').append(c(it.row.address)).append(';')
                                .append(c(it.row.anomaly)).append('\n');
                    }
                    z.putNextEntry(new ZipEntry("Index_photos.csv"));
                    z.write(("\uFEFF" + csv).getBytes("UTF-8"));
                    z.closeEntry();
                }
                final Uri u = ShareProvider.uriFor(zn);
                ui.post(() -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType("application/zip");
                        i.putExtra(Intent.EXTRA_STREAM, u);
                        i.putExtra(Intent.EXTRA_SUBJECT, zn);
                        i.setClipData(ClipData.newRawUri(zn, u));
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Envoyer le ZIP"));
                    } catch (Throwable e) {
                        Toast.makeText(this, "Partage impossible", Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable e) {
                ui.post(() -> Toast.makeText(this, "Échec du ZIP: " + e, Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static String san(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String c(String s) {
        return s == null ? "" : s.replace(';', ',').replace('\n', ' ');
    }

    @Override
    public void onBackPressed() {
        if (selMode) setSelMode(false);
        else super.onBackPressed();
    }
}
