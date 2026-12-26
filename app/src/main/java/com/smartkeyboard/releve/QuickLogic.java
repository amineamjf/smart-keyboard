package com.smartkeyboard.releve;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Logique pure de la saisie rapide (recherche d'un compteur du tableau, controle et enregistrement du nouvel index). */
final class QuickLogic {
    private QuickLogic() {
    }

    static final int OK = 0, EMPTY = 1, LOWER = 2;
    /** Etat d'un compteur: aucun index / index saisi (tableau) / deja dans le journal (cloture). */
    static final int S_NONE = 0, S_ENTERED = 1, S_CLOSED = 2;

    /** Le journal de l'application (lu automatiquement) dit-il que ce compteur est deja saisi? */
    static Meters.Closed closedOf(Meters.Row r) {
        Meters.Closed c = Meters.CLOSED.get(Meters.contractOf(r));
        if (c == null) c = Meters.CLOSED.get(r.key);
        if (c == null || c.idx == null || c.idx.isEmpty()) return null;
        return c;
    }

    static int state(Meters.Row r) {
        if (closedOf(r) != null) return S_CLOSED;
        if (r.status == Meters.SENT || (!r.newIdx.isEmpty() && !Meters.isOffApp(r))) return S_ENTERED;
        return S_NONE;
    }

    private static String digits(String s) {
        if (s == null) return "";
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') {
                if (b != null) b.append(ch);
            } else if (b == null) {
                b = new StringBuilder(s.length());
                b.append(s, 0, i);
            }
        }
        return b == null ? s : b.toString();
    }

    // chiffres calcules une seule fois PAR LIGNE (et non par position: l'ordre du tableau change
    // avec "Apres le dernier lu"), recalcules si le numero ou le contrat de la ligne change
    private static final class Dig {
        String key, contrat;
        String[] cols, heads;
        String k, c;
    }

    private static final java.util.HashMap<Meters.Row, Dig> CACHE = new java.util.HashMap<>();

    private static synchronized Dig digitsFor(Meters.Row r) {
        Dig d = CACHE.get(r);
        if (d != null && d.key == r.key && d.contrat == r.contrat && d.cols == r.cols && d.heads == Meters.HEADS) return d;
        d = new Dig();
        d.key = r.key;
        d.contrat = r.contrat;
        d.cols = r.cols;
        d.heads = Meters.HEADS;
        d.k = digits(r.key);
        d.c = digits(Meters.contractOf(r));
        CACHE.put(r, d);
        return d;
    }

    /** Vide l'index. */
    static synchronized void invalidate() {
        CACHE.clear();
    }

    /**
     * Recherche tolerante: chiffres seuls = fin/morceau du numero ou du contrat (zeros de tete ignores), puis
     * n'importe quelle information; lettres (nom, adresse, tournee...) = recherche par mots avec fautes de frappe.
     */
    static ArrayList<Meters.Row> search(List<Meters.Row> rows, String q, int max) {
        final ArrayList<Meters.Row> out = new ArrayList<>();
        if (q == null || q.trim().isEmpty()) return out;
        boolean digitsOnly = true;
        for (int i = 0; i < q.length(); i++) {
            char ch = q.charAt(i);
            if (!(ch >= '0' && ch <= '9') && ch != ' ' && ch != '-') {
                digitsOnly = false;
                break;
            }
        }
        String d0 = digits(q);
        final ArrayList<Object[]> hit = new ArrayList<>();
        int order = 0;
        if (digitsOnly && !d0.isEmpty()) {
            String d1 = d0.replaceFirst("^0+(?=\\d)", "");
            if (CACHE.size() > 2 * rows.size() + 64) invalidate();   // lignes d'anciens imports
            for (Meters.Row r : rows) {
                order++;
                Dig dg = digitsFor(r);
                String k = dg.k;
                String c = dg.c;
                int rk = -1;
                if (k.endsWith(d0) || k.endsWith(d1)) rk = 0;
                else if (c.endsWith(d0) || c.endsWith(d1)) rk = 1;
                else if (k.contains(d1)) rk = 2;
                else if (c.contains(d1)) rk = 3;
                if (rk >= 0) hit.add(new Object[]{r, r.extra ? rk + 10 : rk, order});   // hors tableau: en dernier
            }
        }
        if (hit.isEmpty()) {
            Meters.SQ sq = new Meters.SQ(q);
            String ql = Meters.fastNorm(q).trim();
            order = 0;
            for (Meters.Row r : rows) {
                order++;
                if (!Meters.smartMatch(r, sq)) continue;
                String nm = Meters.fastNorm(Meters.nameOf(r));
                int rk = 4;
                if (Meters.fastNorm(r.compteur).startsWith(ql)) rk = 4;
                else if (nm.startsWith(ql)) rk = 5;
                else if (nm.contains(ql)) rk = 6;
                else rk = 7;
                hit.add(new Object[]{r, r.extra ? rk + 10 : rk, order});
                if (hit.size() > 400) break;
            }
        }
        Collections.sort(hit, new Comparator<Object[]>() {
            @Override
            public int compare(Object[] a, Object[] b) {
                int x = (Integer) a[1], y = (Integer) b[1];
                return x != y ? Integer.compare(x, y) : Integer.compare((Integer) a[2], (Integer) b[2]);
            }
        });
        for (Object[] h : hit) {
            out.add((Meters.Row) h[0]);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** OK, EMPTY (rien tape) ou LOWER (nouvel index inferieur a l'ancien: demander confirmation). */
    static int check(Meters.Row r, String newIdx) {
        String n = digits(newIdx);
        if (n.isEmpty()) return EMPTY;
        String o = digits(r.oldIdx);
        if (!o.isEmpty() && o.length() < 12 && n.length() < 12) {
            if (Long.parseLong(n) < Long.parseLong(o)) return LOWER;
        }
        return OK;
    }

    /** Enregistre dans le tableau seulement (jamais dans l'application d'origine): a transmettre a la main. */
    static void apply(Meters.Row r, String newIdx, String stamp) {
        String nv = Meters.cleanNumber(digits(newIdx));
        if (!nv.equals(r.newIdx)) r.readAt = "";   // valeur corrigee: nouvelle heure de releve
        r.newIdx = nv;
        try {   // saisie rapide: sans tournee, on prend celle de l'ecran de saisie en cours
            if (Meters.tourneeOf(r).trim().isEmpty() && !Meters.lastTournee.isEmpty()) r.tournee = Meters.lastTournee;
        } catch (Throwable ignored) {
        }
        r.status = Meters.NODATA;
        r.note = Meters.OFFAPP + " " + stamp + " (saisie rapide)";
    }
}
