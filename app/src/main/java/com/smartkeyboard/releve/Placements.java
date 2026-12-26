package com.smartkeyboard.releve;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Memoire des compteurs places a la main (bouton "Placer apres"): cle, cle du compteur qui le precede, et de quoi
 * le recreer. Le fichier survit a l'archivage et au remplacement du tableau: apres chaque synchronisation avec
 * Smart RV2, les compteurs places reprennent leur place (et sont recrees s'ils n'existent plus).
 * Format: cle TAB apres TAB compteur TAB client TAB adresse TAB tournee TAB contrat
 */
final class Placements {
    static final String FILE = "placements.tsv";

    private Placements() {
    }

    private static String c(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    static synchronized List<String[]> load(File f) {
        List<String[]> out = new ArrayList<>();
        if (f == null || !f.exists()) return out;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String l;
            while ((l = br.readLine()) != null) {
                String[] p = l.split("\t", -1);
                if (p.length >= 7 && !p[0].isEmpty() && !p[1].isEmpty()) out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void write(File f, List<String[]> recs) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new java.io.BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"))) {
            for (String[] p : recs) w.write(String.join("\t", p) + "\n");
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            tmp.renameTo(f);
        }
    }

    /** Enregistre (ou met a jour) la place d'un compteur. */
    static synchronized void put(File f, Meters.Row r, String afterKey) {
        try {
            if (f == null || r == null || afterKey == null || afterKey.isEmpty() || r.key.equals(afterKey)) return;
            List<String[]> recs = load(f);
            for (int i = recs.size() - 1; i >= 0; i--) if (recs.get(i)[0].equals(r.key)) recs.remove(i);
            recs.add(new String[]{r.key, afterKey, c(r.compteur), c(r.client), c(r.address), c(r.tournee), c(r.contrat)});
            write(f, recs);
        } catch (Exception ignored) {
        }
    }

    static synchronized void remove(File f, String key) {
        try {
            if (f == null || key == null) return;
            List<String[]> recs = load(f);
            boolean ch = false;
            for (int i = recs.size() - 1; i >= 0; i--) {
                if (recs.get(i)[0].equals(key)) {
                    recs.remove(i);
                    ch = true;
                }
            }
            if (ch) write(f, recs);
        } catch (Exception ignored) {
        }
    }

    /**
     * Remet chaque compteur place a sa place. Ne touche a rien si le compteur precedent n'est pas dans le tableau.
     * Un compteur absent du tableau est recree (a lire). Retourne le nombre de lignes creees ou deplacees.
     */
    static int apply(List<String[]> recs) {
        int n = 0;
        for (String[] p : recs) {
            try {
                Meters.Row after = Meters.find(p[1]);
                if (after == null || !Meters.ROWS.contains(after)) continue;
                Meters.Row r = Meters.find(p[0]);
                boolean created = false;
                if (r == null) {
                    r = new Meters.Row();
                    r.key = p[0];
                    r.compteur = p[2].isEmpty() ? p[0] : p[2];
                    r.client = p[3];
                    r.address = p[4];
                    r.tournee = p[5];
                    r.contrat = p[6];
                    r.status = Meters.NEW;
                    r.added = "PLACE";
                    r.note = "place a la main (memoire)";
                    created = true;
                } else if (r == after) {
                    continue;
                } else {
                    int i = Meters.ROWS.indexOf(r), j = Meters.ROWS.indexOf(after);
                    if (i >= 0 && i == j + 1) continue;   // deja a sa place
                }
                if (Meters.insertAfter(r, after)) n++;
                else if (created) continue;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    static int applyAll(android.content.Context ctx) {
        return apply(load(new File(ctx.getFilesDir(), FILE)));
    }
}
