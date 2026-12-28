package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;

import org.junit.Test;

/** Saisie a la main sans attente fixe; un envoi peut-etre parti n'est jamais renvoye par l'automatique. */
public class FastEntryAndVerifyTest {
    private static Meters.Row row(String note, int status) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = "A1";
        r.annotation = r.anomaly = "";
        r.oldIdx = "10";
        r.newIdx = "12";
        r.note = note;
        r.status = status;
        return r;
    }

    private static Meters.Row maybe() {
        return row("SAUTE AUTO: x | " + AutoRules.MAYBE_SENT, Meters.ERROR);
    }

    @Test
    public void byHandNoFixedDelayBatchUnchanged() {
        assertEquals(60, AutoPlan.stepMs(false, 250, 60));
        assertEquals(60, AutoPlan.stepMs(false, 1000, 60));
        assertEquals(250, AutoPlan.stepMs(true, 250, 60));
    }

    @Test
    public void typingStartsWhenReadyAndNeverLaterThanBefore() {
        assertTrue(AutoPlan.readyToType(false, true, true, 60, 250));
        assertFalse(AutoPlan.readyToType(false, false, true, 60, 250));
        assertFalse(AutoPlan.readyToType(false, true, false, 60, 250));
        assertTrue(AutoPlan.readyToType(false, false, false, 250, 250));
        assertTrue(AutoPlan.readyToType(true, false, false, 0, 250));
    }

    @Test
    public void possiblySentMeterIsNeverPickedByAPass() {
        Meters.Row m = maybe();
        assertTrue(AutoRules.maybeSent(m));
        assertFalse(AutoPlan.needsWork(m, true, false));
        assertNull(AutoPlan.next(Arrays.asList(m), null, new HashSet<>(), false, r -> true));
        assertNull(TimeOrder.next(Arrays.asList(m), "", "", "", new HashSet<>(), new HashSet<>(), r -> true));
        assertNotNull(AutoRules.excluded(m, true, false, false));
        assertEquals("12", m.newIdx);
    }

    @Test
    public void userActionOnThatMeterAndOrdinaryFailuresAreNotBlocked() {
        assertNull(AutoRules.excluded(maybe(), true, false, true));
        Meters.Row e = row("SAUTE AUTO: x", Meters.ERROR);
        assertNull(AutoRules.excluded(e, true, false, false));
        assertTrue(AutoPlan.needsWork(e, true, false));
        assertFalse(AutoRules.maybeSent(row("saisi: 12 | A VERIFIER: hors limites", Meters.SENT)));
    }

    @Test
    public void aNewNoteKeepsTheTrace() {
        assertTrue(AutoRules.keepMaybeSent(maybe(), "index 12 non confirme").contains(AutoRules.MAYBE_SENT));
        assertEquals("n", AutoRules.keepMaybeSent(row("", Meters.NEW), "n"));
    }

    @Test
    public void theApplicationLogStillConfirmsAPossiblySentMeter() {
        Meters.Row m = maybe();
        m.contrat = "1272508";
        Meters.Closed c = new Meters.Closed();
        c.key = "1272508";
        c.idx = "12";
        c.date = "2026-12-28 10:00:00";
        java.util.Map<String, Meters.Closed> log = new java.util.HashMap<>();
        log.put(c.key, c);
        assertEquals(1, LogResume.markClosed(Arrays.asList(m), log, "2026-12").size());
        assertEquals(Meters.SENT, m.status);
        assertFalse(AutoRules.maybeSent(m));
    }
}
