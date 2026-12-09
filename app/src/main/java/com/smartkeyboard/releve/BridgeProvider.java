package com.smartkeyboard.releve;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;

/**
 * Canal de retour vers Smart RV2 sans aucun ecran: RV2 lit content://com.smartkeyboard.releve.bridge/pull.
 * Seul le paquet com.smartrv.app2 est servi; lecture seule; rien n'est modifie ici.
 */
public class BridgeProvider extends ContentProvider {
    public static final String AUTH = "com.smartkeyboard.releve.bridge";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("lecture seule");
        if (!PhotoReceiveActivity.RV2.equals(getCallingPackage())) throw new SecurityException("appelant non autorise");
        if (!"pull".equals(uri.getLastPathSegment())) throw new FileNotFoundException("inconnu");
        try {
            ScanService.ensureLoaded(getContext());
            org.json.JSONArray arr = PhotoReceiveActivity.backItems();
            File dir = new File(getContext().getCacheDir(), "bridge");
            dir.mkdirs();
            File f = new File(dir, "pull.json");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(arr.toString().getBytes("UTF-8"));
            }
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (java.io.IOException | org.json.JSONException e) {
            throw new FileNotFoundException(String.valueOf(e.getMessage()));
        }
    }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "application/json";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        return 0;
    }
}
