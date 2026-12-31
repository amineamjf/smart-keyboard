package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class NoHistoryOutTest {
    @Test public void minimumAppliesWithoutHistory() {
        assertTrue(AutoPlan.noHistoryOut(true, false, 12, 12));
        assertTrue(AutoPlan.noHistoryOut(true, false, 40, 12));
        assertFalse(AutoPlan.noHistoryOut(true, false, 11, 12));
    }
    @Test public void withHistoryTheMeterOwnLimitDecides() {
        assertFalse(AutoPlan.noHistoryOut(true, true, 40, 12));
    }
    @Test public void offWhenSmartAlertsAreOff() {
        assertFalse(AutoPlan.noHistoryOut(false, false, 40, 12));
    }
}
