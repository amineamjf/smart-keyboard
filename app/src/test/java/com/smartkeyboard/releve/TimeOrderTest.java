package com.smartkeyboard.releve;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;

public class TimeOrderTest {
    private static final AutoPlan.Active ALL = r -> true;
    private Meters.Row a, b, c, d;
    private List<Meters.Row> rows;
    private final Set<Meters.Row> tried = new HashSet<>(), again = new HashSet<>();

    private static Meters.Row row(String key, String tour, String at) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = key;
        r.tournee = tour;
        r.oldIdx = "100";
        r.newIdx = "112";
        r.readAt = at;
        return r;
    }

    @Before
    public void table() {
        Meters.resetTable();
        a = row("1", "T1", "27/12/2026 07:25");
        b = row("2", "T1", "27/12/2026 07:20");
        c = row("3", "T2", "26/12/2026 09:00");
        d = row("4", "T1", "?");
        rows = new ArrayList<>(Arrays.asList(a, b, c, d));
    }

    private Meters.Row next(String tour, String key, String at) {
        return TimeOrder.next(rows, tour, key, at, tried, again, ALL);
    }

    @Test
    public void byTimeInsideTheTourUnknownLast() {
        assertSame(b, next("", "", ""));
        tried.add(b);
        assertSame(a, next("", "", ""));
        tried.add(a);
        assertSame(d, next("", "", ""));
        tried.add(d);
        assertSame(c, next("", "", ""));
    }

    @Test
    public void resumesAfterTheMarkThenTheEarlierOnes() {
        b.status = Meters.SENT;
        Meters.Row early = row("5", "T1", "27/12/2026 07:00");
        rows.add(early);
        assertSame(a, next("T1", "2", "27/12/2026 07:20"));
        tried.add(a);
        tried.add(d);
        assertSame(early, next("T1", "2", "27/12/2026 07:20"));
    }

    @Test
    public void markTourComesFirst() {
        assertSame(c, next("T2", "9", "26/12/2026 08:00"));
    }

    @Test
    public void failedGetsOneMoreTryAtTheEndOfItsTour() {
        b.status = Meters.ERROR;
        tried.addAll(Arrays.asList(a, b, d));
        assertSame(b, next("", "", ""));
        again.add(b);
        assertSame(c, next("", "", ""));
    }

    @Test
    public void neverRetriesAPossiblySentOneNorASentOne() {
        b.status = Meters.ERROR;
        b.note = "A VERIFIER: cloture peut-etre envoyee";
        a.status = Meters.SENT;
        d.status = Meters.SENT;
        c.status = Meters.SENT;
        tried.add(b);
        assertNull(next("", "", ""));
    }
}
