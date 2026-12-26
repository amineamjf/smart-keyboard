package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class InhabiteCodeTest {
    @Test
    public void rv2CodesAreInhabite() {
        assertTrue(Meters.isInhabiteCode("INHABITE"));
        assertTrue(Meters.isInhabiteCode("03-LOCAL INHABITE"));
        assertTrue(Meters.isInhabiteCode("Local inhabité"));
        assertTrue(Meters.isInhabiteCode("03_LOCAL INHABITIE"));
    }

    @Test
    public void realAnomaliesAreNot() {
        assertFalse(Meters.isInhabiteCode("BLOQUE"));
        assertFalse(Meters.isInhabiteCode("12-COMPTEUR BLOQUE"));
        assertFalse(Meters.isInhabiteCode(""));
        assertFalse(Meters.isInhabiteCode(null));
        assertFalse(Meters.isInhabiteCode("RAS"));
    }
}
