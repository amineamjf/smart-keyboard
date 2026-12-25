package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class ResumePointTest {
    private static Meters.Row row(String key, int status) {
        Meters.Row r = new Meters.Row();
        r.key = key;
        r.compteur = key;
        r.status = status;
        return r;
    }

    private static Meters.Row early(String key) {
        Meters.Row r = row(key, Meters.NEW);
        r.note = ScanService.EARLY_TAG + "25 j";
        return r;
    }

    @Test
    public void countsTotalSentRemainingEarly() {
        List<Meters.Row> l = new ArrayList<>();
        l.add(row("a", Meters.SENT));
        l.add(row("b", Meters.NEW));
        l.add(early("c"));
        Meters.Row x = row("d", Meters.NEW);
        x.extra = true;
        l.add(x);
        int[] c = ResumePoint.counts(l);
        assertEquals(3, c[0]);
        assertEquals(1, c[1]);
        assertEquals(2, c[2]);
        assertEquals(1, c[3]);
    }

    @Test
    public void nextIsFirstPendingAfterLast() {
        List<Meters.Row> l = new ArrayList<>();
        Meters.Row a = row("a", Meters.NEW), b = row("b", Meters.SENT), c = row("c", Meters.NEW), d = row("d", Meters.NEW);
        l.add(a); l.add(b); l.add(c); l.add(d);
        assertSame(c, ResumePoint.next(l, b));
        assertSame(d, ResumePoint.next(l, c));
        assertSame(a, ResumePoint.next(l, d));   // reprend au debut
        assertSame(a, ResumePoint.next(l, null));
    }

    @Test
    public void earlyOnlyAsLastResort() {
        List<Meters.Row> l = new ArrayList<>();
        Meters.Row e = early("e"), n = row("n", Meters.NEW);
        l.add(e); l.add(n);
        assertSame(n, ResumePoint.next(l, null));
        n.status = Meters.SENT;
        assertSame(e, ResumePoint.next(l, null));
    }

    @Test
    public void nothingLeft() {
        List<Meters.Row> l = new ArrayList<>();
        l.add(row("a", Meters.SENT));
        assertNull(ResumePoint.next(l, null));
        assertNull(ResumePoint.next(new ArrayList<Meters.Row>(), null));
    }

    @Test
    public void lastNotInListStartsFromTop() {
        List<Meters.Row> l = new ArrayList<>();
        Meters.Row a = row("a", Meters.NEW);
        l.add(a);
        assertSame(a, ResumePoint.next(l, row("zz", Meters.SENT)));
    }
}
