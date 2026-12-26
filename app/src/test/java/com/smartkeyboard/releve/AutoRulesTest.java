package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** REGRESSION DE L'AUTOMATIQUE. Ne pas modifier une attente existante sans l'accord de l'utilisateur. */
public class AutoRulesTest {
    @Before
    public void clear() {
        Meters.resetTable();
    }

    private static final AutoRules.Range WITHIN = range(false);

    private static AutoRules.Range range(final boolean out) {
        return new AutoRules.Range() {
            @Override
            public boolean out(Meters.Row r, long o, long n) {
                return out;
            }

            @Override
            public String describe(Meters.Row r) {
                return "seuil";
            }
        };
    }

    private static AutoRules.Settings real() {
        AutoRules.Settings s = new AutoRules.Settings();
        s.live = true;
        s.skipAnoms = new HashSet<>();
        s.ceiling = 60;
        s.maxDrop = 10;
        s.skipHigh = true;
        return s;
    }

    private static Meters.Row row(String old, String idx, String anomaly, String annotation) {
        Meters.Row r = new Meters.Row();
        r.oldIdx = old;
        r.newIdx = idx;
        r.anomaly = anomaly;
        r.annotation = annotation;
        return r;
    }

    private static AutoRules.Decision run(Meters.Row r, AutoRules.Settings s) {
        AutoRules.normalize(r);
        return AutoRules.decide(r, s, WITHIN);
    }

    @Test
    public void importedListIsFullyProcessedInOrder() throws Exception {
        List<String[]> rows = new ArrayList<>();
        Collections.addAll(rows,
                new String[]{"N Compteur", "Ancien index", "Nouvel index", "Anomalie", "Annotation"},
                new String[]{"1001", "100", "", "", "LOCAL INHABITE"},
                new String[]{"1002", "100", "", "", "LOCAL INHABITE"},
                new String[]{"1003", "100", "100", "INHABITE", ""},
                new String[]{"1004", "100", "112", "RAS", ""},
                new String[]{"1005", "100", "105", "COMPTEUR BLOQUE", ""},
                new String[]{"1006", "100", "", "COMPTEUR INACCESSIBLE", ""},
                new String[]{"1007", "100", "112", "", ""},
                new String[]{"1008", "100", "", "", ""});
        Meters.importSheets(Collections.singletonList(rows));
        StringBuilder got = new StringBuilder();
        for (Meters.Row r : Meters.ROWS) {
            assertNull(r.compteur, AutoRules.excluded(r, true, false));
            AutoRules.Decision d = run(r, real());
            got.append(r.compteur).append('=').append(d.kind).append(':').append(d.value).append(' ');
        }
        assertEquals("1001=ANNOTATION:100 1002=ANNOTATION:100 1003=ANNOTATION:100 1004=INDEX:112 "
                + "1005=ANOMALY: 1006=ANOMALY: 1007=INDEX:112 1008=SKIP: ", got.toString());
    }

    @Test
    public void noCombinationIsEverSkippedSilently() {
        String[] olds = {"", "100"}, idxs = {"", "100", "112", "900", "abc"};
        String[] anomalies = {"", "RAS", "INHABITE", "COMPTEUR BLOQUE"}, annots = {"", "LOCAL INHABITE", "AUTRE"};
        for (String o : olds) for (String i : idxs) for (String a : anomalies) for (String n : annots)
            for (int mode = 0; mode < 3; mode++) for (int flags = 0; flags < 16; flags++) {
                AutoRules.Settings s = real();
                s.photoMode = mode;
                s.live = (flags & 1) != 0;
                s.force = (flags & 2) != 0;
                if ((flags & 4) != 0) s.ceiling = 0;
                Meters.Row r = row(o, i, a, n);
                AutoRules.normalize(r);
                AutoRules.Decision d = AutoRules.decide(r, s, range((flags & 8) != 0));
                String what = o + "|" + i + "|" + a + "|" + n + "|" + mode + "|" + flags;
                assertNotNull(what, d.kind);
                if (d.kind == AutoRules.Kind.SKIP) {
                    assertTrue(what, d.mark >= 0);
                    assertFalse(what, d.note.isEmpty());
                    assertTrue(what, d.mark != Meters.SENT);
                }
                if (AutoRules.hasAnomaly(r)) {
                    assertTrue(what, d.kind != AutoRules.Kind.INDEX && d.kind != AutoRules.Kind.ANNOTATION);
                    if (s.live && mode == 0) assertEquals(what, AutoRules.Kind.ANOMALY, d.kind);
                }
            }
    }

    @Test
    public void onlySentInactiveOrNotSuspectRowsAreExcluded() {
        Meters.Row r = row("100", "112", "", "");
        assertNull(AutoRules.excluded(r, true, false));
        assertNotNull(AutoRules.excluded(r, false, false));
        assertNotNull(AutoRules.excluded(r, true, true));
        for (int st : new int[]{Meters.NEW, Meters.NODATA, Meters.SUSPECT, Meters.PHOTO, Meters.ERROR, Meters.UNKNOWN}) {
            r.status = st;
            assertNull("statut " + st, AutoRules.excluded(r, true, false));
        }
        r.status = Meters.SENT;
        assertNotNull(AutoRules.excluded(r, true, false));
    }

    @Test
    public void ceilingStopsOnTheMeterAndOutOfRangeIsReported() {
        AutoRules.Decision d = run(row("100", "900", "", ""), real());
        assertEquals(AutoRules.Kind.STOP, d.kind);
        assertEquals(Meters.SUSPECT, d.mark);
        d = AutoRules.decide(row("100", "130", "", ""), real(), range(true));
        assertEquals(AutoRules.Kind.INDEX, d.kind);
        assertFalse(d.review.isEmpty());
    }

    /**
     * Garde-fou de structure: un nouveau passage au compteur suivant ajoute dans ScanService fait echouer la
     * construction. La regle doit aller dans AutoRules, avec son test.
     */
    @Test
    public void noNewScatteredSkipInScanService() throws Exception {
        String src = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/smartkeyboard/releve/ScanService.java")), "UTF-8");
        assertEquals(6, src.split("aSwipe\\(\\);", -1).length - 1);
    }
}
