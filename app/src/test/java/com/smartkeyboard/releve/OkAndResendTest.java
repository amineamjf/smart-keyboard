package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A la main: "Ok" retouche vite, un echec relance la saisie au lieu d'arreter. */
public class OkAndResendTest {
    @Test
    public void firstOkRetriesAreAtMostHalfOfTheOldWait() {
        for (int t = 1; t <= 3; t++) assertTrue(AutoPlan.okRetryByHandMs(t) * 2 <= AutoPlan.okWaitMs(false, false));
        assertEquals(500, AutoPlan.okRetryByHandMs(4));
    }

    @Test
    public void aReturningMessageIsAnsweredMoreThanTwice() {
        for (int done = 0; done < AutoPlan.MAX_SEND_RETRIES; done++) {
            assertTrue(AutoPlan.retrySend(false, "STOP: le message est revenu", done, true));
        }
        assertFalse(AutoPlan.retrySend(false, "STOP: le message est revenu", AutoPlan.MAX_SEND_RETRIES, true));
    }

    @Test
    public void neverOnAnotherMeterInBatchOrForThePhoto() {
        assertFalse(AutoPlan.retrySend(false, "STOP: pas de changement apres la 2e validation", 0, false));
        assertFalse(AutoPlan.retrySend(true, "STOP: pas de changement apres la 2e validation", 0, true));
        assertFalse(AutoPlan.retrySend(false, "STOP: photo non validee, rien n'est envoye", 0, true));
        assertFalse(AutoPlan.retrySend(false, "STOP: le compteur a change pendant la saisie", 0, true));
        assertFalse(AutoPlan.retrySend(false, "arret demande", 0, true));
    }
}
