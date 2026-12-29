package com.smartkeyboard.releve;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Le clavier reste ferme pendant un envoi a la main, et revient toujours ensuite. */
public class HoldKeyboardTest {
    @Test
    public void hiddenOnlyWhileSendingByHand() {
        assertTrue(AutoPlan.holdKeyboard(true, false, false, 100));
        assertFalse(AutoPlan.holdKeyboard(false, false, false, 100));
        assertFalse(AutoPlan.holdKeyboard(true, true, false, 100));
    }

    @Test
    public void neverStuckHidden() {
        assertFalse(AutoPlan.holdKeyboard(true, false, false, 15000));
        assertFalse(AutoPlan.holdKeyboard(true, false, true, 100));
    }
}
