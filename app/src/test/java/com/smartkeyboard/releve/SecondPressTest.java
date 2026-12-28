package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Echec du 2e toucher sur "J'ai fini" pour un local inhabite: memes touchers, delais et essais que les autres. */
public class SecondPressTest {
    /** Delai de la reprise de l'ecran apres un echec (ScanService.startRecover). */
    private static final long RECOVER_MS = 900;

    private static Meters.Row row(String annotation, String anomaly) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = "A1";
        r.annotation = annotation;
        r.anomaly = anomaly;
        return r;
    }

    /** Temps (ms) perdu en attente sur un compteur dont le 2e toucher ne repond jamais; taps[0] = touchers. */
    private static long lost(Meters.Row r, int[] taps) {
        boolean quick = AutoPlan.quickSecondPress(true, r);
        long total = 0;
        int retries = 0;
        while (true) {
            long t = 0, last = 0;
            int n = 1;
            taps[0]++;
            while (!AutoPlan.secondTimedOut(quick, t)) {
                t += 100;
                if (AutoPlan.mayRetapSecond(quick, t - last, n)) {
                    n++;
                    taps[0]++;
                    last = t;
                }
            }
            total += t + RECOVER_MS;
            if (AutoPlan.after(true, false, retries, false, quick) != AutoPlan.Then.RETRY) return total;
            retries++;
        }
    }

    @Test
    public void inhabitedMeterIsRetriedLikeTheOthers() {
        int[] taps = {0};
        long ms = lost(row("LOCAL INHABITE", ""), taps);
        System.out.println("MESURE local inhabite: " + ms + " ms, " + taps[0] + " touchers J'ai fini 2");
        assertEquals(3 * (9100 + RECOVER_MS), ms);
        assertEquals(15, taps[0]);
    }

    @Test
    public void otherMetersKeepTheirDelaysAndRetries() {
        int[] taps = {0};
        long ms = lost(row("", ""), taps);
        System.out.println("MESURE autre compteur: " + ms + " ms, " + taps[0] + " touchers J'ai fini 2");
        assertEquals(3 * (9100 + RECOVER_MS), ms);
        assertEquals(15, taps[0]);
    }

    @Test
    public void onlyTheInhabitedCaseInAnAutomaticPassIsQuick() {
        assertTrue(AutoPlan.quickSecondPress(true, row("03-LOCAL INHABITIE", "")));
        assertFalse(AutoPlan.quickSecondPress(false, row("LOCAL INHABITE", "")));   // saisie manuelle: inchangee
        assertFalse(AutoPlan.quickSecondPress(true, row("", "COMPTEUR BLOQUE")));
        assertFalse(AutoPlan.quickSecondPress(true, row("LOCAL INHABITE", "COMPTEUR INACCESSIBLE")));
        assertFalse(AutoPlan.quickSecondPress(true, null));
    }

    @Test
    public void failedInhabitedMeterStaysToDoAndPassGoesOn() {
        assertEquals(AutoPlan.Then.RETRY, AutoPlan.after(true, false, 0, false, true));
        assertEquals(AutoPlan.Then.SWIPE_ON, AutoPlan.after(true, false, AutoPlan.MAX_RETRIES, false, true));
        assertEquals(AutoPlan.Then.READ_SHOWN, AutoPlan.after(false, false, 0, false, true));
        Meters.Row r = row("LOCAL INHABITE", "");
        r.oldIdx = r.newIdx = "100";
        r.status = Meters.ERROR;
        assertTrue(AutoPlan.needsWork(r, true, false));
    }

    @Test
    public void lateAnswerWithoutAnyBackIsASuccessNotAFailure() {
        String a = "compteur : A1", b = "compteur : A2";
        assertTrue(AutoPlan.lateSuccess(true, "A1", "A2", 0, a, b));
        assertFalse(AutoPlan.lateSuccess(true, "A1", "A1", 0, a, a));    // meme compteur: echec
        assertFalse(AutoPlan.lateSuccess(true, "A1", "A2", 1, a, b));    // un retour a eu lieu: on ne conclut rien
        assertFalse(AutoPlan.lateSuccess(false, "A1", "A2", 0, a, b));   // autre type d'echec
        assertFalse(AutoPlan.lateSuccess(true, "A1", "A2", 0, a, ""));   // ecran a moitie affiche
    }

    @Test
    public void keyboardIsClosedBeforePressingOk() {
        org.junit.Assert.assertEquals(AutoPlan.Ok.HIDE_KEYBOARD, AutoPlan.okAction(true, 0));
        org.junit.Assert.assertEquals(AutoPlan.Ok.TAP, AutoPlan.okAction(false, 0));
        org.junit.Assert.assertEquals(AutoPlan.Ok.CLICK, AutoPlan.okAction(false, 1));
        org.junit.Assert.assertEquals(AutoPlan.Ok.TAP, AutoPlan.okAction(true, 2));   // clavier impossible a fermer
    }

    @Test
    public void keyboardIsClosedBeforeTheButtonInBatchOnly() {
        org.junit.Assert.assertTrue(AutoPlan.hideBeforeButton(true, true, 0));
        org.junit.Assert.assertFalse(AutoPlan.hideBeforeButton(false, true, 0));   // saisie a la main: comme avant
        org.junit.Assert.assertFalse(AutoPlan.hideBeforeButton(true, false, 0));
        org.junit.Assert.assertFalse(AutoPlan.hideBeforeButton(true, true, 3));    // jamais de boucle
    }

    @Test
    public void searchDoesNotLeaveTheAppInBatch() {
        org.junit.Assert.assertFalse(AutoPlan.secondBack(true, 1100, false));
        org.junit.Assert.assertFalse(AutoPlan.secondBack(true, 3000, false));
        org.junit.Assert.assertTrue(AutoPlan.secondBack(true, 3000, true));
        org.junit.Assert.assertTrue(AutoPlan.secondBack(false, 900, false));   // hors groupe: comme avant
    }

    @Test
    public void failedMetersComeBackButNeverAPossiblySentOne() {
        Meters.Row a = row("", ""), b = row("", "");
        a.status = b.status = Meters.ERROR;
        b.note = "A VERIFIER: cloture peut-etre envoyee";
        java.util.List<Meters.Row> rows = java.util.Arrays.asList(a, b);
        assertEquals(java.util.Collections.singletonList(a),
                AutoPlan.failedToRetry(rows, new java.util.HashSet<>(rows)));
    }

    @Test
    public void keyboardIsClosedBeforeTheSecondPressAlsoByHand() {
        org.junit.Assert.assertTrue(AutoPlan.hideBeforeSecond(true, 0));
        org.junit.Assert.assertFalse(AutoPlan.hideBeforeSecond(false, 0));
        org.junit.Assert.assertFalse(AutoPlan.hideBeforeSecond(true, 3));
    }

    @Test
    public void byHandTheMessageNeverWaitsMoreThanHalfASecond() {
        org.junit.Assert.assertEquals(700, AutoPlan.okWaitMs(true, false));
        org.junit.Assert.assertEquals(500, AutoPlan.okWaitMs(false, false));
        org.junit.Assert.assertEquals(250, AutoPlan.okWaitMs(false, true));
    }
}
