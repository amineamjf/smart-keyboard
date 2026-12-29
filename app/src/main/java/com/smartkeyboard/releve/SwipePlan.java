package com.smartkeyboard.releve;

import java.util.List;
import java.util.Map;

/** Suivi base: compteur proche = glissades dans l'application d'origine, compteur loin = recherche. */
final class SwipePlan {
    static final int FORWARD = 10, BACK = 4, PROBE = 4;

    /** Au plus OPEN compteurs non envoyes entre les deux, et jamais plus de MAX glissades. */
    static final int OPEN = 10, MAX = 16;

    /**
     * Sens du geste, fixe: compteur suivant = de droite a gauche, precedent = de gauche a droite.
     * Il n'est jamais inverse tout seul (une glissade lente ne change pas le sens de l'application).
     */
    static boolean leftToRight(boolean next) {
        return !next;
    }

    /** Chemin reellement appris (> 0 en avant, < 0 en arriere), 0 si inconnu. */
    static int learned(Map<String, String> next, String cur, String key) {
        if (cur.isEmpty() || cur.equals(key)) return 0;
        String x = cur;
        for (int i = 1; i <= FORWARD && (x = next.get(x)) != null; i++) {
            if (x.equals(key)) return i;
        }
        x = key;
        for (int i = 1; i <= BACK && (x = next.get(x)) != null; i++) {
            if (x.equals(cur)) return -i;
        }
        return 0;
    }

    /** Distance d'apres l'ordre de la base, dans la meme tournee; 0: loin ou inconnu, donc recherche. */
    static int fromTable(List<Meters.Row> rows, Meters.Row cur, Meters.Row target) {
        int i = rows.indexOf(cur), j = rows.indexOf(target);
        if (i < 0 || j < 0 || i == j || !Meters.tourneeOf(cur).equals(Meters.tourneeOf(target))) return 0;
        int step = j > i ? 1 : -1, all = 0, open = 0;
        for (int k = i + step; ; k += step) {
            Meters.Row r = rows.get(k);
            if (!r.extra) {
                all++;
                if (r == target || r.status != Meters.SENT) open++;
            }
            if (k == j || open > OPEN) break;
        }
        return open > OPEN ? 0 : step * Math.min(all, MAX);
    }

    /** Suivi base: le chemin appris d'abord, sinon la base. Plus de glissades a l'aveugle. */
    static int steps(Map<String, String> next, List<Meters.Row> rows, String cur, String key,
                     Meters.Row curRow, Meters.Row target) {
        int n = learned(next, cur, key);
        if (n != 0 || cur.equals(key)) return n;
        return curRow == null || target == null ? 0 : fromTable(rows, curRow, target);
    }

    /**
     * > 0: glisser en avant au plus N fois; < 0: glisser en arriere au plus N fois; 0: recherche.
     * next: ordre appris de l'application d'origine (compteur -> suivant).
     */
    static int plan(Map<String, String> next, String cur, String key) {
        if (cur.isEmpty() || cur.equals(key)) return 0;
        String x = cur;
        int known = 0;
        for (int i = 1; i <= FORWARD; i++) {
            x = next.get(x);
            if (x == null) break;
            if (x.equals(key)) return i;
            known = i;
        }
        x = key;
        for (int i = 1; i <= BACK; i++) {
            x = next.get(x);
            if (x == null) break;
            if (x.equals(cur)) return -i;
        }
        // les PROBE suivants sont connus et ne contiennent pas ce compteur: il est loin
        return known >= PROBE ? 0 : PROBE;
    }
}
