package com.smartkeyboard.releve;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Regle "compteur trop tot": l'application d'origine affiche le nombre de jours depuis la derniere lecture
 * (carre colore a droite de "J'ai fini": vert de 28 a 31, rouge au-dela). Un compteur dont le nombre de jours est
 * inferieur au minimum est saute par l'automatique et sera lu automatiquement quand il atteindra le minimum.
 * Un nombre de jours inconnu (-1) ne saute jamais. Les compteurs en retard (plus de 31 jours) sont saisis normalement.
 */
final class EarlyRule {
    static final int NORMAL_MAX = 31;
    static final int MIN_DEFAULT = 28;

    private EarlyRule() {
    }

    static boolean isEarly(int days, int min) {
        return days >= 0 && days < min;
    }

    static boolean isLate(int days) {
        return days > NORMAL_MAX;
    }

    /** Date (dd/MM) a laquelle le compteur atteindra le minimum de jours. */
    static String readyOn(int days, int min, long nowMs) {
        long t = nowMs + (long) Math.max(0, min - days) * 24L * 3600L * 1000L;
        return new SimpleDateFormat("dd/MM", Locale.FRANCE).format(new Date(t));
    }

    /** Note affichee dans le tableau et dans l'export des compteurs sautes (sans le prefixe "SAUTE AUTO: "). */
    static String reason(int days, int min, long nowMs) {
        return "TROP TOT: " + days + " j (minimum " + min + "), pret le " + readyOn(days, min, nowMs);
    }
}
