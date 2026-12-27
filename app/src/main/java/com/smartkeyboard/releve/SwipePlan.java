package com.smartkeyboard.releve;

import java.util.Map;

/** Suivi base: compteur proche = glissades dans l'application d'origine, compteur loin = recherche. */
final class SwipePlan {
    static final int FORWARD = 10, BACK = 4, PROBE = 4;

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
