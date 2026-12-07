package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

/**
 * Recoit automatiquement les photos prises dans Smart RV2 (transparent, se ferme tout de suite).
 * Seul Smart RV2 (com.smartrv.app2) est accepte: l'appelant doit avoir lance cette activite pour resultat.
 * Les photos arrivent sans texte via des URI en lecture seule accordees par RV2.
 */
public class PhotoReceiveActivity extends Activity {
    static final String RV2 = "com.smartrv.app2";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        overridePendingTransition(0, 0);
        setResult(RESULT_CANCELED);
        if (!RV2.equals(getCallingPackage())) {
            finish();
            return;
        }
        Intent in = getIntent();
        if ("table".equals(in.getStringExtra("kind"))) {
            receiveTable(in);
            return;
        }
        ArrayList<String> ok = new ArrayList<>();
        boolean saved = false;
        try {
            ClipData cd = in.getClipData();
            String[] meters = in.getStringArrayExtra("meters");
            String[] contracts = in.getStringArrayExtra("contracts");
            if (cd != null && meters != null) {
                for (int i = 0; i < cd.getItemCount() && i < meters.length; i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u == null) continue;
                    String ct = contracts != null && i < contracts.length ? contracts[i] : "";
                    Meters.Row r = PhotoIngest.rowFor(meters[i], ct);
                    if (r == null) continue;
                    byte[] bytes = read(u);
                    if (PhotoIngest.ingest(this, r, bytes) != PhotoIngest.FAIL) {
                        ok.add(meters[i]);
                        saved = true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (saved) {
            try {
                ScanService.saveTable(this);
            } catch (Throwable ignored) {
            }
        }
        setResult(RESULT_OK, new Intent().putExtra("ok", ok.toArray(new String[0])));
        finish();
        overridePendingTransition(0, 0);
    }

    /** Miroir du tableau de Smart RV2 (JSON partage en lecture seule). Refuse pendant l'automatisation. */
    private void receiveTable(Intent in) {
        try {
            if (ScanService.autoRunning) {
                finish();
                overridePendingTransition(0, 0);
                return;
            }
            ClipData cd = in.getClipData();
            if (cd == null || cd.getItemCount() == 0) {
                finish();
                return;
            }
            byte[] raw = read(cd.getItemAt(0).getUri());
            org.json.JSONArray arr = new org.json.JSONArray(new String(raw, "UTF-8"));
            int[] c = Meters.mergeRv2(arr);
            if (c[0] + c[1] > 0) ScanService.saveTable(this);
            setResult(RESULT_OK, new Intent().putExtra("added", c[0]).putExtra("updated", c[1])
                    .putExtra("conflicts", c[2]).putExtra("count", arr.length()));
        } catch (Throwable ignored) {
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private byte[] read(Uri u) throws java.io.IOException {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 30 * 1024 * 1024) break;
            }
            return bo.toByteArray();
        }
    }
}
