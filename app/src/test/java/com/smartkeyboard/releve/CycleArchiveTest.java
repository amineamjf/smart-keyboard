package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CycleArchiveTest {
    @Test
    public void nextCycleMovesOneMonth() {
        assertEquals("2026-12", CycleArchive.next("2026-11"));
        assertEquals("2027-01", CycleArchive.next("2026-12"));
        assertEquals("2026-03", CycleArchive.next("2026-02"));
    }

    @Test
    public void nextCycleRejectsBadFormat() {
        assertEquals("", CycleArchive.next(""));
        assertEquals("", CycleArchive.next(null));
        assertEquals("", CycleArchive.next("2026/12"));
        assertEquals("", CycleArchive.next("2026-13"));
        assertEquals("", CycleArchive.next("20x6-12"));
    }

    @Test
    public void localDateIsConvertedWithoutTimeZoneShift() {
        assertEquals("2026-12-18", CycleArchive.isoOfLocal("18/12/2026 00:30"));
        assertEquals("", CycleArchive.isoOfLocal("?"));
        assertEquals("", CycleArchive.isoOfLocal(""));
        assertEquals("", CycleArchive.isoOfLocal(null));
        assertEquals("", CycleArchive.isoOfLocal("1x/12/2026 10:00"));
    }

    @Test
    public void cutDayDecidesTheCycle() {
        assertEquals("2026-12", Meters.cycleOf(CycleArchive.isoOfLocal("18/12/2026 08:00"), CycleArchive.CUT));
        assertEquals("2026-11", Meters.cycleOf(CycleArchive.isoOfLocal("17/12/2026 23:59"), CycleArchive.CUT));
        assertEquals("2025-12", Meters.cycleOf(CycleArchive.isoOfLocal("05/01/2026 10:00"), CycleArchive.CUT));
    }

    @Test
    public void rv2BehindWhenOlderCycle() {
        assertEquals(true, CycleArchive.rv2Behind("2026-12", "2027-01"));
        assertEquals(false, CycleArchive.rv2Behind("2027-01", "2027-01"));
        assertEquals(false, CycleArchive.rv2Behind("2027-02", "2027-01"));
        assertEquals(false, CycleArchive.rv2Behind(null, "2027-01"));
        assertEquals(false, CycleArchive.rv2Behind("2026-12", ""));
    }
}
