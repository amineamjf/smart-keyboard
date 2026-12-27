package com.smartkeyboard.releve;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Liste "Voir les restants". Aucune dependance Android: couvert par RemainingRuleTest. */
final class RemainingRule {
    private RemainingRule() {
    }

    /** Contrats portes par plusieurs compteurs: une cloture par contrat n'y prouve rien. */
    static Set<String> sharedContracts(List<Meters.Row> rows) {
        Set<String> seen = new HashSet<>(), shared = new HashSet<>();
        for (Meters.Row r : rows) {
            if (r.extra) continue;
            String k = digits(Meters.contractOf(r));
            if (!k.isEmpty() && !seen.add(k)) shared.add(k);
        }
        return shared;
    }

    /**
     * Restant = tout compteur du tableau qui n'est pas termine: envoye (et non annule dans l'application), ou
     * cloture confirmee par l'application dans le cycle en cours avec le meme index. Au moindre doute il reste.
     * Une ligne "envoyee" seulement parce qu'elle a ete completee depuis le journal ou Cloturee(s) reste
     * visible si la lecture qui l'a remplie date d'un autre cycle.
     */
    static boolean isRemaining(Meters.Row r, Map<String, Meters.Closed> closed, String cycle,
                               Set<String> shared) {
        // un compteur seulement vu dans l'application n'est pas a faire; un releve a transmettre a la main, si
        if (r.extra && !Meters.isOffApp(r)) return false;
        if (r.note != null && r.note.contains(CANCELLED)) return true;
        boolean sent = r.status == Meters.SENT;
        if (sent && (r.note == null || !r.note.contains(FILLED))) return false;
        Meters.Closed c = closureOf(r, closed, shared);
        String of = c == null ? "" : cycleOfDate(c.date);
        if (sent) return !of.isEmpty() && !cycle.isEmpty() && !of.equals(cycle);
        return of.isEmpty() || !of.equals(cycle) || r.newIdx.isEmpty() || !digits(c.idx).equals(digits(r.newIdx));
    }

    /** {total, restants, dont trop tot}: meme critere et memes tournees que la liste "Voir les restants". */
    static int[] counts(List<Meters.Row> rows, Map<String, Meters.Closed> closed, String cycle) {
        Set<String> shared = sharedContracts(rows);
        int total = 0, rest = 0, early = 0;
        for (Meters.Row r : rows) {
            if (r.extra && !Meters.isOffApp(r) || !Meters.isActive(r)) continue;
            total++;
            if (!isRemaining(r, closed, cycle, shared)) continue;
            rest++;
            if (ResumePoint.early(r)) early++;
        }
        return new int[]{total, rest, early};
    }

    /**
     * Lignes notees en echec alors que le journal de l'application montre ce releve parti (meme compteur,
     * meme index, cycle donne). Au moindre doute la ligne reste en echec.
     */
    static List<Meters.Row> confirmedSent(List<Meters.Row> rows, Map<String, Meters.Closed> closed, String cycle) {
        List<Meters.Row> out = new ArrayList<>();
        Set<String> shared = null;
        for (Meters.Row r : rows) {
            if (r.extra || r.status != Meters.ERROR || Meters.isOffApp(r)) continue;
            String idx = digits(Meters.indexToSend(r));
            if (idx.isEmpty() || r.note != null && r.note.contains(CANCELLED)) continue;
            if (shared == null) shared = sharedContracts(rows);
            Meters.Closed c = closureOf(r, closed, shared);
            if (c != null && cycle.equals(cycleOfDate(c.date)) && digits(c.idx).equals(idx)) out.add(r);
        }
        return out;
    }

    /** La cloture qui concerne sans ambiguite ce compteur (par numero, sinon par contrat non partage). */
    private static Meters.Closed closureOf(Meters.Row r, Map<String, Meters.Closed> closed, Set<String> shared) {
        Meters.Closed byMeter = closed.get(r.key);
        if (byMeter != null && !byMeter.meter.isEmpty() && Meters.key(byMeter.meter).equals(r.key)) return byMeter;
        String contract = digits(Meters.contractOf(r));
        if (contract.isEmpty() || shared.contains(contract)) return null;
        Meters.Closed c = closed.get(contract);
        // entree rattachee a un autre compteur: elle ne prouve rien pour celui-ci
        if (c == null || (!c.meter.isEmpty() && !Meters.key(c.meter).equals(r.key))) return null;
        return c;
    }

    /** Cycle "AAAA-MM" d'une date de cloture ("" si inconnue). */
    private static String cycleOfDate(String date) {
        Matcher m = ISO.matcher(date);
        if (m.find()) return Meters.cycleOf(m.group(), CycleArchive.CUT);
        m = DMY.matcher(date);
        if (!m.find()) return "";
        return Meters.cycleOf(m.group(3) + "-" + m.group(2) + "-" + m.group(1), CycleArchive.CUT);
    }

    /** Chiffres sans zeros de tete (meme cle que le journal de l'application). */
    private static String digits(String s) {
        if (s == null) return "";
        String d = s.replaceAll("\\D", "");
        int i = 0;
        while (i < d.length() - 1 && d.charAt(i) == '0') i++;
        return d.substring(i);
    }

    private static final String FILLED = "complete depuis ";
    private static final String CANCELLED = "ANNULEE dans l'application";
    private static final Pattern ISO = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern DMY = Pattern.compile("^(\\d{2})/(\\d{2})/(\\d{4})");
}
