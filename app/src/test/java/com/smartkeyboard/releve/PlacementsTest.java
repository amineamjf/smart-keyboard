package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

public class PlacementsTest {
    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Meters.Row> map() throws Exception {
        java.lang.reflect.Field f = Meters.class.getDeclaredField("MAP");
        f.setAccessible(true);
        return (java.util.Map<String, Meters.Row>) f.get(null);
    }

    private static Meters.Row row(String meter) throws Exception {
        Meters.Row r = new Meters.Row();
        r.compteur = meter;
        r.key = Meters.key(meter);
        Meters.ROWS.add(r);
        map().put(r.key, r);
        return r;
    }

    private static String order() {
        StringBuilder sb = new StringBuilder();
        for (Meters.Row r : Meters.ROWS) sb.append(r.key).append(',');
        return sb.toString();
    }

    @Before
    public void clear() throws Exception {
        Meters.ROWS.clear();
        map().clear();
    }

    @Test
    public void missingMeterIsRecreatedAfterItsPredecessor() throws Exception {
        row("A1");
        row("A2");
        row("A3");
        List<String[]> recs = new ArrayList<>();
        recs.add(new String[]{"X9", "A2", "X9", "Client X", "Rue 1", "T1", "C9"});
        assertEquals(1, Placements.apply(recs));
        assertEquals("A1,A2,X9,A3,", order());
        Meters.Row x = Meters.find("X9");
        assertEquals(Meters.NEW, x.status);
        assertEquals("Client X", x.client);
        assertTrue(!x.extra);
    }

    @Test
    public void existingMeterIsMovedAndSecondApplyDoesNothing() throws Exception {
        row("A1");
        row("A2");
        row("A3");
        row("A4");
        List<String[]> recs = new ArrayList<>();
        recs.add(new String[]{"A4", "A1", "A4", "", "", "", ""});
        assertEquals(1, Placements.apply(recs));
        assertEquals("A1,A4,A2,A3,", order());
        assertEquals(0, Placements.apply(recs));
        assertEquals("A1,A4,A2,A3,", order());
    }

    @Test
    public void unknownPredecessorChangesNothing() throws Exception {
        row("A1");
        List<String[]> recs = new ArrayList<>();
        recs.add(new String[]{"X9", "ZZZ", "X9", "", "", "", ""});
        assertEquals(0, Placements.apply(recs));
        assertEquals("A1,", order());
    }

    @Test
    public void fileRoundTripAndRemove() throws Exception {
        File f = File.createTempFile("plc", ".tsv");
        Meters.Row r = row("B5");
        r.client = "Nom\tAvec tab";
        Placements.put(f, r, "A1");
        List<String[]> l = Placements.load(f);
        assertEquals(1, l.size());
        assertEquals("B5", l.get(0)[0]);
        assertEquals("A1", l.get(0)[1]);
        assertEquals("Nom Avec tab", l.get(0)[3]);
        Placements.put(f, r, "A2");   // mise a jour, pas de doublon
        assertEquals(1, Placements.load(f).size());
        assertEquals("A2", Placements.load(f).get(0)[1]);
        Placements.remove(f, "B5");
        assertEquals(0, Placements.load(f).size());
        f.delete();
    }
}
