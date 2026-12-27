package com.smartkeyboard.releve;

import java.util.List;
import java.util.Set;

/**
 * Conduite de la passe automatique: un compteur en echec ne l'arrete jamais. On note la raison, on reessaie,
 * puis on passe au suivant. Aucune dependance Android: couvert par AutoPlanTest.
 */
final class AutoPlan {
    private AutoPlan() {
    }

    /** Nouveaux essais sur un meme compteur avant de le laisser "a reprendre". */
    static final int MAX_RETRIES = 2;
    /** Recherches ratees d'affilee: ce n'est plus un compteur, c'est la navigation qui est en panne. */
    static final int MAX_LOST_SEARCHES = 5;

    /** Compteur de la liste de travail: quelque chose a saisir et pas encore envoye. */
    static boolean needsWork(Meters.Row r, boolean active, boolean force) {
        if (r == null || r.extra || !active) return false;
        if (r.status == Meters.SENT || r.status == Meters.UNLISTED || r.status == Meters.EXTRA) return false;
        if (force && r.status != Meters.SUSPECT) return false;
        return AutoRules.hasAnomaly(r) || Meters.isInhabiteCode(r.anomaly) || !Meters.indexToSend(r).isEmpty();
    }

    interface Active {
        boolean is(Meters.Row r);
    }

    /** Prochain compteur jamais essaye dans cette passe, dans l'ordre du tableau (avec retour au debut). */
    static Meters.Row next(List<Meters.Row> rows, Meters.Row current, Set<Meters.Row> tried, boolean force,
                           Active active) {
        int n = rows.size();
        int from = current == null ? -1 : rows.indexOf(current);
        for (int k = 1; k <= n; k++) {
            Meters.Row r = rows.get((from + k + n) % n);
            if (!tried.contains(r) && needsWork(r, active.is(r), force)) return r;
        }
        return null;
    }

    // ---------- Retrouver l'ecran du releve apres un echec ----------

    enum Fix { WAIT, READY, PRESS_OK, CANCEL_MODAL, BACK, SEARCH, GIVE_UP }

    static final class Screen {
        boolean inApp, camera, alert, modal, searchBox, meterReadable;
    }

    /** "retour" n'est jamais utilise depuis l'ecran du releve ni depuis la liste (on en sortirait). */
    static Fix recover(Screen s, int backs, long elapsedMs) {
        if (!s.inApp) {
            if (elapsedMs > 60000) return Fix.GIVE_UP;   // application d'origine fermee ou quittee
            return s.camera ? Fix.BACK : Fix.WAIT;
        }
        if (s.alert) return elapsedMs > 25000 ? Fix.SEARCH : Fix.PRESS_OK;
        if (s.modal) return backs >= 4 ? Fix.SEARCH : Fix.CANCEL_MODAL;
        if (s.meterReadable) return Fix.READY;
        if (s.searchBox || backs >= 4 || elapsedMs > 25000) return Fix.SEARCH;
        return Fix.BACK;
    }

    enum Then { RETRY, SWIPE_ON, READ_SHOWN, SEARCH }

    /**
     * Une fois l'ecran du releve retrouve. irreversible: le bouton de cloture avait deja ete touche, on ne
     * recommence jamais (risque de double envoi).
     */
    static Then after(boolean sameMeter, boolean shownAlreadyDone, int retries, boolean irreversible) {
        if (sameMeter) return !irreversible && retries < MAX_RETRIES ? Then.RETRY : Then.SWIPE_ON;
        return shownAlreadyDone ? Then.SEARCH : Then.READ_SHOWN;
    }

    // ---------- 2e toucher sur "J'ai fini" ----------

    /** Vrai: cas "local inhabite" en automatique, pour lequel l'echec du 2e toucher n'est pas rejoue. */
    static boolean quickSecondPress(boolean autoPass, Meters.Row r) {
        return autoPass && r != null && !AutoRules.hasAnomaly(r)
                && (Meters.isInhabiteCode(r.annotation) || Meters.isInhabiteCode(r.anomaly));
    }

    /** Cas rapide: un seul toucher de secours (le toucher peut ne rien declencher dans l'application). */
    static boolean mayRetapSecond(boolean quick, long sinceTapMs, int taps) {
        return taps < (quick ? 2 : 5) && sinceTapMs > 1500;
    }

    static boolean secondTimedOut(boolean quick, long elapsedMs) {
        return elapsedMs > (quick ? 4500 : 9000);
    }

    /**
     * Apres le delai court, le compteur a change tout seul (aucun retour, aucun message ferme): l'application a
     * repondu en retard, meme critere de reussite que pendant l'attente.
     */
    static boolean lateSuccess(boolean timedOut, String failedId, String shown, int backs,
                               String labelAtSend, String labelNow) {
        // le libelle "compteur : ..." doit etre lisible et different, comme pendant l'attente normale
        return timedOut && backs == 0 && !failedId.isEmpty() && !shown.isEmpty() && !shown.equals(failedId)
                && !labelNow.isEmpty() && !labelNow.equals(labelAtSend);
    }

    static Then after(boolean sameMeter, boolean shownAlreadyDone, int retries, boolean irreversible,
                      boolean noRetry) {
        return after(sameMeter, shownAlreadyDone, noRetry ? MAX_RETRIES : retries, irreversible);
    }
}
