package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class AnomalyWaitTest {
    @Test public void batchIsUnchanged() {
        for (long ms : new long[]{300, 500, 600, 700, 800, 900}) assertEquals(ms, AutoPlan.anomalyWaitMs(true, ms));
    }
    @Test public void byHandIsHalvedWithAFloor() {
        assertEquals(450, AutoPlan.anomalyWaitMs(false, 900));
        assertEquals(300, AutoPlan.anomalyWaitMs(false, 600));
        assertEquals(150, AutoPlan.anomalyWaitMs(false, 300));
        assertEquals(120, AutoPlan.anomalyWaitMs(false, 100));
    }
}
