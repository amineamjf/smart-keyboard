package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** Reprise d'apres le journal: deja cloture non recherche, contrat retrouve sans jamais deviner. */
public class LogResumeTest {
    private static Meters.Row row(List<Meters.Row> rows, String key, String contract, String idx) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = key;
        r.contrat = contract;
        r.newIdx = idx;
        rows.add(r);
        return r;
    }

    private static void closed(Map<String, Meters.Closed> m, String contract, String idx, String date) {
        Meters.Closed c = new Meters.Closed();
        c.key = contract;
        c.idx = idx;
        c.date = date;
        m.put(contract, c);
    }

    private static LogResume.Witness seen(String key, String idx, String time) {
        return new LogResume.Witness(key, idx, time);
    }

    @Test
    public void closedThisMonthIsMarkedSentAndTheLatestIsTheResumePoint() {
        List<Meters.Row> rows = new ArrayList<>();
        Meters.Row a = row(rows, "A", "1272508", "192");
        Meters.Row b = row(rows, "B", "1272509", "50");
        Meters.Row c = row(rows, "C", "1272510", "70");
        Map<String, Meters.Closed> m = new HashMap<>();
        closed(m, "1272508", "192", "2026-12-28 03:25:07");
        closed(m, "1272509", "55", "2026-12-28 03:20:00");
        assertEquals(2, LogResume.markClosed(rows, m, "2026-12").size());
        assertEquals(Meters.SENT, a.status);
        assertEquals("50", b.newIdx);
        assertEquals(true, b.note.contains("a verifier"));
        assertEquals(Meters.NEW, c.status);
        assertSame(a, LogResume.lastRead(rows, m, "2026-12"));
    }

    @Test
    public void anotherMonthMarksNothing() {
        List<Meters.Row> rows = new ArrayList<>();
        row(rows, "A", "1", "5");
        Map<String, Meters.Closed> m = new HashMap<>();
        closed(m, "1", "5", "2026-10-02 10:00:00");
        assertEquals(0, LogResume.markClosed(rows, m, "2026-12").size());
        assertNull(LogResume.lastRead(rows, m, "2026-12"));
    }

    @Test
    public void contractComesFromTheSameIndexAtTheSameMoment() {
        List<Meters.Row> rows = new ArrayList<>();
        Meters.Row a = row(rows, "A", "", "192");
        Map<String, Meters.Closed> m = new HashMap<>();
        closed(m, "1272508", "192", "2026-12-28 03:25:07");
        LogResume.link(rows, m, Arrays.asList(seen("A", "192", "2026-12-28 03:25:12")));
        assertEquals("1272508", a.contrat);
    }

    @Test
    public void anyDoubtLeavesTheContractEmpty() {
        List<Meters.Row> rows = new ArrayList<>();
        Meters.Row a = row(rows, "A", "", "192");
        Map<String, Meters.Closed> m = new HashMap<>();
        closed(m, "1", "192", "2026-12-28 03:25:07");
        closed(m, "2", "192", "2026-12-28 03:25:09");
        LogResume.link(rows, m, Arrays.asList(seen("A", "192", "2026-12-28 03:25:12")));
        assertEquals("", a.contrat);
        m.remove("2");
        LogResume.link(rows, m, Arrays.asList(seen("A", "193", "2026-12-28 03:25:12")));
        LogResume.link(rows, m, Arrays.asList(seen("A", "192", "2026-12-28 04:00:00")));
        row(rows, "B", "", "192");
        LogResume.link(rows, m, Arrays.asList(seen("A", "192", "2026-12-28 03:25:12"),
                seen("B", "192", "2026-12-28 03:25:20")));
        assertEquals("", a.contrat);
    }
}
