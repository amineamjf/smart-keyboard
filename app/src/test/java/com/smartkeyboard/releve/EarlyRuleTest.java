package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EarlyRuleTest {
    @Test
    public void belowMinimumIsEarly() {
        assertTrue(EarlyRule.isEarly(25, 28));
        assertTrue(EarlyRule.isEarly(27, 28));
        assertTrue(EarlyRule.isEarly(0, 28));
    }

    @Test
    public void minimumAndAboveAreRead() {
        assertFalse(EarlyRule.isEarly(28, 28));
        assertFalse(EarlyRule.isEarly(30, 28));
        assertFalse(EarlyRule.isEarly(31, 28));
        assertFalse(EarlyRule.isEarly(33, 28));
        assertFalse(EarlyRule.isEarly(35, 28));
        assertFalse(EarlyRule.isEarly(120, 28));
    }

    @Test
    public void unknownDaysNeverSkips() {
        assertFalse(EarlyRule.isEarly(-1, 28));
    }

    @Test
    public void lateStartsAfter31() {
        assertFalse(EarlyRule.isLate(31));
        assertTrue(EarlyRule.isLate(32));
        assertTrue(EarlyRule.isLate(33));
        assertFalse(EarlyRule.isLate(-1));
    }

    @Test
    public void readyDateAndReason() {
        long dec25 = java.time.LocalDate.of(2026, 12, 25).atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant().toEpochMilli() + 12L * 3600L * 1000L;
        assertEquals("28/12", EarlyRule.readyOn(25, 28, dec25));
        assertEquals("25/12", EarlyRule.readyOn(28, 28, dec25));
        assertEquals("TROP TOT: 25 j (minimum 28), pret le 28/12", EarlyRule.reason(25, 28, dec25));
    }
}
