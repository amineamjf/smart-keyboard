package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class FollowSearchLimitTest {
    @Test public void followSearchStopsAfterTenSeconds() {
        assertFalse(AutoPlan.followSearchExpired(true, 9000));
        assertTrue(AutoPlan.followSearchExpired(true, 10001));
    }
    @Test public void aSearchAskedByTheUserIsNeverCut() {
        assertFalse(AutoPlan.followSearchExpired(false, 60000));
    }
}
