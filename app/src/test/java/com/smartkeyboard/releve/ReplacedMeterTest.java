package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Before;
import org.junit.Test;

/** Compteur remplace sur le terrain: meme contrat, nouveau numero. */
public class ReplacedMeterTest {
    private static Meters.Row row(String meter, String contract) {
        Meters.Row r = new Meters.Row();
        r.compteur = meter;
        r.key = Meters.key(meter);
        r.contrat = contract;
        Meters.ROWS.add(r);
        return r;
    }

    @Before
    public void clear() {
        Meters.ROWS.clear();
    }

    @Test
    public void uniqueContractFindsTheRow() {
        row("A1", "123456");
        Meters.Row b = row("B2", "777888");
        assertSame(b, Meters.findByContract("777 888"));
        assertSame(b, Meters.findByContract("0777888"));
    }

    @Test
    public void twoRowsWithTheSameContractAreNeverGuessed() {
        row("A1", "123456");
        row("A2", "123456");
        assertNull(Meters.findByContract("123456"));
    }

    @Test
    public void shortOrEmptyContractMatchesNothing() {
        row("A1", "12");
        assertNull(Meters.findByContract("12"));
        assertNull(Meters.findByContract(""));
        assertNull(Meters.findByContract(null));
        assertEquals(1, Meters.ROWS.size());
    }
}
