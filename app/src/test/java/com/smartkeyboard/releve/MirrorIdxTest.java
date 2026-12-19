package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

public class MirrorIdxTest {
    private static Meters.Row row(String meter, String contract, String newIdx) throws Exception {
        Meters.Row r = new Meters.Row();
        r.compteur = meter;
        r.key = Meters.key(meter);
        r.contrat = contract;
        r.newIdx = newIdx;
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

    private static JSONObject item(String meter, String contract, String cur) throws Exception {
        return new JSONObject().put("meter", meter).put("contract", contract).put("current", cur);
    }

    @Test
    public void keyboardBecomesIdenticalToRv2() throws Exception {
        Meters.Row a = row("A1", "", "11");      // RV2 a 15 -> remplace
        Meters.Row b = row("A2", "", "22");      // RV2 sans lecture -> vide
        Meters.Row c = row("A3", "C3", "");      // trouve par contrat, RV2 a 33
        Meters.Row d = row("ZZ", "", "99");      // absent de RV2 -> vide
        Meters.Row e = row("A5", "", "55");      // identique -> inchange
        e.status = Meters.SENT;
        a.status = Meters.SENT;
        JSONArray rv2 = new JSONArray().put(item("A1", "", "15")).put(item("A2", "", ""))
                .put(item("OTHER", "C3", "33")).put(item("A5", "", "55"));
        int[] r = Meters.mirrorIdx(rv2);
        assertEquals("15", a.newIdx);
        assertEquals(Meters.NEW, a.status);
        assertEquals("", b.newIdx);
        assertEquals("33", c.newIdx);
        assertEquals("", d.newIdx);
        assertEquals("55", e.newIdx);
        assertEquals(Meters.SENT, e.status);
        assertEquals(2, r[0]);
        assertEquals(2, r[1]);
    }
}
