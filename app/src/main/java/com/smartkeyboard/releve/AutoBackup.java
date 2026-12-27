package com.smartkeyboard.releve;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Sauvegarde automatique du telephone: un .zip complet (meme format que "Sauvegarde complete") range dans
 * Documents/Releve/Sauvegardes. Ces fichiers survivent a la desinstallation du programme (stockage partage).
 * On garde les 14 plus recentes. Au plus une copie toutes les 20 minutes, sauf demande explicite (force).
 */
public final class AutoBackup {
    private static final String DIR = "Documents/Releve/Sauvegardes";
    private static final String PREFS = "autobackup";
    private static final long EVERY_MS = 20L * 60 * 1000;
    private static final int KEEP = 14;
    private static final String LOCAL_DIR = "sauvegardes_internes";
    private static final java.util.concurrent.Executor EXEC = java.util.concurrent.Executors.newSingleThreadExecutor();

    private AutoBackup() {
    }

    /** Apres une modification du tableau: copie si la derniere date de plus de 20 minutes. */
    public static void maybe(Context c) {
        run(c, false);
    }

    /** Avant une operation risquee (archivage de cycle, restauration, import): copie immediate. */
    public static void force(Context c) {
        run(c, true);
    }

    /**
     * Comme force(), mais attend la fin de la copie (60 s au plus). A appeler depuis un fil de travail, jamais depuis
     * l'ecran. Sert a l'archivage manuel: la copie complete est terminee avant que le tableau ne soit vide.
     */
    public static void forceAndWait(Context c) {
        run(c, true);
        try {
            java.util.concurrent.FutureTask<Boolean> barrier = new java.util.concurrent.FutureTask<>(() -> Boolean.TRUE);
            EXEC.execute(barrier);   // un seul fil, ordre d'arrivee: ce jeton passe apres la copie
            barrier.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
    }

    private static void run(final Context ctx, final boolean force) {
        final Context c = ctx.getApplicationContext();
        if (Build.VERSION.SDK_INT < 29) return;
        EXEC.execute(() -> {
            try {
                SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                long now = System.currentTimeMillis();
                if (!force && now - sp.getLong("last", 0) < EVERY_MS) return;
                ScanService.ensureLoaded(c);
                if (Meters.ROWS.isEmpty() && !force) return;   // jamais de copie vide qui pousserait dehors une bonne
                byte[] zip = Backup.build(c);
                if (zip == null || zip.length < 64) return;
                String name = "releve-auto-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".zip";
                ContentResolver cr = c.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
                Uri u = cr.insert(MediaStore.Files.getContentUri("external"), cv);
                if (u == null) return;
                try (OutputStream os = cr.openOutputStream(u, "w")) {
                    os.write(zip);
                }
                sp.edit().putLong("last", now).putString("lastName", name).apply();
                prune(cr);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void prune(ContentResolver cr) {
        try {
            Uri base = MediaStore.Files.getContentUri("external");
            try (Cursor q = cr.query(base, new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                    new String[]{DIR + "%", "releve-auto-%"}, MediaStore.MediaColumns.DISPLAY_NAME + " DESC")) {
                int i = 0;
                while (q != null && q.moveToNext()) {
                    if (++i > KEEP) cr.delete(ContentUris.withAppendedId(base, q.getLong(0)), null, null);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Copie complete synchrone et verifiee. Android 10+: Documents/Releve/Sauvegardes (MediaStore).
     * Android plus ancien: copie interne a l'application, qui NE survit PAS a la desinstallation
     * (l'appelant doit avertir: no_shared_backup).
     */
    public static boolean forceAndVerify(Context context) {
        final Context c = context.getApplicationContext();
        java.util.concurrent.FutureTask<Boolean> task = new java.util.concurrent.FutureTask<>(() -> {
            Uri uri = null;
            try {
                byte[] zip = Backup.build(c);
                if (!validZip(zip, new java.io.File(c.getFilesDir(), "table.tsv"))) return false;
                if (Build.VERSION.SDK_INT < 29) {
                    return saveLocal(new java.io.File(c.getFilesDir(), LOCAL_DIR), zip,
                            new java.io.File(c.getFilesDir(), "table.tsv"));
                }
                String name = "releve-auto-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
                        .format(new Date()) + ".zip";
                ContentResolver cr = c.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = cr.insert(MediaStore.Files.getContentUri("external"), cv);
                if (uri == null) return false;
                try (OutputStream os = cr.openOutputStream(uri, "w")) {
                    if (os == null) throw new java.io.IOException("output stream unavailable");
                    os.write(zip);
                    os.flush();
                }
                byte[] check;
                try (java.io.InputStream in = cr.openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("cannot read saved backup");
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                    check = out.toByteArray();
                }
                if (!java.util.Arrays.equals(zip, check) || !validZip(check, new java.io.File(c.getFilesDir(), "table.tsv"))) {
                    cr.delete(uri, null, null);
                    return false;
                }
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (cr.update(uri, ready, null, null) <= 0) {
                    cr.delete(uri, null, null);
                    return false;
                }
                SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                sp.edit().putLong("last", System.currentTimeMillis()).putString("lastName", name).commit();
                prune(cr);
                return true;
            } catch (Throwable t) {
                if (uri != null) {
                    try { c.getContentResolver().delete(uri, null, null); } catch (Throwable ignored) { }
                }
                return false;
            }
        });
        try {
            EXEC.execute(task);
            return task.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable t) {
            task.cancel(true);
            return false;
        }
    }

    /** Copie interne (Android < 29): jamais d'ecrasement, relue et verifiee avant d'etre acceptee. */
    private static boolean saveLocal(java.io.File dir, byte[] zip, java.io.File table) throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        String base = "releve-auto-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date());
        java.io.File dst = new java.io.File(dir, base + ".zip");
        for (int i = 2; dst.exists(); i++) dst = new java.io.File(dir, base + "_" + i + ".zip");
        java.io.File part = new java.io.File(dir, dst.getName() + ".part");
        try {
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(part)) {
                os.write(zip);
                os.flush();
                os.getFD().sync();
            }
            if (!part.renameTo(dst)) return false;
            byte[] check = readAll(new java.io.FileInputStream(dst));
            if (!java.util.Arrays.equals(zip, check) || !validZip(check, table)) {
                dst.delete();
                return false;
            }
        } finally {
            if (part.exists()) part.delete();
        }
        java.io.File[] all = dir.listFiles((d, n) -> n.startsWith("releve-auto-") && n.endsWith(".zip"));
        if (all != null && all.length > KEEP) {
            java.util.Arrays.sort(all);
            for (int i = 0; i < all.length - KEEP; i++) {
                if (!all[i].equals(dst)) all[i].delete();
            }
        }
        return true;
    }

    private static byte[] readAll(java.io.InputStream stream) throws java.io.IOException {
        try (java.io.InputStream in = stream) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    /**
     * Toutes les entrees sont lues jusqu'au bout (ZipInputStream controle alors leur CRC). table.tsv doit etre
     * identique (SHA-256) au fichier enregistre et contenir le nombre de lignes annonce par info.txt.
     */
    private static boolean validZip(byte[] bytes, java.io.File expectedTable) {
        if (bytes == null || bytes.length < 64 || expectedTable == null || !expectedTable.isFile()) return false;
        try (java.util.zip.ZipInputStream in =
                     new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            java.util.HashMap<String, byte[]> parts = new java.util.HashMap<>();
            java.util.zip.ZipEntry entry;
            byte[] buffer = new byte[32768];
            while ((entry = in.getNextEntry()) != null) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                if (parts.put(entry.getName(), out.toByteArray()) != null) return false;
                in.closeEntry();
            }
            for (String name : new String[]{"info.txt", "table.tsv", "closed.tsv", "todo.tsv", "order.tsv", "cfg.tsv"}) {
                if (!parts.containsKey(name)) return false;
            }
            byte[] table = parts.get("table.tsv");
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            byte[] archived = sha.digest(table);
            byte[] current = sha.digest(readAll(new java.io.FileInputStream(expectedTable)));
            if (!java.security.MessageDigest.isEqual(archived, current)) return false;
            int announced = -1;
            for (String line : new String(parts.get("info.txt"), "UTF-8").split("\n")) {
                if (line.startsWith("compteurs=")) announced = Integer.parseInt(line.substring(10).trim());
            }
            return announced >= 0 && announced == tableRows(table);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Nombre de compteurs d'un table.tsv, avec la meme regle que Meters.load. */
    static int tableRows(byte[] tsv) throws java.io.IOException {
        java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.ByteArrayInputStream(tsv), "UTF-8"));
        int rows = 0;
        String line;
        while ((line = r.readLine()) != null) {
            String[] p = line.split("\t", -1);
            if (p.length >= 2 && (p[0].equals("#H") || p[0].equals("#T"))) continue;
            if (p.length >= 10) rows++;
        }
        return rows;
    }

    /** Texte pour l'ecran Reglages: derniere copie automatique. */
    public static String status(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long t = sp.getLong("last", 0);
        if (t == 0) return "Aucune copie pour l'instant";
        return "Dernière copie: " + new SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(new Date(t)) + "  (Documents/Releve/Sauvegardes)";
    }
}
