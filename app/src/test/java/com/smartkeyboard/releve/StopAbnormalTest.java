package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;

import org.junit.Test;

/** Option "hausse anormale en groupe": arret sur le compteur, desactivee par defaut (le groupe reste comme avant). */
public class StopAbnormalTest {
    private static AutoRules.Settings settings(boolean stop) {
        AutoRules.Settings s = new AutoRules.Settings();
        s.live = true;
        s.skipAnoms = new HashSet<>();
        s.ceiling = 60;
        s.maxDrop = 10;
        s.skipHigh = true;
        s.stopAbnormal = stop;
        return s;
    }

    private static Meters.Row row(String old, String idx) {
        Meters.Row r = new Meters.Row();
        r.oldIdx = old;
        r.newIdx = idx;
        r.anomaly = "";
        r.annotation = "";
        return r;
    }

    private static AutoRules.Range range(final boolean out) {
        return new AutoRules.Range() {
            @Override
            public boolean out(Meters.Row r, long o, long n) {
                return out;
            }

            @Override
            public String describe(Meters.Row r) {
                return "habituel 3/mois";
            }
        };
    }

    @Test
    public void offByDefaultTheGroupPassIsUnchanged() {
        AutoRules.Decision d = AutoRules.decide(row("100", "130"), settings(false), range(true));
        assertEquals(AutoRules.Kind.INDEX, d.kind);
        assertTrue(!d.review.isEmpty());
    }

    @Test
    public void onAnAbnormalRiseStopsOnThatMeterAndSendsNothing() {
        AutoRules.Decision d = AutoRules.decide(row("100", "130"), settings(true), range(true));
        assertEquals(AutoRules.Kind.STOP, d.kind);
        assertEquals(Meters.SUSPECT, d.mark);
        assertTrue(d.value.isEmpty());
    }

    @Test
    public void onANormalRiseForThisMeterTheValueIsSent() {
        AutoRules.Decision d = AutoRules.decide(row("100", "130"), settings(true), range(false));
        assertEquals(AutoRules.Kind.INDEX, d.kind);
        assertEquals("130", d.value);
    }

    @Test
    public void forcedMeterIsNeverStopped() {
        AutoRules.Settings s = settings(true);
        s.force = true;
        AutoRules.Decision d = AutoRules.decide(row("100", "130"), s, range(true));
        assertEquals(AutoRules.Kind.INDEX, d.kind);
    }
}
