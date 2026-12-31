package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class FollowFieldCasesTest {
    @Test public void noBlindNearSwipes() {
        assertFalse(AutoPlan.useNearSwipes());
    }
    @Test public void detourKeepsPosition() {
        assertEquals("A", AutoPlan.followBase(true, "A", "B"));
    }
    @Test public void normalEntryFollowsEntered() {
        assertEquals("B", AutoPlan.followBase(false, "A", "B"));
        assertEquals("B", AutoPlan.followBase(true, null, "B"));
    }
}
