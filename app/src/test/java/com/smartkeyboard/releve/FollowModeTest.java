package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class FollowModeTest {
    @Test public void defaultIsTheCurrentBehaviour() {
        assertTrue(AutoPlan.followAfterEveryEntry(0));
        assertTrue(AutoPlan.nearSwipes(0));
        assertTrue(AutoPlan.followAtAll(0));
    }
    @Test public void modeOneIsLikeEndOfNovember() {
        assertFalse(AutoPlan.followAfterEveryEntry(1));
        assertFalse(AutoPlan.nearSwipes(1));
        assertTrue(AutoPlan.followAtAll(1));
    }
    @Test public void modeTwoMovesNothing() {
        assertFalse(AutoPlan.followAfterEveryEntry(2));
        assertFalse(AutoPlan.nearSwipes(2));
        assertFalse(AutoPlan.followAtAll(2));
    }
}
