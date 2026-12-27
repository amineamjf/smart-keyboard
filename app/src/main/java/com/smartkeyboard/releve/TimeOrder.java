package com.smartkeyboard.releve;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Automatique groupee "par heure de lecture": tournee par tournee, dans l'ordre des heures de releve.
 * Ne deplace aucune ligne du tableau: calcule seulement quel compteur vient ensuite.
 */
final class TimeOrder {
    private TimeOrder() {
    }

    /** "dd/MM/yyyy HH:mm" -> nombre triable; heure inconnue ("?" ou vide): en dernier. */
    static long timeKey(String at) {
        if (at == null || !at.matches("\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}.*")) return Long.MAX_VALUE;
        return Long.parseLong(at.substring(6, 10) + at.substring(3, 5) + at.substring(0, 2)
                + at.substring(11, 13) + at.substring(14, 16));
    }

    /**
     * Prochain compteur a traiter. markTour/markKey/markAt: dernier compteur envoye par l'automatique ("" = aucun).
     * Dans une tournee: apres la marque, puis ceux d'avant; puis un second essai des echecs (une fois).
     * null: plus rien a faire.
     */
    static Meters.Row next(List<Meters.Row> rows, String markTour, String markKey, String markAt,
                           Set<Meters.Row> tried, Set<Meters.Row> again, AutoPlan.Active active) {
        Set<String> tours = new LinkedHashSet<>();
        if (!markTour.isEmpty()) tours.add(markTour);
        for (Meters.Row r : rows) tours.add(Meters.tourneeOf(r));
        int markPos = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (markKey.equals(rows.get(i).key)) markPos = i;
        }
        long markTime = timeKey(markAt);
        for (String tour : tours) {
            List<long[]> list = new ArrayList<>();   // {heure, position dans le tableau}
            for (int i = 0; i < rows.size(); i++) {
                Meters.Row r = rows.get(i);
                if (Meters.tourneeOf(r).equals(tour) && AutoPlan.needsWork(r, active.is(r), false)) {
                    list.add(new long[]{timeKey(r.readAt), i});
                }
            }
            Collections.sort(list, (x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
            Meters.Row before = null;
            for (long[] e : list) {
                Meters.Row r = rows.get((int) e[1]);
                if (tried.contains(r)) continue;
                boolean after = markKey.isEmpty() || !tour.equals(markTour)
                        || e[0] > markTime || e[0] == markTime && e[1] > markPos;
                if (after) return r;
                if (before == null) before = r;
            }
            if (before != null) return before;
            for (long[] e : list) {
                Meters.Row r = rows.get((int) e[1]);
                // cloture peut-etre deja envoyee: jamais de second essai
                if (r.status == Meters.ERROR && !again.contains(r)
                        && (r.note == null || !r.note.contains("A VERIFIER"))) return r;
            }
        }
        return null;
    }
}
