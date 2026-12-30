package com.smartkeyboard.releve;

import static org.junit.Assert.*;
import org.junit.Test;

public class FastOkByHandTest {
    @Test public void firstOkByHandIsAnImmediateClick() {
        assertEquals(AutoPlan.Ok.CLICK, AutoPlan.okActionByHand(false, 0));
        assertEquals(AutoPlan.Ok.TAP, AutoPlan.okActionByHand(false, 1));
        assertEquals(AutoPlan.Ok.CLICK, AutoPlan.okActionByHand(false, 2));
    }
    @Test public void keyboardIsStillClosedFirst() {
        assertEquals(AutoPlan.Ok.HIDE_KEYBOARD, AutoPlan.okActionByHand(true, 0));
        assertEquals(AutoPlan.Ok.HIDE_KEYBOARD, AutoPlan.okActionByHand(true, 1));
        assertEquals(AutoPlan.Ok.CLICK, AutoPlan.okActionByHand(true, 2));
    }
    @Test public void batchOkActionIsUntouched() {
        assertEquals(AutoPlan.Ok.TAP, AutoPlan.okAction(false, 0));
    }
    @Test public void quickerRetryByHand() {
        assertEquals(120, AutoPlan.okRetryByHandMs(1));
        assertEquals(500, AutoPlan.okRetryByHandMs(4));
    }
}
