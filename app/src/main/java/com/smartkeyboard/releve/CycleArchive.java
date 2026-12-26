package com.smartkeyboard.releve;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Archivage manuel du cycle (bouton "Archiver et commencer un nouveau relevé").
 * Meme resultat que le changement de cycle automatique demande par Smart RV2: le tableau actuel est copie tel quel
 * dans files/archive/table_AAAA-MM.tsv, puis le tableau est vide et le cycle suivant devient le cycle en cours.
 * Les fichiers d'archive ne sont jamais supprimes ni ecrases (un nom libre est choisi). Les photos ne sont pas touchees.
 */
final class CycleArchive {
    /** Jour de coupure du cycle (le meme que Smart RV2 par defaut). */
    static final int CUT = 18;

    private CycleArchive() {
    }

    /** "dd/MM/yyyy HH:mm" -> "yyyy-MM-dd" (vide si la date est inconnue). */
    static String isoOfLocal(String l) {
        if (l == null || l.length() < 10 || l.charAt(2) != '/' || l.charAt(5) != '/') return "";
        for (int i : new int[]{0, 1, 3, 4, 6, 7, 8, 9}) {
            if (l.charAt(i) < '0' || l.charAt(i) > '9') return "";
        }
        return l.substring(6, 10) + "-" + l.substring(3, 5) + "-" + l.substring(0, 2);
    }

    /** Cycle suivant d'un cycle "AAAA-MM" (vide si le format est faux). */
    static String next(String cyc) {
        try {
            if (cyc == null || cyc.length() != 7 || cyc.charAt(4) != '-') return "";
            int y = Integer.parseInt(cyc.substring(0, 4)), m = Integer.parseInt(cyc.substring(5, 7));
            if (m < 1 || m > 12) return "";
            if (++m == 13) {
                m = 1;
                y++;
            }
            return String.format(java.util.Locale.ROOT, "%04d-%02d", y, m);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Cycle du tableau actuel: celui memorise; sinon celui de la derniere lecture du tableau; sinon celui d'aujourd'hui.
     */
    static String currentCycle(Context c) {
        String cur = c.getSharedPreferences("cycle", Context.MODE_PRIVATE).getString("cur", "");
        if (cur.length() == 7) return cur;
        String best = "";
        for (Meters.Row r : Meters.ROWS) {
            String iso = isoOfLocal(r.readAt);
            if (!iso.isEmpty() && iso.compareTo(best) > 0) best = iso;
        }
        if (best.isEmpty()) {
            java.util.Calendar k = java.util.Calendar.getInstance();
            best = String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", k.get(java.util.Calendar.YEAR),
                    k.get(java.util.Calendar.MONTH) + 1, k.get(java.util.Calendar.DAY_OF_MONTH));
        }
        return Meters.cycleOf(best, CUT);
    }

    private static File freeName(File dir, String base) {
        File f = new File(dir, base + ".tsv");
        for (int i = 2; f.exists(); i++) f = new File(dir, base + "_" + i + ".tsv");
        return f;
    }

    /**
     * Archive et vide le tableau. A appeler depuis un fil de travail. Renvoie null si tout s'est bien passe,
     * sinon un message court (rien n'est alors vide).
     */
    static String archive(Context ctx) {
        final Context c = ctx.getApplicationContext();
        try {
            ScanService.ensureLoaded(c);
            if (ScanService.autoRunning) return "Automatisation en cours: arr\u00EAtez-la d'abord.";
            if (Meters.ROWS.isEmpty()) return "Le tableau est vide: rien \u00E0 archiver.";
            String cur = currentCycle(c), nxt = next(cur);
            if (nxt.isEmpty()) return "Cycle actuel inconnu: rien n'a \u00E9t\u00E9 modifi\u00E9.";
            File src = new File(c.getFilesDir(), "table.tsv");
            Meters.save(src);                    // le fichier reflete exactement le tableau en memoire
            if (!src.exists() || src.length() == 0) return "Tableau non enregistr\u00E9: rien n'a \u00E9t\u00E9 modifi\u00E9.";
            AutoBackup.forceAndWait(c);          // copie complete du telephone avant d'archiver et de vider
            File dir = new File(c.getFilesDir(), "archive");
            dir.mkdirs();
            File dst = freeName(dir, "table_" + cur);
            try (InputStream is = new FileInputStream(src); OutputStream os = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            }
            if (dst.length() != src.length()) return "Archive incompl\u00E8te: rien n'a \u00E9t\u00E9 modifi\u00E9.";
            Meters.resetTable();
            SharedPreferences sp = c.getSharedPreferences("cycle", Context.MODE_PRIVATE);
            sp.edit().putString("cur", nxt).apply();
            ScanService.saveTable(c);
            return null;
        } catch (Throwable t) {
            return "Archivage impossible: rien n'a \u00E9t\u00E9 modifi\u00E9.";
        }
    }

    /** Vrai si le cycle envoye par Smart RV2 (AAAA-MM) est plus ancien que celui d'ici: RV2 n'est pas encore archive. */
    static boolean rv2Behind(String rv2Cycle, String cur) {
        if (rv2Cycle == null || cur == null) return false;
        if (rv2Cycle.length() != 7 || cur.length() != 7) return false;
        return rv2Cycle.compareTo(cur) < 0;
    }
}
