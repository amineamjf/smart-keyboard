package com.smartkeyboard.releve;

import java.util.List;

/**
 * "Ou j'en suis": quels compteurs restent a faire et lequel est le suivant.
 * Un compteur restant = pas encore envoye ("Non vu"), de la tournee choisie, present dans l'application d'origine.
 * Le suivant = le premier restant apres le dernier compteur saisi (dans l'ordre du tableau), sinon le premier restant.
 * Les compteurs sautes parce que trop tot sont comptes comme restants mais ne sont proposes qu'en dernier recours.
 */
final class ResumePoint {
    private ResumePoint() {
    }

    static boolean counted(Meters.Row x) {
        return x != null && !x.extra && x.status != Meters.UNLISTED && Meters.isActive(x) && !Meters.isOffApp(x);
    }

    static boolean pending(Meters.Row x) {
        return counted(x) && x.status == Meters.NEW;
    }

    static boolean early(Meters.Row x) {
        return x != null && x.note != null && x.note.contains(ScanService.EARLY_TAG);
    }

    /** {total, envoyes, restants, dont trop tot}. */
    static int[] counts(List<Meters.Row> rows) {
        int tot = 0, sent = 0, rest = 0, early = 0;
        for (Meters.Row x : rows) {
            if (!counted(x)) continue;
            tot++;
            if (x.status == Meters.SENT) sent++;
            if (pending(x)) {
                rest++;
                if (early(x)) early++;
            }
        }
        return new int[]{tot, sent, rest, early};
    }

    static Meters.Row next(List<Meters.Row> rows, Meters.Row last) {
        int n = rows.size();
        int start = last == null ? -1 : rows.indexOf(last);
        Meters.Row fallbackEarly = null;
        for (int k = 1; k <= n; k++) {
            int idx = start + k;
            if (idx >= n) idx -= n;
            if (idx < 0) continue;
            Meters.Row x = rows.get(idx);
            if (!pending(x)) continue;
            if (early(x)) {
                if (fallbackEarly == null) fallbackEarly = x;
                continue;
            }
            return x;
        }
        return fallbackEarly;
    }
}
