package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutoGuardTest {
    private static Meters.Row row(String anomaly, String annotation) {
        Meters.Row r = new Meters.Row();
        r.anomaly = anomaly;
        r.annotation = annotation;
        return r;
    }

    @Test
    public void anomalyAndInhabitedMetersAreNeverSkippedAfterAFailure() {
        assertFalse(AutoGuard.maySkip(row("COMPTEUR BLOQUE", ""), true));
        assertFalse(AutoGuard.maySkip(row("", "LOCAL INHABITE"), true));
        assertFalse(AutoGuard.maySkip(row("INHABITE", ""), true));
    }

    @Test
    public void ordinaryMeterMaySkipOnlyFromTheReadingScreen() {
        assertTrue(AutoGuard.maySkip(row("RAS", ""), true));
        assertFalse(AutoGuard.maySkip(row("RAS", ""), false));
    }

    @Test
    public void noRetryAwayFromTheReadingScreen() {
        assertTrue(AutoGuard.mayRetry(true));
        assertFalse(AutoGuard.mayRetry(false));
    }
}
