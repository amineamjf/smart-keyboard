package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** STOP: deux touchers rapproches seulement. */
public class StopButtonTest {
    @Test
    public void onlyTwoCloseTapsStop() {
        assertFalse(AutoPlan.doubleTap(0, 100));
        assertTrue(AutoPlan.doubleTap(1000, 1300));
        assertFalse(AutoPlan.doubleTap(1000, 2000));
    }
}
