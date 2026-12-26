package com.smartkeyboard.releve;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/** L'automatique saute les lignes "envoye": l'import ne doit jamais en creer pour un releve non envoye. */
public class ImportStatusTest {
    @Before
    public void clear() {
        Meters.resetTable();
    }

    private static void importRows(String[] head, String[]... lines) throws Exception {
        List<String[]> rows = new ArrayList<>();
        rows.add(head);
        Collections.addAll(rows, lines);
        Meters.importSheets(Collections.singletonList(rows));
    }

    @Test
    public void importedIndexesStayToBeProcessed() throws Exception {
        String[] head = {"N Compteur", "Ancien index", "Nouvel index", "Anomalie", "Annotation"};
        importRows(head,
                new String[]{"1001", "100", "100", "", "LOCAL INHABITE"},
                new String[]{"1002", "100", "100", "", "LOCAL INHABITE"},
                new String[]{"1005", "100", "112", "", ""},
                new String[]{"1008", "100", "105", "COMPTEUR INACCESSIBLE", ""});
        assertEquals(4, Meters.ROWS.size());
        for (Meters.Row r : Meters.ROWS) assertEquals(r.compteur, Meters.NEW, r.status);
    }

    @Test
    public void statusColumnStillSaysSent() throws Exception {
        importRows(new String[]{"N Compteur", "Ancien index", "Nouvel index", "Statut"},
                new String[]{"2001", "10", "15", "Envoy\u00E9"});
        assertEquals(Meters.SENT, Meters.ROWS.get(0).status);
    }

    @Test
    public void rowsAlreadyMarkedByImportAreRepairedOnLoadOnly() throws Exception {
        String note = "relev\u00E9 d\u00E9j\u00E0 pr\u00E9sent dans le fichier import\u00E9";
        File f = File.createTempFile("table", ".tsv");
        String body = "#H\t\n"
                + "3001\t\t\t100\t100\t\tLOCAL INHABITE\t2\t" + note + "\t0\t\t\t\t\t\t\t?\n"
                + "3002\t\t\t100\t112\t\t\t2\tsaisi: 112\t0\t\t\t\t\t\t\t?\n"
                + "3003\t\t\t100\t112\t\t\t2\tmarque a la main\t0\t\t\t\t\t\t\t?\n";
        Files.write(f.toPath(), body.getBytes("UTF-8"));
        Meters.load(f);
        assertEquals(Meters.NEW, Meters.ROWS.get(0).status);
        assertEquals("100", Meters.ROWS.get(0).newIdx);
        assertEquals(Meters.SENT, Meters.ROWS.get(1).status);
        assertEquals(Meters.SENT, Meters.ROWS.get(2).status);
    }

    @Test
    public void consecutiveInhabitedMetersWithSameIndexAreAllSentWithTheirOldIndex() throws Exception {
        importRows(new String[]{"N Compteur", "Ancien index", "Nouvel index", "Anomalie", "Annotation"},
                new String[]{"4001", "100", "", "", "LOCAL INHABITE"},
                new String[]{"4002", "100", "", "", "LOCAL INHABITE"},
                new String[]{"4003", "100", "100", "", "LOCAL INHABITE"},
                new String[]{"4004", "100", "", "", "03-LOCAL INHABITIE"},
                new String[]{"4005", "100", "", "", "LOCAL INABITE"});
        assertEquals(5, Meters.ROWS.size());
        for (Meters.Row r : Meters.ROWS) {
            assertEquals(r.compteur, Meters.NEW, r.status);
            assertEquals(r.compteur, "100", Meters.indexToSend(r));
        }
    }

    @Test
    public void okRowSendsItsIndexAndRowWithoutReadingSendsNothing() throws Exception {
        importRows(new String[]{"N Compteur", "Ancien index", "Nouvel index", "Anomalie", "Annotation"},
                new String[]{"5001", "100", "112", "RAS", ""},
                new String[]{"5002", "100", "", "", ""});
        assertEquals("112", Meters.indexToSend(Meters.ROWS.get(0)));
        assertEquals("", Meters.indexToSend(Meters.ROWS.get(1)));
    }

    @Test
    public void anomalyRowStaysAnAnomalyToProcess() throws Exception {
        importRows(new String[]{"N Compteur", "Ancien index", "Nouvel index", "Anomalie"},
                new String[]{"6001", "100", "105", "COMPTEUR BLOQUE"});
        Meters.Row r = Meters.ROWS.get(0);
        assertEquals(Meters.NEW, r.status);
        assertFalse(Meters.noAnomaly(r.anomaly));
        assertFalse(Meters.isInhabiteCode(r.anomaly));
    }

    @Test
    public void wronglySentRowWithAppendedNoteIsRepairedButRealSendIsKept() {
        Meters.Row r = new Meters.Row();
        r.status = Meters.SENT;
        r.note = Meters.IMPORT_ONLY_NOTE + " | ancien index corrige d'apres RV2 (avant: 90)";
        Meters.repairImportOnlySent(r);
        assertEquals(Meters.NEW, r.status);
        assertEquals("ancien index corrige d'apres RV2 (avant: 90)", r.note);

        r.status = Meters.SENT;
        r.note = "saisi: 112";
        Meters.repairImportOnlySent(r);
        assertEquals(Meters.SENT, r.status);
    }
}
