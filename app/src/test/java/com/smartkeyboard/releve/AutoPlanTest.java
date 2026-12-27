package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;

/** La passe doit atteindre le dernier compteur, quels que soient les echecs, sans perdre aucun resultat. */
public class AutoPlanTest {
    @Before
    public void clear() {
        Meters.resetTable();
    }

    private static final AutoPlan.Active ALL = r -> true;

    private static Meters.Row row(String key, String idx, String anomaly, String annotation) {
        Meters.Row r = new Meters.Row();
        r.compteur = key;
        r.key = key;
        r.oldIdx = "100";
        r.newIdx = idx;
        r.anomaly = anomaly;
        r.annotation = annotation;
        return r;
    }

    /** Simule la passe: 'failures' = nombre d'echecs (lecture, photo, enregistrement) avant reussite. */
    private static String run(List<Meters.Row> rows, Map<String, Integer> failures) {
        Set<Meters.Row> tried = new HashSet<>();
        StringBuilder log = new StringBuilder();
        Meters.Row cur = null;
        for (int guard = 0; guard < 100; guard++) {
            Meters.Row r = AutoPlan.next(rows, cur, tried, false, ALL);
            if (r == null) return log.toString().trim();
            cur = r;
            tried.add(r);
            int retries = 0;
            while (true) {
                Integer f = failures.get(r.key);
                if (f == null || f == 0) {
                    r.status = Meters.SENT;
                    break;
                }
                failures.put(r.key, f - 1);
                r.status = Meters.ERROR;
                r.note = ScanService.SKIP_TAG + "echec";
                if (AutoPlan.after(true, false, retries, false) != AutoPlan.Then.RETRY) break;
                retries++;
            }
            log.append(r.key).append(r.status == Meters.SENT ? "=ok " : "=a-reprendre ");
        }
        throw new AssertionError("la passe ne se termine pas");
    }

    @Test
    public void reachesTheLastMeterThroughMixedStatesAndFailures() {
        List<Meters.Row> rows = new ArrayList<>();
        Collections.addAll(rows,
                row("1", "", "", "LOCAL INHABITE"), row("2", "", "", "LOCAL INHABITE"),
                row("3", "100", "INHABITE", ""), row("4", "", "COMPTEUR BLOQUE", ""),
                row("5", "112", "", ""), row("6", "", "COMPTEUR INACCESSIBLE", ""),
                row("7", "", "", "LOCAL INHABITE"), row("8", "130", "", ""));
        Map<String, Integer> failures = new HashMap<>();
        failures.put("2", 1);     // reussit au 2e essai
        failures.put("4", 9);     // photo impossible
        failures.put("5", 9);     // enregistrement impossible
        failures.put("6", 2);     // reussit au 3e essai
        failures.put("7", 9);
        assertEquals("1=ok 2=ok 3=ok 4=a-reprendre 5=a-reprendre 6=ok 7=a-reprendre 8=ok", run(rows, failures));
        for (Meters.Row r : rows) {
            boolean failed = r.key.equals("4") || r.key.equals("5") || r.key.equals("7");
            assertEquals(r.key, failed ? Meters.ERROR : Meters.SENT, r.status);
        }
        assertEquals("112", rows.get(4).newIdx);   // le releve en echec est conserve
        // passe suivante: seuls les compteurs rates sont repris
        assertEquals("4=ok 5=ok 7=ok", run(rows, new HashMap<>()));
    }

    @Test
    public void everyMeterFailingStillEndsAndKeepsAll() {
        List<Meters.Row> rows = new ArrayList<>();
        Map<String, Integer> failures = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            rows.add(row("m" + i, "110", "", ""));
            failures.put("m" + i, 99);
        }
        assertEquals(20, run(rows, failures).split(" ").length);
        for (Meters.Row r : rows) assertEquals("110", r.newIdx);
    }

    @Test
    public void workListWrapsAroundAndIgnoresDoneOrEmptyRows() {
        List<Meters.Row> rows = new ArrayList<>();
        Collections.addAll(rows, row("a", "110", "", ""), row("b", "", "", ""), row("c", "110", "", ""),
                row("d", "110", "", ""));
        rows.get(3).status = Meters.SENT;
        Set<Meters.Row> tried = new HashSet<>();
        assertEquals("a", AutoPlan.next(rows, rows.get(2), tried, false, ALL).key);
        tried.add(rows.get(0));
        assertEquals("c", AutoPlan.next(rows, rows.get(0), tried, false, ALL).key);
    }

    private static AutoPlan.Screen screen() {
        AutoPlan.Screen s = new AutoPlan.Screen();
        s.inApp = true;
        return s;
    }

    @Test
    public void recoveryNeverGoesBackFromTheReadingScreenOrTheList() {
        AutoPlan.Screen s = screen();
        s.meterReadable = true;
        assertEquals(AutoPlan.Fix.READY, AutoPlan.recover(s, 0, 0));
        s.alert = true;
        assertEquals(AutoPlan.Fix.PRESS_OK, AutoPlan.recover(s, 0, 0));
        s = screen();
        s.searchBox = true;
        assertEquals(AutoPlan.Fix.SEARCH, AutoPlan.recover(s, 0, 0));
        s = screen();
        assertEquals(AutoPlan.Fix.BACK, AutoPlan.recover(s, 0, 0));
        assertEquals(AutoPlan.Fix.SEARCH, AutoPlan.recover(s, 4, 0));
    }

    @Test
    public void cameraIsClosedButOtherAppsAreLeftAlone() {
        AutoPlan.Screen s = new AutoPlan.Screen();
        s.camera = true;
        assertEquals(AutoPlan.Fix.BACK, AutoPlan.recover(s, 0, 0));
        s.camera = false;
        assertEquals(AutoPlan.Fix.WAIT, AutoPlan.recover(s, 0, 1000));
        assertEquals(AutoPlan.Fix.GIVE_UP, AutoPlan.recover(s, 0, 61000));
    }

    @Test
    public void noSecondSubmissionAfterAnIrreversibleTap() {
        assertEquals(AutoPlan.Then.SWIPE_ON, AutoPlan.after(true, false, 0, true));
        assertEquals(AutoPlan.Then.READ_SHOWN, AutoPlan.after(false, false, 0, true));
        assertEquals(AutoPlan.Then.SEARCH, AutoPlan.after(false, true, 0, false));
    }
}
