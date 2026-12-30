package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class StaleGotoTest {
    @Test public void abandonedOnlyWhenAwayLongAndNothingElseRuns() {
        assertTrue(AutoPlan.staleFollowGoto(true, false, 8001));
        assertFalse(AutoPlan.staleFollowGoto(true, false, 5000));
        assertFalse(AutoPlan.staleFollowGoto(true, true, 20000));
        assertFalse(AutoPlan.staleFollowGoto(false, false, 20000));
    }
}
