package com.smartkeyboard.releve;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reprise de l'automatique d'apres le journal de l'application d'origine: ce qui y est deja cloture ce mois
 * n'est plus cherche, et le dernier releve cloture donne le point de reprise. Aucune dependance Android.
 */
final class LogResume {
    private LogResume() {
    }

    /** Un releve que Smart Keyboard a vu partir: numero du compteur, index, heure "aaaa-MM-jj HH:mm:ss". */
    static final class Witness {
        final String key, idx, time;

        Witness(String key, String idx, String time) {
            this.key = key;
            this.idx = idx;
            this.time = time;
        }
    }

    /** La cloture est notee par l'application avant que Smart Keyboard voie le succes. */
    static final long BEFORE_MS = 90_000, AFTER_MS = 10_000;

    private static long millis(String t) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        Date d = f.parse(t == null ? "" : t, new ParsePosition(0));
        return d == null ? Long.MIN_VALUE : d.getTime();
    }

    private static String num(String s) {
        return s != null && s.matches("\\d{1,9}") ? String.valueOf(Long.parseLong(s)) : "";
    }

    private static boolean near(Witness w, Meters.Closed c) {
        long a = millis(w.time), b = millis(c.date);
        if (a == Long.MIN_VALUE || b == Long.MIN_VALUE || num(w.idx).isEmpty()) return false;
        return num(w.idx).equals(num(c.idx)) && a - b <= BEFORE_MS && b - a <= AFTER_MS;
    }

    /**
     * Donne le numero de contrat du journal a un compteur qui n'en a pas: meme index, meme moment, et une seule
     * possibilite dans les deux sens. Un contrat existant n'est jamais change. Renvoie les lignes completees.
     */
    static List<Meters.Row> link(List<Meters.Row> rows, Map<String, Meters.Closed> closed, List<Witness> seen) {
        Set<String> used = new java.util.HashSet<>();
        for (Meters.Row r : rows) {
            String c = Meters.contractOf(r).replaceAll("\\D", "");
            if (!c.isEmpty()) used.add(LogParse.keyOf(c));
        }
        List<Meters.Row> out = new ArrayList<>();
        for (Witness w : seen) {
            Meters.Row row = null;
            for (Meters.Row r : rows) {
                if (!r.extra && r.key.equals(w.key)) row = r;
            }
            if (row == null || !Meters.contractOf(row).isEmpty()) continue;
            Meters.Closed only = null;
            int n = 0;
            for (Meters.Closed c : closed.values()) {
                if (c.meter.isEmpty() && !used.contains(c.key) && near(w, c)) {
                    only = c;
                    n++;
                }
            }
            if (n != 1) continue;
            boolean shared = false;
            for (Witness o : seen) {
                if (!o.key.equals(w.key) && near(o, only)) shared = true;
            }
            if (shared) continue;
            row.contrat = only.key;
            used.add(only.key);
            out.add(row);
        }
        return out;
    }

    /**
     * Compteurs encore "a faire" mais deja clotures ce mois dans l'application: marques envoyes, avec la trace.
     * L'index du tableau n'est jamais modifie.
     */
    static List<Meters.Row> markClosed(List<Meters.Row> rows, Map<String, Meters.Closed> closed, String cycle) {
        List<Meters.Row> out = new ArrayList<>();
        Set<String> shared = RemainingRule.sharedContracts(rows);
        for (Meters.Row r : rows) {
            // un envoi "peut-etre parti" n'est plus dans la passe, mais le journal doit pouvoir le confirmer
            boolean pending = AutoPlan.needsWork(r, true, false) || AutoRules.maybeSent(r);
            if (r.status == Meters.SENT || !pending || Meters.isOffApp(r)) continue;
            if (r.note != null && r.note.contains("ANNULEE dans l'application")) continue;
            Meters.Closed c = RemainingRule.closureOf(r, closed, shared);
            if (c == null || !cycle.equals(RemainingRule.cycleOfDate(c.date))) continue;
            String mine = num(Meters.indexToSend(r));
            String note = "complete depuis le journal de l'application (" + c.date + "): deja cloture";
            if (!mine.isEmpty() && !mine.equals(num(c.idx))) {
                note += ", index journal " + c.idx + " / tableau " + mine + ": non renvoye, a verifier";
            }
            r.status = Meters.SENT;
            r.note = r.note == null || r.note.isEmpty() ? note : note + " | " + r.note;
            out.add(r);
        }
        return out;
    }

    /** Compteur dont la cloture de ce mois est la plus recente; null si le journal n'en connait aucun. */
    static Meters.Row lastRead(List<Meters.Row> rows, Map<String, Meters.Closed> closed, String cycle) {
        Set<String> shared = RemainingRule.sharedContracts(rows);
        Meters.Row best = null;
        String bestDate = "";
        for (Meters.Row r : rows) {
            if (r.extra || r.status != Meters.SENT) continue;
            Meters.Closed c = RemainingRule.closureOf(r, closed, shared);
            if (c == null || !cycle.equals(RemainingRule.cycleOfDate(c.date))) continue;
            if (c.date.compareTo(bestDate) >= 0) {
                best = r;
                bestDate = c.date;
            }
        }
        return best;
    }
}
