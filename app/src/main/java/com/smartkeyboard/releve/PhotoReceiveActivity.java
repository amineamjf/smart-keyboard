package com.smartkeyboard.releve;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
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
        ScanService.ensureLoaded(this);   // processus froid: le tableau doit etre charge avant toute fusion ou sauvegarde
        Intent in = getIntent();
        if ("table".equals(in.getStringExtra("kind"))) {
            receiveTable(in);
            return;
        }
        if ("pull".equals(in.getStringExtra("kind"))) {
            sendBack();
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
            if (in.getBooleanExtra("mirror", false)) {
                mirrorFromRv2(arr);   // alignement complet sur RV2 (copie de sauvegarde d'abord), en arriere-plan
                return;
            }
            String rvCycle = in.getStringExtra("cycle");
            // Releve Clavier a archive son tableau (nouveau cycle) mais Smart RV2 non: ses anciennes lectures ne doivent
            // PAS revenir dans le tableau neuf. On attend que RV2 soit archive aussi.
            if (CycleArchive.rv2Behind(rvCycle, getSharedPreferences("cycle", MODE_PRIVATE).getString("cur", ""))) {
                setResult(RESULT_OK, new Intent().putExtra("added", 0).putExtra("updated", 0)
                        .putExtra("conflicts", 0).putExtra("count", arr.length()).putExtra("behind", true));
                finish();
                overridePendingTransition(0, 0);
                return;
            }
            newCycleIfAny(rvCycle);
            int[] c = Meters.mergeRv2(arr);
            int placed = Placements.applyAll(this);   // les compteurs places a la main reprennent leur place
            if (c[0] + c[1] > 0 || cycleChanged || placed > 0) ScanService.saveTable(this);
            setResult(RESULT_OK, new Intent().putExtra("added", c[0]).putExtra("updated", c[1])
                    .putExtra("conflicts", c[2]).putExtra("count", arr.length()));
        } catch (Throwable ignored) {
        }
        finish();
        overridePendingTransition(0, 0);
    }

    /**
     * Smart RV2 = reference de l'inventaire en cours. 1) copie complete (Documents/Releve/Sauvegardes), 2) ajout des compteurs
     * absents, 3) « nouvel index » de chaque ligne rendu identique a RV2 (vide si RV2 n'a pas de lecture).
     * Refuse (sans rien modifier) si le tableau recu est manifestement incomplet.
     */
    private void mirrorFromRv2(final org.json.JSONArray arr) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            int added = 0, aligned = 0, cleared = 0;
            boolean refused = false;
            try {
                ScanService.ensureLoaded(app);
                if (arr.length() < 50 || arr.length() * 2 < Meters.ROWS.size()) {
                    refused = true;
                } else {
                    AutoBackup.forceAndWait(app);
                    int[] c = Meters.mergeRv2(arr);
                    Placements.applyAll(app);
                    added = c[0];
                    int[] m = Meters.mirrorIdx(arr);
                    aligned = m[0];
                    cleared = m[1];
                    ScanService.saveTable(app);
                }
            } catch (Throwable ignored) {
                refused = true;
            }
            final Intent res = new Intent().putExtra("count", refused ? -1 : arr.length()).putExtra("added", added)
                    .putExtra("aligned", aligned).putExtra("cleared", cleared).putExtra("refused", refused);
            runOnUiThread(() -> {
                setResult(RESULT_OK, res);
                finish();
                overridePendingTransition(0, 0);
            });
        }, "mirror-rv2").start();
    }

    /** Date locale "dd/MM/yyyy HH:mm" -> ISO UTC (vide si inconnue). */
    static String localToIso(String l) {
        try {
            if (l == null || l.length() < 16 || l.startsWith("?")) return "";
            java.util.Date d = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.FRANCE).parse(l);
            java.text.SimpleDateFormat o = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
            o.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return o.format(d);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Retour vers Smart RV2 (appele par RV2 quand il s'ouvre): les nouveaux index saisis ici pour le cycle en cours.
     * Lecture seule, un fichier JSON dans le cache partage. RV2 decide: il ne remplace jamais une lecture existante.
     */
    /** Lignes a renvoyer a RV2: nouvel index saisi ici, ou anomalie lue dans l'application d'origine. */
    static org.json.JSONArray backItems() throws org.json.JSONException {
        org.json.JSONArray arr = new org.json.JSONArray();
        for (Meters.Row r : Meters.ROWS) {
            boolean idx = r.newIdx != null && !r.newIdx.trim().isEmpty();
            boolean an = r.anomaly != null && !r.anomaly.trim().isEmpty();
            if (!idx && !an) continue;
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("meter", r.compteur);
            o.put("contract", r.contrat);
            o.put("current", idx ? r.newIdx.trim() : "");
            o.put("readAt", localToIso(r.readAt));
            o.put("anomaly", r.anomaly == null ? "" : r.anomaly);
            o.put("annotation", r.annotation == null ? "" : r.annotation);
            o.put("sent", r.status == Meters.SENT);
            arr.put(o);
        }
        return arr;
    }

    private void sendBack() {
        try {
            org.json.JSONArray arr = backItems();
            java.io.File dir = new java.io.File(getCacheDir(), "share");
            dir.mkdirs();
            java.io.File f = new java.io.File(dir, "retour_rv2.json");
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) {
                os.write(arr.toString().getBytes("UTF-8"));
            }
            Intent out = new Intent();
            out.setClipData(ClipData.newRawUri("retour", ShareProvider.uriFor(f.getName())));
            out.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            out.putExtra("count", arr.length());
            setResult(RESULT_OK, out);
        } catch (Throwable ignored) {
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private boolean cycleChanged;

    /**
     * Debut d'un nouveau cycle d'inventaire detecte par Smart RV2 (premiere lecture a partir du jour de coupure):
     * le tableau en cours est archive tel quel (files/archive/table_AAAA-MM.tsv) puis remplace par celui du nouveau cycle.
     * Le tout premier cycle connu est seulement memorise, sans rien archiver ni effacer.
     */
    private void newCycleIfAny(String cycle) {
        cycleChanged = false;
        if (cycle == null || cycle.length() != 7) return;
        android.content.SharedPreferences sp = getSharedPreferences("cycle", MODE_PRIVATE);
        String cur = sp.getString("cur", "");
        if (cur.isEmpty()) {
            sp.edit().putString("cur", cycle).apply();
            return;
        }
        if (cycle.compareTo(cur) <= 0) return;
        AutoBackup.force(this);   // copie complete avant d'archiver et de vider le tableau
        try {
            java.io.File src = new java.io.File(getFilesDir(), "table.tsv");
            if (src.exists()) {
                java.io.File dir = new java.io.File(getFilesDir(), "archive");
                dir.mkdirs();
                java.io.File dst = new java.io.File(dir, "table_" + cur + ".tsv");
                try (java.io.InputStream is = new java.io.FileInputStream(src);
                     java.io.OutputStream os = new java.io.FileOutputStream(dst)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                }
                if (dst.length() != src.length()) return; // archive incomplete: on ne touche a rien
            }
            Meters.resetTable();
            sp.edit().putString("cur", cycle).apply();
            cycleChanged = true;
        } catch (Throwable ignored) {
        }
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
