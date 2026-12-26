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
    /** Une seule reception de tableau (hors mirror) a la fois. */
    private static final java.util.concurrent.atomic.AtomicBoolean RECEIVING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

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
        if (ScanService.autoRunning) {
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        // L'archivage et la verification de sauvegarde peuvent prendre du temps: jamais sur le thread UI.
        new Thread(() -> receiveTableInBackground(in), "receive-rv2-table").start();
    }

    private void receiveTableInBackground(Intent in) {
        boolean owner = false;
        try {
            ClipData cd = in.getClipData();
            if (cd == null || cd.getItemCount() == 0) {
                finishTableReceive(null);
                return;
            }
            byte[] raw = read(cd.getItemAt(0).getUri());
            if (raw == null) {
                finishTableReceive(null);
                return;
            }
            org.json.JSONArray arr = new org.json.JSONArray(new String(raw, "UTF-8"));
            if (in.getBooleanExtra("mirror", false)) {
                mirrorFromRv2(arr);
                return;
            }
            owner = RECEIVING.compareAndSet(false, true);
            if (!owner) {
                finishTableReceive(null);   // RESULT_CANCELED: Smart RV2 pourra renvoyer
                return;
            }
            String rvCycle = in.getStringExtra("cycle");
            if (CycleArchive.rv2Behind(rvCycle, getSharedPreferences("cycle", MODE_PRIVATE).getString("cur", ""))) {
                finishTableReceive(new Intent().putExtra("added", 0).putExtra("updated", 0)
                        .putExtra("conflicts", 0).putExtra("count", arr.length()).putExtra("behind", true));
                return;
            }
            int cycleResult = newCycleIfAny(rvCycle);
            if (cycleResult == CYCLE_FAILED) {
                finishTableReceive(new Intent().putExtra("added", 0).putExtra("updated", 0)
                        .putExtra("conflicts", 0).putExtra("count", arr.length())
                        .putExtra("archive_failed", true));
                return;
            }
            int[] c = Meters.mergeRv2(arr);
            int placed = Placements.applyAll(this);
            if (c[0] + c[1] > 0 || cycleChanged || placed > 0) ScanService.saveTable(this);
            Intent result = new Intent().putExtra("added", c[0]).putExtra("updated", c[1])
                    .putExtra("conflicts", c[2]).putExtra("count", arr.length());
            if (cycleChanged && android.os.Build.VERSION.SDK_INT < 29) {
                result.putExtra("no_shared_backup", true);
                runOnUiThread(() -> android.widget.Toast.makeText(getApplicationContext(),
                        "Nouveau cycle: copie gard\u00E9e seulement dans l'application (pas dans Documents).",
                        android.widget.Toast.LENGTH_LONG).show());
            }
            finishTableReceive(result);
        } catch (Throwable ignored) {
            finishTableReceive(null);
        } finally {
            if (owner) RECEIVING.set(false);
        }
    }

    private void finishTableReceive(final Intent result) {
        runOnUiThread(() -> {
            if (result != null) setResult(RESULT_OK, result);
            finish();
            overridePendingTransition(0, 0);
        });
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
    private static final int CYCLE_UNCHANGED = 0;
    private static final int CYCLE_CHANGED = 1;
    private static final int CYCLE_FAILED = -1;

    private int newCycleIfAny(String cycle) {
        cycleChanged = false;
        if (cycle == null || !cycle.matches("\\d{4}-\\d{2}")) return CYCLE_UNCHANGED;
        android.content.SharedPreferences sp = getSharedPreferences("cycle", MODE_PRIVATE);
        String cur = sp.getString("cur", "");
        if (cur.isEmpty()) {
            return sp.edit().putString("cur", cycle).commit() ? CYCLE_UNCHANGED : CYCLE_FAILED;
        }
        if (cycle.compareTo(cur) <= 0) return CYCLE_UNCHANGED;
        try {
            java.io.File src = new java.io.File(getFilesDir(), "table.tsv");
            // Tableau vide en memoire mais pas sur le disque (chargement rate): ne rien ecraser.
            if (Meters.ROWS.isEmpty() && src.isFile()
                    && AutoBackup.tableRows(java.nio.file.Files.readAllBytes(src.toPath())) > 0) return CYCLE_FAILED;
            // Vider d'abord la file des sauvegardes differees et persister la memoire courante.
            if (!ScanService.saveTableAndWait(this)) return CYCLE_FAILED;
            if (!src.isFile()) return CYCLE_FAILED;
            byte[] snapshot = sha256(src);   // etat de reference de ROWS pour toute la suite
            if (!AutoBackup.forceAndVerify(this)) return CYCLE_FAILED;
            java.io.File dir = new java.io.File(getFilesDir(), "archive");
            if (!dir.isDirectory() && !dir.mkdirs()) return CYCLE_FAILED;
            java.io.File dst = new java.io.File(dir, "table_" + cur + ".tsv");
            // Une archive differente existe deja (tentative abandonnee...): nom libre suivant, jamais d'ecrasement.
            if (!Meters.ROWS.isEmpty()) {
                for (int i = 2; dst.exists() && !sameFile(src, dst); i++) {
                    dst = new java.io.File(dir, "table_" + cur + "_" + i + ".tsv");
                }
            }
            java.io.File part = new java.io.File(dir, dst.getName() + ".part");

            if (dst.exists()) {
                // Reprise apres انقطاع: لا نكتب فوق الأرشيف؛ نقبل فقط ملفاً سابقاً سليماً.
                if (!partOfArchiveValid(dst, src)) return CYCLE_FAILED;
            } else {
                if (part.exists() && !part.delete()) return CYCLE_FAILED;
                if (!part.createNewFile()) return CYCLE_FAILED;
                try (java.io.FileInputStream is = new java.io.FileInputStream(src);
                     java.io.FileOutputStream os = new java.io.FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
                    os.flush();
                    os.getFD().sync();
                }
                if (!sameFile(src, part) || !part.renameTo(dst)) {
                    part.delete();
                    return CYCLE_FAILED;
                }
                if (!sameFile(src, dst)) return CYCLE_FAILED;
            }

            // Verification finale puis vidage d'un seul tenant sur le thread UI: les saisies (ecran, clavier,
            // service) ne peuvent pas s'intercaler. Les fils d'arriere-plan sans verrou restent possibles.
            final java.io.File archived = dst;
            java.util.concurrent.FutureTask<Integer> swap = new java.util.concurrent.FutureTask<>(
                    () -> swapTable(sp, cur, cycle, src, archived, snapshot));
            runOnUiThread(swap);
            return swap.get();   // sans delai limite: un abandon laisserait le vidage s'executer plus tard
        } catch (Throwable t) {
            return CYCLE_FAILED;
        }
    }

    /** Sur le thread UI. Vide le tableau seulement s'il n'a pas change depuis la copie et l'archive. */
    private int swapTable(android.content.SharedPreferences sp, String cur, String cycle, java.io.File src,
                          java.io.File archive, byte[] snapshot) throws Exception {
        synchronized (Meters.class) {
            if (ScanService.autoRunning) return CYCLE_FAILED;
            final boolean hadRows = !Meters.ROWS.isEmpty();
            if (hadRows) {
                java.io.File now = new java.io.File(getCacheDir(), "cycle_check.tsv");
                try {
                    if (!Meters.save(now)) return CYCLE_FAILED;
                    byte[] live = sha256(now);
                    if (!java.security.MessageDigest.isEqual(live, snapshot)
                            || !java.security.MessageDigest.isEqual(live, sha256(archive))) return CYCLE_FAILED;
                } finally {
                    now.delete();
                }
            }
            Meters.resetTable();
            if (!Meters.save(src)) {
                if (hadRows) Meters.load(archive); // garder l'ancien tableau visible si l'ecriture du vide echoue
                return CYCLE_FAILED;
            }
            if (!sp.edit().putString("cur", cycle).commit()) {
                sp.edit().putString("cur", cur).commit();
                if (hadRows) {
                    Meters.load(archive);
                    Meters.save(src); // restaurer aussi le fichier courant si la preference n'a pas pu etre validee
                }
                return CYCLE_FAILED;
            }
            cycleChanged = true;
            return CYCLE_CHANGED;
        }
    }

    private static byte[] sha256(java.io.File f) throws Exception {
        return java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(f.toPath()));
    }

    private static boolean partOfArchiveValid(java.io.File archive, java.io.File current) throws Exception {
        if (!archive.isFile() || archive.length() == 0) return false;
        // If current is already empty, this can be a retry after reset but before cycle preference commit.
        if (Meters.ROWS.isEmpty()) return true;
        return sameFile(archive, current);
    }

    private static boolean sameFile(java.io.File a, java.io.File b) throws Exception {
        if (!a.isFile() || !b.isFile() || a.length() != b.length()) return false;
        java.security.MessageDigest da = java.security.MessageDigest.getInstance("SHA-256");
        java.security.MessageDigest db = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream ia = new java.io.FileInputStream(a);
             java.io.InputStream ib = new java.io.FileInputStream(b)) {
            byte[] ba = new byte[65536], bb = new byte[65536];
            while (true) {
                int na = ia.read(ba), nb = ib.read(bb);
                if (na != nb) return false;
                if (na < 0) break;
                da.update(ba, 0, na);
                db.update(bb, 0, nb);
            }
        }
        return java.util.Arrays.equals(da.digest(), db.digest());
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
