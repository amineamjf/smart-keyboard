package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** Glissades d'apres l'ordre de la base quand le chemin n'est pas encore appris. */
public class SwipeTableTest {
    private static List<Meters.Row> table(int n) {
        List<Meters.Row> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Meters.Row r = new Meters.Row();
            r.key = r.compteur = "m" + i;
            r.tournee = "T1";
            rows.add(r);
        }
        return rows;
    }

    private static int steps(List<Meters.Row> t, Map<String, String> next, int from, int to) {
        return SwipePlan.steps(next, t, "m" + from, "m" + to, t.get(from), t.get(to));
    }

    @Test
    public void nearInTheTableIsSwipedExactly() {
        List<Meters.Row> t = table(40);
        assertEquals(3, steps(t, new HashMap<>(), 5, 8));
        assertEquals(6, steps(t, new HashMap<>(), 5, 11));
        assertEquals(-4, steps(t, new HashMap<>(), 9, 5));
    }

    @Test
    public void farOrOtherTourIsSearchedWithoutBlindSwipes() {
        List<Meters.Row> t = table(40);
        assertEquals(0, steps(t, new HashMap<>(), 0, 30));
        t.get(3).tournee = "T2";
        assertEquals(0, steps(t, new HashMap<>(), 0, 3));
    }

    @Test
    public void sentMetersDoNotMakeTheTargetFar() {
        List<Meters.Row> t = table(40);
        for (int i = 1; i < 9; i++) t.get(i).status = Meters.SENT;
        assertEquals(13, steps(t, new HashMap<>(), 0, 13));
    }

    @Test
    public void learnedPathComesFirst() {
        List<Meters.Row> t = table(40);
        Map<String, String> next = new HashMap<>();
        next.put("m0", "m30");
        assertEquals(1, steps(t, next, 0, 30));
    }
}
