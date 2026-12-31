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
        if (r == null || r.extra || !active || AutoRules.held(r)) return false;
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

    // ---------- Suivi base pendant l'automatique ----------

    /**
     * Compteur a aller chercher au lieu de celui que l'application affiche, selon l'ordre de la base.
     * null: traiter (ou passer) celui affiche. anchor = dernier compteur de la base lu dans la passe
     * (null au depart: on garde le compteur ouvert s'il est a faire). target = celui qu'on vient de chercher.
     */
    static Meters.Row dbRedirect(List<Meters.Row> rows, Meters.Row anchor, Meters.Row shown, Meters.Row target,
                                 Set<Meters.Row> tried, boolean force, Active active) {
        if (shown == null || shown == target) return null;
        if (anchor == null && !tried.contains(shown) && needsWork(shown, active.is(shown), force)) return null;
        Meters.Row due = next(rows, anchor == null ? shown : anchor, tried, force, active);
        return due == shown ? null : due;
    }

    // ---------- Application d'origine absente de l'ecran pendant une recherche ----------

    enum Away { STOP_SILENT, WAIT, LAUNCH, FAIL }

    /** follow=false ("Suivi base" coupe): comme avant, la recherche s'arrete sans rien faire. */
    static Away away(boolean follow, long awayMs, int launches) {
        if (!follow) return Away.STOP_SILENT;
        if (awayMs >= 12000) return Away.FAIL;
        if (launches == 0 && awayMs > 1500 || launches == 1 && awayMs > 6000) return Away.LAUNCH;
        return Away.WAIT;
    }

    static final String NOT_FOUND = "introuvable dans l'application";

    /**
     * Recherches ratees d'affilee apres cet echec. Suivi base: "introuvable" prouve que la recherche marche
     * (le compteur manque dans l'application d'origine), la serie repart de zero. Les autres pannes comptent.
     */
    static int lostAfter(int lost, boolean follow, String why) {
        return follow && NOT_FOUND.equals(why) ? 0 : lost + 1;
    }

    // ---------- Fermer un message de l'application d'origine ----------

    enum Ok { HIDE_KEYBOARD, TAP, CLICK }

    /**
     * Le toucher vise des coordonnees: clavier ouvert, il peut tomber sur le clavier. On le ferme d'abord;
     * ensuite un essai sur deux par l'action "clic" du bouton, que rien ne peut recouvrir.
     */
    static Ok okAction(boolean keyboardShown, int attempt) {
        if (keyboardShown && attempt < 2) return Ok.HIDE_KEYBOARD;
        return attempt % 2 == 0 ? Ok.TAP : Ok.CLICK;
    }

    /**
     * A la main, premier essai sur "Ok": le "clic" d'accessibilite part tout de suite (le geste prend plus de temps),
     * le geste n'est utilise qu'au deuxieme essai. Clavier ouvert: on le ferme d'abord comme avant.
     */
    static Ok okActionByHand(boolean keyboardShown, int attempt) {
        if (keyboardShown && attempt < 2) return Ok.HIDE_KEYBOARD;
        return attempt % 2 == 0 ? Ok.CLICK : Ok.TAP;
    }

    /** Attente entre deux touchers sur le "Ok" du message; a la main jamais plus d'une demi-seconde. */
    static long okWaitMs(boolean batch, boolean keyboardClosing) {
        if (batch) return 700;
        return keyboardClosing ? 250 : 500;
    }

    // ---------- Saisie a la main: pas d'attente fixe entre les deux "J'ai fini" ----------

    /**
     * Attente avant de relire l'ecran entre deux etapes d'un envoi. En groupe: inchangee. A la main: un tour de
     * lecture seulement, chaque etape verifie elle-meme que l'ecran est pret.
     */
    static long stepMs(boolean batch, long batchMs, long pollMs) {
        return batch ? batchMs : pollMs;
    }

    /**
     * Apres le toucher sur le champ vide: a la main on saisit des que le champ a le focus et que le clavier est
     * la; sinon au plus tard apres l'ancienne attente. En groupe: cette attente est deja passee.
     */
    static boolean readyToType(boolean batch, boolean focused, boolean keyboardShown, long sinceTapMs, long oldMs) {
        return batch || focused && keyboardShown || sinceTapMs >= oldMs;
    }

    // ---------- Jamais un index sur un autre compteur ----------

    /** Vrai quand l'ecran montre a coup sur un autre compteur que celui de la saisie (illisible: on ne conclut pas). */
    static boolean otherMeter(String expected, String shown) {
        return expected != null && shown != null && !expected.isEmpty() && !shown.isEmpty() && !expected.equals(shown);
    }

    // ---------- A la main: "Ok" vite, et ne pas s'arreter sur un echec ----------

    /** Attente avant de retoucher "Ok" a la main: courte pour les 3 premiers essais, puis comme avant. */
    static long okRetryByHandMs(int tries) {
        return tries <= 3 ? 120 : 500;
    }

    /** Reprises d'un envoi a la main apres un echec (soit 6 essais en tout). */
    static final int MAX_SEND_RETRIES = 5;

    /**
     * A la main seulement, et tant que le meme compteur est a l'ecran. Jamais apres Stop, ni pour la photo,
     * ni quand le compteur a change.
     */
    static boolean retrySend(boolean batch, String msg, int done, boolean sameMeter) {
        if (batch || !sameMeter || done >= MAX_SEND_RETRIES || msg == null) return false;
        String[] again = {"STOP: message impossible a fermer", "STOP: ni message ni changement",
                "STOP: champ non vide", "STOP: clavier pas pret", "STOP: bouton J'ai fini introuvable",
                "STOP: champ=", "STOP: le message est revenu", "STOP: pas de changement"};
        for (String a : again) if (msg.startsWith(a)) return true;
        return false;
    }

    /**
     * A la main: clavier retenu pendant l'envoi (entre le 1er "J'ai fini" et la fin). Jamais plus de 15 s sans
     * progres, ni apres un echec de saisie: il revient alors comme avant.
     */
    static boolean holdKeyboard(boolean sending, boolean batch, boolean typingFailed, long sinceStepMs) {
        return sending && !batch && !typingFailed && sinceStepMs < 15000;
    }

    /**
     * Option "affichage en groupe" (0 = comme avant, 1 = clavier masque + cartes flottantes, 2 = clavier masque seul).
     * Le clavier reste masque pendant toute la passe groupee, sauf apres un echec de saisie (il revient alors).
     */
    static boolean hideKeyboardInGroup(int view, boolean batch, boolean typingFailed) {
        return view != 0 && batch && !typingFailed;
    }

    /** Cartes (numero, ancien, nouveau) gardees visibles pendant la passe groupee. */
    static boolean cardsInGroup(int view, boolean batch) {
        return view == 1 && batch;
    }

    /**
     * Saisie a la main, option "OK immediat": le nombre tape a autant de chiffres que l'ancien index, il est
     * plus grand que lui et reste dans la limite du compteur (seuil intelligent): inutile d'attendre un chiffre de plus.
     * Egal a l'ancien, trop bas ou trop haut: on garde l'attente et les verifications habituelles.
     */
    static boolean instantOk(boolean on, String oldIdx, String typed, boolean outOfRange) {
        if (!on || oldIdx == null || typed == null) return false;
        if (!oldIdx.matches("\\d{3,9}") || !typed.matches("\\d{3,9}")) return false;
        if (typed.length() != oldIdx.length() || outOfRange) return false;
        return Long.parseLong(typed) > Long.parseLong(oldIdx);
    }

    /**
     * Anomalie / annotation d'un seul compteur (a la main): attente minimale avant de relire l'ecran, divisee par deux
     * (jamais moins de 120 ms). Chaque etape verifie ensuite l'ecran et reessaie jusqu'a son delai maximal.
     * En groupe: inchange. La prise de photo n'est pas concernee.
     */
    static long anomalyWaitMs(boolean batch, long ms) {
        return batch ? ms : Math.max(120, ms / 2);
    }

    /**
     * Mode du suivi de la base apres un releve a la main: 0 = comme avant (retour a la base apres chaque releve,
     * glissades proches), 1 = comme fin novembre (retour seulement apres une recherche faite par l'utilisateur, pas de
     * glissades proches), 2 = aucun deplacement automatique.
     */
    static boolean followAfterEveryEntry(int mode) {
        return mode == 0;
    }

    static boolean nearSwipes(int mode) {
        return mode == 0;
    }

    static boolean followAtAll(int mode) {
        return mode != 2;
    }

    /** Duree maximale de la recherche du compteur attendu par le suivi de la base (jamais pour une recherche demandee). */
    static final long FOLLOW_SEARCH_MAX_MS = 10000;

    static boolean followSearchExpired(boolean followingGoto, long sinceStartMs) {
        return followingGoto && sinceStartMs > FOLLOW_SEARCH_MAX_MS;
    }

    /**
     * Le bouton STOP n'est affiche que pour une recherche du suivi (aucun envoi, photo ni passe en cours) alors que
     * l'application d'origine n'est plus au premier plan depuis trop longtemps: la recherche est abandonnee.
     */
    static final long STALE_GOTO_MS = 8000;

    static boolean staleFollowGoto(boolean onlyGoto, boolean originalAppFront, long awayMs) {
        return onlyGoto && !originalAppFront && awayMs > STALE_GOTO_MS;
    }

    /**
     * Saisie a la main: compteur sans historique. La hausse minimale vaut pour tous les compteurs: a partir de ce nombre de m3
     * la validation automatique attend (photo requise). Sans effet si les alertes intelligentes sont coupees.
     */
    static boolean noHistoryOut(boolean smartOn, boolean hasHistory, long rise, long minRise) {
        return smartOn && !hasHistory && minRise > 0 && rise >= minRise;
    }

    /** Deux touchers sur STOP a moins de 600 ms l'un de l'autre. */
    static boolean doubleTap(long previous, long now) {
        return previous > 0 && now - previous <= 600;
    }

    // ---------- Automatique groupee: ne pas sortir de l'application, reessayer les echecs ----------

    /** 2e "retour" d'une recherche. En groupe: seulement si l'ecran du compteur est toujours la apres 2,5 s. */
    static boolean secondBack(boolean batch, long sinceFirstMs, boolean stillOnMeter) {
        return batch ? sinceFirstMs > 2500 && stillOnMeter : sinceFirstMs > 800;
    }

    /** Echecs a remettre dans la passe (une fois), jamais si la cloture a peut-etre deja ete envoyee. */
    static java.util.List<Meters.Row> failedToRetry(List<Meters.Row> rows, Set<Meters.Row> tried) {
        java.util.List<Meters.Row> out = new java.util.ArrayList<>();
        for (Meters.Row r : rows) {
            if (r.status == Meters.ERROR && tried.contains(r)
                    && (r.note == null || !r.note.contains("A VERIFIER"))) out.add(r);
        }
        return out;
    }

    // ---------- Photo en automatique groupee ----------

    /**
     * Retoucher le declencheur: en groupe seulement, sans limite. Apres chaque 3e toucher on laisse
     * d'abord agir le toucher de secours sur la validation (7 s).
     */
    static boolean reshoot(boolean batch, long sinceShotMs, int shots) {
        return batch && shots % 3 != 0 && sinceShotMs > 2500;
    }

    // ---------- Reprise apres le dernier compteur envoye ----------

    /** Le compteur memorise s'il est bien envoye, sinon le dernier envoye du tableau; null: rien d'envoye. */
    static Meters.Row lastDone(List<Meters.Row> rows, String savedKey) {
        Meters.Row last = null;
        for (Meters.Row r : rows) {
            if (r.extra || r.status != Meters.SENT) continue;
            if (r.key.equals(savedKey)) return r;
            last = r;
        }
        return last;
    }

    /** Anciens echecs, a ne pas reprendre avant la fin de la tournee. */
    static Set<Meters.Row> deferred(List<Meters.Row> rows) {
        Set<Meters.Row> out = new java.util.HashSet<>();
        for (Meters.Row r : rows) if (r.status == Meters.ERROR) out.add(r);
        return out;
    }

    // ---------- "J'ai fini" en automatique groupee ----------

    /** Le clavier cache le bas de l'ecran: on le ferme avant le bouton (3 fois au plus, puis on touche quand meme). */
    static boolean hideBeforeButton(boolean batch, boolean keyboardShown, int hides) {
        return batch && keyboardShown && hides < 3;
    }

    /** Avant le 2e "J'ai fini" le clavier est ferme dans tous les cas (3 fois au plus). */
    static boolean hideBeforeSecond(boolean keyboardShown, int hides) {
        return keyboardShown && hides < 3;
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
        return taps < 5 && sinceTapMs > 1500;   // local inhabite: comme les autres (demande du 27/12)
    }

    static boolean secondTimedOut(boolean quick, long elapsedMs) {
        return elapsedMs > 9000;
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
        return after(sameMeter, shownAlreadyDone, retries, irreversible);   // plus de cas "sans nouvel essai"
    }

    /** 31/12: les glissades "a l'aveugle" vers un compteur proche sont supprimees (retour a la logique de novembre). */
    static boolean useNearSwipes() {
        return false;
    }

    /** Apres un detour (recherche a la main dans la meme tournee), le suivi repart de la position conservee. */
    static <T> T followBase(boolean detour, T kept, T entered) {
        return detour && kept != null ? kept : entered;
    }
}
