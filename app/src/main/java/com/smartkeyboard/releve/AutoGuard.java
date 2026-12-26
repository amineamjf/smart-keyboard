package com.smartkeyboard.releve;

/** Regles de securite de l'automatique apres un echec sur un compteur. */
final class AutoGuard {
    private AutoGuard() {
    }

    /** Un compteur avec anomalie ou annotation n'est jamais depasse sans avoir ete traite. */
    static boolean special(Meters.Row r) {
        if (r == null) return false;
        return !Meters.noAnomaly(r.anomaly) || !Meters.noAnnotation(r.annotation);
    }

    /**
     * Nouvel essai seulement si l'ecran Releve est encore affiche: on ne fait jamais "retour" a l'aveugle
     * (depuis un autre ecran, "retour" emmene dans une liste sans rapport).
     */
    static boolean mayRetry(boolean onReleve) {
        return onReleve;
    }

    /** Passer au suivant apres un echec: compteur ordinaire seulement, et toujours sur l'ecran Releve. */
    static boolean maySkip(Meters.Row r, boolean onReleve) {
        return onReleve && !special(r);
    }
}
