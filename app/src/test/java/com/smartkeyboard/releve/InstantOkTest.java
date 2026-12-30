package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class InstantOkTest {
    @Test public void offChangesNothing() {
        assertFalse(AutoPlan.instantOk(false, "12345", "12360", false));
    }
    @Test public void completeAndNormalIsSentAtOnce() {
        assertTrue(AutoPlan.instantOk(true, "12345", "12360", false));
    }
    @Test public void incompleteWaits() {
        assertFalse(AutoPlan.instantOk(true, "12345", "1236", false));
        assertFalse(AutoPlan.instantOk(true, "99990", "10000", false));
    }
    @Test public void equalLowOrAbnormalKeepsTheWaitAndChecks() {
        assertFalse(AutoPlan.instantOk(true, "12345", "12345", false));
        assertFalse(AutoPlan.instantOk(true, "12345", "12300", false));
        assertFalse(AutoPlan.instantOk(true, "12345", "12999", true));
    }
    @Test public void shortOrMissingOldIndexWaits() {
        assertFalse(AutoPlan.instantOk(true, "0", "5", false));
        assertFalse(AutoPlan.instantOk(true, "", "123", false));
        assertFalse(AutoPlan.instantOk(true, null, "123", false));
    }
}
