package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.Test;

/** Automatique groupee: declencheur retouche tant que la photo manque, reprise apres le dernier envoye. */
public class BatchPhotoResumeTest {
    private static Meters.Row row(List<Meters.Row> rows, String key, int status) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = key;
        r.status = status;
        r.newIdx = "120";
        rows.add(r);
        return r;
    }

    @Test
    public void shutterIsPressedAgainOnlyInBatch() {
        assertTrue(AutoPlan.reshoot(true, 2600, 1));
        assertFalse(AutoPlan.reshoot(true, 1000, 1));
        assertFalse(AutoPlan.reshoot(false, 2600, 1));
    }

    @Test
    public void everyThirdShotLeavesTimeToTheFallbackThenGoesOn() {
        assertFalse(AutoPlan.reshoot(true, 8000, 3));
        assertTrue(AutoPlan.reshoot(true, 2600, 4));
        assertTrue(AutoPlan.reshoot(true, 2600, 1000));
    }

    @Test
    public void resumesAfterTheSavedMeter() {
        List<Meters.Row> rows = new ArrayList<>();
        Meters.Row a = row(rows, "A", Meters.SENT);
        row(rows, "B", Meters.NEW);
        Meters.Row c = row(rows, "C", Meters.SENT);
        Meters.Row d = row(rows, "D", Meters.NEW);
        assertSame(a, AutoPlan.lastDone(rows, "A"));
        assertSame(c, AutoPlan.lastDone(rows, ""));
        assertSame(c, AutoPlan.lastDone(rows, "B"));
        assertSame(d, AutoPlan.next(rows, c, AutoPlan.deferred(rows), false, r -> true));
    }

    @Test
    public void oldFailuresWaitForTheEndAndSentAreNeverProposed() {
        List<Meters.Row> rows = new ArrayList<>();
        Meters.Row a = row(rows, "A", Meters.SENT);
        Meters.Row b = row(rows, "B", Meters.ERROR);
        row(rows, "C", Meters.SENT);
        Meters.Row d = row(rows, "D", Meters.NEW);
        Set<Meters.Row> tried = AutoPlan.deferred(rows);
        assertSame(d, AutoPlan.next(rows, a, tried, false, r -> true));
        tried.add(d);
        d.status = Meters.SENT;
        assertNull(AutoPlan.next(rows, d, tried, false, r -> true));
        tried.removeAll(AutoPlan.failedToRetry(rows, tried));
        assertSame(b, AutoPlan.next(rows, d, tried, false, r -> true));
    }

    @Test
    public void newCycleHasNothingToResume() {
        List<Meters.Row> rows = new ArrayList<>();
        row(rows, "A", Meters.NEW);
        assertNull(AutoPlan.lastDone(rows, "A"));
    }
}
