package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;

import org.junit.Before;
import org.junit.Test;

public class ConsoStatsTest {
    @Before
    public void clear() {
        Meters.resetTable();
        Meters.HEADS = new String[]{"Hist Janvier", "Hist Février", "Hist Mars", "Hist Mai"};
    }

    private static Meters.Row row(String meter, String old, String neu, String... hist) {
        Meters.Row r = Meters.addUnlisted(meter, neu, "");
        r.status = Meters.NEW;
        r.note = "";
        r.oldIdx = old;
        r.cols = hist;
        return r;
    }

    @Test
    public void averageUsesAllPeriodsAndMissingMonths() {
        // 100 -> 110 (1 mois) -> 122 (1 mois) -> 142 (2 mois: avril absent)
        ConsoStats.Result s = ConsoStats.compute(row("111111", "142", "192", "100", "110", "122", "142"), null, null);
        assertEquals(3, s.validPeriods);
        assertEquals(4, s.coveredMonths);
        assertEquals(10.5, s.average, 1e-9);
        assertEquals(50, s.current, 1e-9);
        assertEquals(39.5, s.deviation, 1e-9);
        assertEquals(376.19, s.percent, 0.01);
        assertEquals(ConsoStats.HIGH, s.currentFlag);
    }

    @Test
    public void noInventedAverage() {
        ConsoStats.Result one = ConsoStats.compute(row("222222", "110", "500", "100", "110", "", ""), null, null);
        assertFalse(one.hasAverage);
        assertTrue(Double.isNaN(one.average));
        assertTrue(Double.isNaN(one.percent));
        ConsoStats.Result none = ConsoStats.compute(row("333333", "110", "", "", "", "", ""), null, null);
        assertEquals(0, none.periods.size());
        assertTrue(Double.isNaN(none.current));
    }

    @Test
    public void decreasingIndexExcludedAndNegativeReading() {
        ConsoStats.Result s = ConsoStats.compute(row("444444", "30", "20", "900", "10", "20", "30"), null, null);
        assertEquals(1, s.invalidPeriods);
        assertEquals(2, s.validPeriods);
        assertEquals(ConsoStats.NEGATIVE, s.currentFlag);
    }

    @Test
    public void archivedCyclesAreReadAndNotDuplicated() throws Exception {
        File dir = Files.createTempDirectory("arch").toFile();
        write(dir, "table_2025-11.tsv", "555555\tc\t\t80\t90\n");
        write(dir, "table_2026-04.tsv", "555555\tc\t\t122\t130\n");
        write(dir, "table_2026-05.tsv", "999999\tc\t\t1\t2\n");
        ArrayList<ConsoStats.Arch> a = ConsoStats.readArchive(dir, "555555");
        assertEquals(2, a.size());
        ConsoStats.Result s = ConsoStats.compute(row("555555", "142", "", "100", "110", "122", "142"), null, a);
        assertEquals(2, s.fromArchive);            // 90 (avant), 130 (avril absent du fichier)
        assertEquals(90, s.points.get(0).index, 1e-9);
    }

    private static void write(File dir, String name, String body) throws Exception {
        Files.write(new File(dir, name).toPath(), ("#H\t\n" + body).getBytes("UTF-8"));
    }

    @Test
    public void quickSearchSurvivesRowMove() {
        Meters.Row a = row("100001", "1", "", "");
        Meters.Row b = row("200002", "1", "", "");
        Meters.Row c = row("300003", "1", "", "");
        Meters.Row d = row("400004", "1", "", "");
        assertSame(b, QuickLogic.search(Meters.ROWS, "200002", 10).get(0));
        assertTrue(Meters.insertAfter(b, c));      // meme taille, meme premier et dernier
        assertSame(b, QuickLogic.search(Meters.ROWS, "200002", 10).get(0));
        assertSame(c, QuickLogic.search(Meters.ROWS, "300003", 10).get(0));
        b.contrat = "7777777";                      // modification en place
        assertSame(b, QuickLogic.search(Meters.ROWS, "7777777", 10).get(0));
        assertTrue(Meters.smartMatch(b, "7777777"));
        assertSame(a, QuickLogic.search(Meters.ROWS, "100001", 10).get(0));
        assertSame(d, QuickLogic.search(Meters.ROWS, "400004", 10).get(0));
    }

    @Test
    public void addingAKnownMeterDoesNotDuplicate() {
        Meters.Row a = row("600006", "5", "", "");
        assertSame(a, Meters.addUnlisted("00600006", "", ""));
        assertEquals(1, Meters.ROWS.size());
    }

    @Test
    public void failedLoadKeepsMemoryAndProtectsFile() throws Exception {
        Meters.Row a = row("700007", "5", "", "");
        File unreadable = Files.createTempDirectory("unreadable").toFile(); // un dossier: lecture impossible
        Meters.load(unreadable);
        assertSame(a, Meters.ROWS.get(0));
        assertFalse(Meters.save(unreadable));
    }
}
