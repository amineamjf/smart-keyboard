package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;

/** "Voir les restants": seuls les compteurs non termines dans le cycle en cours. */
public class RemainingRuleTest {
    private static final String CYCLE = "2026-12";
    private final Map<String, Meters.Closed> closed = new HashMap<>();

    @Before
    public void clear() {
        Meters.resetTable();
        Meters.HEADS = new String[0];
    }

    private static Meters.Row row(String key, int status, String idx) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = key;
        r.contrat = "90" + key;
        r.oldIdx = "100";
        r.newIdx = idx;
        r.status = status;
        return r;
    }

    private void close(String key, String idx, String date) {
        Meters.Closed c = new Meters.Closed();
        c.key = key;
        if (!key.startsWith("90")) c.meter = key;
        c.idx = idx;
        c.date = date;
        closed.put(key, c);
    }

    private boolean remaining(Meters.Row r, Meters.Row... others) {
        List<Meters.Row> all = new ArrayList<>();
        all.add(r);
        for (Meters.Row o : others) all.add(o);
        return RemainingRule.isRemaining(r, closed, CYCLE, RemainingRule.sharedContracts(all));
    }

    @Test
    public void sentIsDone() {
        assertFalse(remaining(row("1", Meters.SENT, "112")));
    }

    @Test
    public void failedAndUnfinishedStayVisible() {
        for (int s : new int[]{Meters.NEW, Meters.SIM, Meters.ERROR, Meters.PHOTO, Meters.SUSPECT,
                Meters.UNKNOWN, Meters.NODATA}) {
            assertTrue("statut " + s, remaining(row("1", s, "112")));
        }
    }

    @Test
    public void offAppAndExtraRowsAreNotListed() {
        assertFalse(remaining(row("1", Meters.UNLISTED, "")));
        Meters.Row x = row("2", Meters.EXTRA, "");
        x.extra = true;
        assertFalse(remaining(x));
    }

    @Test
    public void closureOfThisCycleWithSameIndexIsDone() {
        close("901", "112", "2026-12-20 09:00");
        assertFalse(remaining(row("1", Meters.ERROR, "112")));
        closed.clear();
        close("2", "112", "20/12/2026 09:00");
        assertFalse(remaining(row("2", Meters.NEW, "112")));
    }

    @Test
    public void oldOrDoubtfulClosureHidesNothing() {
        close("901", "112", "2026-11-25T09:00:00");          // cycle precedent
        assertTrue(remaining(row("1", Meters.NEW, "112")));
        close("901", "112", "");                              // date inconnue
        assertTrue(remaining(row("1", Meters.NEW, "112")));
        close("901", "90", "2026-12-20T09:00:00");            // autre index
        assertTrue(remaining(row("1", Meters.ERROR, "112")));
        close("901", "112", "2026-12-20T09:00:00");           // contrat partage par deux compteurs
        assertFalse(remaining(row("1", Meters.NEW, "112")));  // temoin: seul, ce contrat prouve la cloture
        Meters.Row twin = row("2", Meters.NEW, "112");
        twin.contrat = "901";
        assertTrue(remaining(row("1", Meters.NEW, "112"), twin));
    }

    @Test
    public void readingCancelledInTheAppIsToRedo() {
        Meters.Row r = row("1", Meters.SENT, "112");
        r.note = "ANNULEE dans l'application (journal)";
        assertTrue(remaining(r));
    }

    @Test
    public void rowFilledFromAnOldJournalLineStaysVisible() {
        Meters.Row r = row("1", Meters.SENT, "112");
        r.note = "complete depuis le journal de l'application (2026-11-25 09:00)";
        close("901", "112", "2026-11-25 09:00");             // lecture du cycle precedent
        assertTrue(remaining(r));
        close("901", "112", "2026-12-20 09:00");             // lecture de ce cycle
        assertFalse(remaining(r));
        closed.clear();                                       // aucune date connue: comme avant, envoye
        assertFalse(remaining(r));
    }
}
