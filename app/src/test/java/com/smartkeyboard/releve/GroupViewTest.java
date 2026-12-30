package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class GroupViewTest {
    @Test public void offByDefaultChangesNothing() {
        assertFalse(AutoPlan.hideKeyboardInGroup(0, true, false));
        assertFalse(AutoPlan.cardsInGroup(0, true));
    }
    @Test public void hiddenOnlyDuringBatch() {
        assertTrue(AutoPlan.hideKeyboardInGroup(1, true, false));
        assertTrue(AutoPlan.hideKeyboardInGroup(2, true, false));
        assertFalse(AutoPlan.hideKeyboardInGroup(1, false, false));
    }
    @Test public void keyboardComesBackWhenTypingFails() {
        assertFalse(AutoPlan.hideKeyboardInGroup(1, true, true));
    }
    @Test public void cardsOnlyInModeOneAndBatch() {
        assertTrue(AutoPlan.cardsInGroup(1, true));
        assertFalse(AutoPlan.cardsInGroup(2, true));
        assertFalse(AutoPlan.cardsInGroup(1, false));
    }
}
