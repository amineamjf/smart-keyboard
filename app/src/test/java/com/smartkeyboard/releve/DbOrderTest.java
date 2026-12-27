package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;

/** "Suivi base" pendant l'automatique: la base du clavier decide quel compteur vient ensuite. */
public class DbOrderTest {
    private static final AutoPlan.Active ALL = r -> true;
    private Meters.Row a, b, c;
    private List<Meters.Row> rows;
    private final Set<Meters.Row> tried = new HashSet<>();

    private static Meters.Row row(String key) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = key;
        r.oldIdx = "100";
        r.newIdx = "112";
        return r;
    }

    @Before
    public void table() {
        Meters.resetTable();
        a = row("1");
        b = row("2");
        c = row("3");
        rows = new ArrayList<>(Arrays.asList(a, b, c));
    }

    private Meters.Row redirect(Meters.Row anchor, Meters.Row shown, Meters.Row target) {
        return AutoPlan.dbRedirect(rows, anchor, shown, target, tried, false, ALL);
    }

    @Test
    public void appShowsTheNextMeterOfTheBase() {
        tried.add(a);
        assertNull(redirect(a, b, null));
    }

    @Test
    public void appOrderDiffersFromTheBase() {
        tried.add(a);
        assertSame(b, redirect(a, c, null));
    }

    @Test
    public void appShowsAMeterAlreadySentOrWithoutWork() {
        tried.add(a);
        Meters.Row x = row("9");
        x.status = Meters.SENT;
        rows.add(x);
        assertSame(b, redirect(a, x, null));
    }

    @Test
    public void startKeepsTheShownMeterWhenItHasWork() {
        assertNull(redirect(null, b, null));
        b.newIdx = "";
        assertSame(c, redirect(null, b, null));
    }

    @Test
    public void meterJustSearchedIsProcessedNotSearchedAgain() {
        tried.add(a);
        tried.add(c);     // hop() l'a deja note comme essaye
        assertNull(redirect(a, c, c));
    }

    @Test
    public void unreachableMeterIsNotAskedTwice() {
        tried.add(a);
        tried.add(b);     // recherche ratee
        assertSame(c, redirect(a, a, null));
    }

    @Test
    public void nothingLeftMeansNoRedirect() {
        tried.addAll(rows);
        assertNull(redirect(c, a, null));
    }

    @Test
    public void originalAppNotOnScreen() {
        assertEquals(AutoPlan.Away.STOP_SILENT, AutoPlan.away(false, 0, 0));       // Suivi base coupe: comme avant
        assertEquals(AutoPlan.Away.WAIT, AutoPlan.away(true, 500, 0));             // chargement normal
        assertEquals(AutoPlan.Away.LAUNCH, AutoPlan.away(true, 1600, 0));
        assertEquals(AutoPlan.Away.WAIT, AutoPlan.away(true, 4000, 1));
        assertEquals(AutoPlan.Away.LAUNCH, AutoPlan.away(true, 6500, 1));
        assertEquals(AutoPlan.Away.FAIL, AutoPlan.away(true, 12500, 2));
    }

    @Test
    public void meterNotFoundDoesNotStopThePass() {
        assertEquals(0, AutoPlan.lostAfter(4, true, AutoPlan.NOT_FOUND));          // on passe au suivant
        assertEquals(5, AutoPlan.lostAfter(4, true, "recherche bloquee"));          // panne: la garde reste
        assertEquals(5, AutoPlan.lostAfter(4, false, AutoPlan.NOT_FOUND));          // Suivi base coupe: comme avant
    }
}
