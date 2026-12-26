package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

public class MergeRv2Test {
    private static Meters.Row row(String meter, String old) throws Exception {
        Meters.Row r = new Meters.Row();
        r.compteur = meter;
        r.key = Meters.key(meter);
        r.oldIdx = old;
        Meters.ROWS.add(r);
        java.lang.reflect.Field f = Meters.class.getDeclaredField("MAP");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Meters.Row> m = (java.util.Map<String, Meters.Row>) f.get(null);
        m.put(r.key, r);
        return r;
    }

    @Before
    public void clear() throws Exception {
        Meters.ROWS.clear();
        java.lang.reflect.Field f = Meters.class.getDeclaredField("MAP");
        f.setAccessible(true);
        ((java.util.Map<?, ?>) f.get(null)).clear();
    }

    private static JSONObject item(String meter, String cur, String prevMeter) throws Exception {
        return new JSONObject().put("meter", meter).put("current", cur).put("prev", "100")
                .put("name", "X").put("address", "Rue").put("tour", "T01").put("prevMeter", prevMeter);
    }

    @Test
    public void addsMissingMeterRightAfterItsPredecessor() throws Exception {
        row("A1", "10");
        row("A3", "30");
        int[] c = Meters.mergeRv2(new JSONArray().put(item("A2", "55", "A1")));
        assertEquals(1, c[0]);
        assertEquals("A1", Meters.ROWS.get(0).compteur);
        assertEquals("A2", Meters.ROWS.get(1).compteur);
        assertEquals("A3", Meters.ROWS.get(2).compteur);
        assertEquals("55", Meters.ROWS.get(1).newIdx);
    }

    @Test
    public void fillsEmptyIndexAndCorrectsSentRows() throws Exception {
        Meters.Row a = row("B1", "10");
        Meters.Row s = row("B2", "20");
        s.status = Meters.SENT;
        s.newIdx = "25";
        Meters.mergeRv2(new JSONArray().put(item("B1", "15", "")).put(item("B2", "99", "")));
        assertEquals("15", a.newIdx);
        assertEquals("99", s.newIdx);
        assertEquals(Meters.NEW, s.status);
    }

    @Test
    public void differentIndexIsCorrectedFromRv2() throws Exception {
        Meters.Row a = row("C1", "100");
        a.newIdx = "12";
        int[] c = Meters.mergeRv2(new JSONArray().put(item("C1", "13", "")));
        assertEquals(1, c[2]);
        assertEquals("13", a.newIdx);
        assertTrue(a.note.contains("corrige d'apres RV2 (avant: 12)"));
    }

    @Test
    public void secondMergeOfSameDataChangesNothing() throws Exception {
        row("D1", "10");
        JSONArray arr = new JSONArray().put(item("D1", "14", "")).put(item("D2", "7", "D1"));
        Meters.mergeRv2(arr);
        int[] again = Meters.mergeRv2(arr);
        assertEquals(0, again[0]);
        assertEquals(0, again[1]);
        assertEquals(2, Meters.ROWS.size());
    }

    @Test
    public void cycleStartsFromCutDay() {
        assertEquals("2026-12", Meters.cycleOf("2026-12-18T09:00:00.000Z", 18));
        assertEquals("2026-11", Meters.cycleOf("2026-12-05T09:00:00.000Z", 18));
        assertEquals("2025-12", Meters.cycleOf("2026-01-10T09:00:00.000Z", 18));
        assertEquals("", Meters.cycleOf("", 18));
    }

    @Test
    public void partialMeterMergesIntoRealRowKeepingOrder() throws Exception {
        row("A1", "1");
        Meters.Row real = row("04218776", "50");
        row("B2", "3");
        real.contrat = "123456";
        Meters.Row bare = Meters.addExtra("4218776", Meters.key("4218776"));
        bare.newIdx = "77";
        assertEquals(1, Meters.resolveIncomplete());
        assertEquals("77", real.newIdx);
        assertEquals(3, Meters.ROWS.size());
        assertEquals(real, Meters.ROWS.get(1));
    }

    @Test
    public void ambiguousPartialIsNeverMerged() throws Exception {
        row("11114218", "1");
        row("22224218", "2");
        Meters.Row bare = Meters.addExtra("4218", Meters.key("4218"));
        bare.newIdx = "5";
        assertEquals(0, Meters.resolveIncomplete());
        assertEquals(3, Meters.ROWS.size());
    }
}
