package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;

import org.junit.Test;

/** Jamais un index sur un autre compteur, jamais l'envoi d'une valeur que personne n'a validee. */
public class WrongIndexTest {
    private static Meters.Row row(String idx, String note) {
        Meters.Row r = new Meters.Row();
        r.key = r.compteur = "A1";
        r.annotation = r.anomaly = "";
        r.oldIdx = "100";
        r.newIdx = idx;
        r.note = note;
        return r;
    }

    @Test
    public void anotherMeterOnScreenIsDetected() {
        assertTrue(AutoPlan.otherMeter("compteur : A1", "compteur : A2"));
        assertFalse(AutoPlan.otherMeter("compteur : A1", "compteur : A1"));
        assertFalse(AutoPlan.otherMeter("compteur : A1", ""));
        assertFalse(AutoPlan.otherMeter("", "compteur : A2"));
    }

    @Test
    public void aValueNeverValidatedIsKeptButNeverSentByAPass() {
        Meters.Row r = row("12", "saisi: 12 (a confirmer)");
        assertFalse(AutoPlan.needsWork(r, true, false));
        assertNull(AutoPlan.next(Arrays.asList(r), null, new HashSet<>(), false, x -> true));
        assertNotNull(AutoRules.excluded(r, true, false, false));
        assertNull(AutoRules.excluded(r, true, false, true));   // action de l'utilisateur sur ce compteur
        assertEquals("12", r.newIdx);
    }

    @Test
    public void aValueReplacedOrValidatedIsNotHeld() {
        assertFalse(AutoRules.unconfirmed(row("125", "saisi: 12 (a confirmer)")));   // remplacee depuis (RV2, Excel)
        assertFalse(AutoRules.unconfirmed(row("12", "saisi: 12 (envoi en cours)")));
        assertFalse(AutoRules.unconfirmed(row("12", "")));
        assertTrue(AutoPlan.needsWork(row("12", "index 12 non confirme: STOP"), true, false));
    }

    @Test
    public void aRowMatchedByNameOnlyIsNotSentAndKeepsItsData() {
        Meters.Row r = row("12", "");
        assertNull(AutoRules.nameOnly(r, "B7", false, false));
        assertNull(AutoRules.nameOnly(r, "B7", true, true));
        assertNotNull(AutoRules.nameOnly(r, "B7", true, false));
        assertTrue(r.note.contains("B7"));
        assertEquals("12", r.newIdx);
        assertTrue(AutoPlan.needsWork(r, true, false));
    }

    @Test
    public void aValueFromAnotherNumbersScreenIsHeld() {
        Meters.Row r = row("12", "index 12 non confirme: STOP | " + AutoRules.OTHER_SCREEN + " (B7)");
        r.status = Meters.ERROR;
        assertFalse(AutoPlan.needsWork(r, true, false));
        assertNotNull(AutoRules.excluded(r, true, false, false));
    }

    @Test
    public void theMaybeSentTraceSurvivesRetyping() {
        Meters.Row r = row("12", "x | " + AutoRules.MAYBE_SENT);
        r.note = AutoRules.keepMaybeSent(r, "saisi: 13 (a confirmer)");
        assertTrue(AutoRules.maybeSent(r));
    }
}
