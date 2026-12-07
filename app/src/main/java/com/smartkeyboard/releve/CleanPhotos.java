package com.smartkeyboard.releve;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Copies sans bandeau des photos prises avec Releve Clavier (dossier prive, invisible dans la galerie). */
final class CleanPhotos {
    private CleanPhotos() {
    }

    static File dir(Context c) {
        File base = c.getExternalFilesDir("clean");
        if (base == null) base = new File(c.getFilesDir(), "clean");
        if (!base.exists()) base.mkdirs();
        return base;
    }

    static File file(Context c, String name) {
        return new File(dir(c), name);
    }

    /** Vrai si la photo est livrable sans aucun texte (copie propre, ou photo importee de Smart RV2). */
    static boolean isClean(Context c, String name) {
        return name.startsWith("meter_rv2_") || file(c, name).isFile();
    }

    /** Copie les octets d'origine (tels que sortis de l'appareil photo) avant que le bandeau soit grave. */
    static void keep(Context c, android.net.Uri src, String name) {
        try (InputStream in = c.getContentResolver().openInputStream(src);
             FileOutputStream os = new FileOutputStream(file(c, name))) {
            if (in == null) return;
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (Throwable t) {
            try {
                file(c, name).delete();
            } catch (Throwable ignored) {
            }
        }
    }

    static void delete(Context c, String name) {
        try {
            file(c, name).delete();
        } catch (Throwable ignored) {
        }
    }
}
