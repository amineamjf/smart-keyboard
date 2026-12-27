package com.smartkeyboard.releve;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Calculs de la carte "Analyse de consommation". Ne lit que des donnees existantes (colonnes d'historique du
 * fichier importe et cycles archives) et ne modifie rien. Aucune valeur inventee: sans au moins deux periodes
 * valides, pas de moyenne.
 */
final class ConsoStats {
    static final int NONE = 0, HIGH = 1, LOW = 2, NEGATIVE = 3;
    static final int MIN_PERIODS = 2;

    /** Releve archive d'un cycle: index ancien/nouveau (ancien = -1 si absent). */
    static final class Arch {
        final int year, month; // month 0-11
        final double old, neu;

        Arch(int year, int month, double old, double neu) {
            this.year = year;
            this.month = month;
            this.old = old;
            this.neu = neu;
        }
    }

    static final class Point {
        final int month, year; // year 0 = inconnue (l'historique du fichier n'a pas d'annee)
        final double index;

        Point(int month, int year, double index) {
            this.month = month;
            this.year = year;
            this.index = index;
        }
    }

    /** Consommation entre deux releves successifs. */
    static final class Period {
        int month, year, months = 1;
        double from, to, cons, monthly;
        boolean valid = true; // false: index en baisse (compteur remplace, remise a zero, erreur)
        int flag = NONE;
    }

    static final class Result {
        final ArrayList<Point> points = new ArrayList<>();
        final ArrayList<Period> periods = new ArrayList<>();
        int validPeriods, coveredMonths, invalidPeriods, gapPeriods, fromArchive;
        double totalCons, average = Double.NaN, median = Double.NaN;
        boolean hasAverage;
        double oldIndex = Double.NaN, newIndex = Double.NaN, current = Double.NaN;
        double deviation = Double.NaN, percent = Double.NaN;
        int currentFlag = NONE;
        /** Index inhabituel selon le seuil d'alerte deja utilise par l'application. */
        boolean appAlert;
        /** Anomalie saisie dans la fiche (texte du releve), vide sinon. */
        String fieldAnomaly = "";

        boolean isAnomaly() {
            return currentFlag != NONE || appAlert || !fieldAnomaly.isEmpty();
        }

        /** Vrai si la valeur relevee elle-meme est inhabituelle (et pas seulement un texte d'anomalie). */
        boolean valueAnomaly() {
            return currentFlag != NONE || appAlert;
        }
    }

    private ConsoStats() {
    }

    static double parse(String s) {
        if (s == null) return Double.NaN;
        String t = s.trim().replace(',', '.').replace(" ", "");
        if (t.isEmpty()) return Double.NaN;
        try {
            double d = Double.parseDouble(t);
            return Double.isInfinite(d) ? Double.NaN : d;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static int classify(double value, double ref) {
        if (value >= 2 * ref && value - ref >= 5) return HIGH;
        if (ref >= 5 && value <= 0.3 * ref) return LOW;
        return NONE;
    }

    /**
     * @param typed   index tape mais pas encore enregistre (prioritaire), ou null/vide
     * @param archive releves des cycles archives de ce compteur (peut etre vide)
     */
    static Result compute(Meters.Row r, String typed, List<Arch> archive) {
        Result res = new Result();
        res.oldIndex = parse(r.oldIdx);
        res.newIndex = parse(typed != null && !typed.trim().isEmpty() ? typed : r.newIdx);
        if (!Meters.noAnomaly(r.anomaly)) res.fieldAnomaly = r.anomaly.trim();

        for (double[] p : Smart.series(r)) res.points.add(new Point((int) p[0], 0, p[1]));
        // le releve en cours ne doit pas compter dans son propre historique
        int n = res.points.size();
        if (n > 0 && !Double.isNaN(res.newIndex) && res.points.get(n - 1).index == res.newIndex
                && !Double.isNaN(res.oldIndex) && res.newIndex > res.oldIndex) {
            res.points.remove(n - 1);
        }
        mergeArchive(res, archive);

        ArrayList<Double> monthly = new ArrayList<>();
        for (int j = 1; j < res.points.size(); j++) {
            Point a = res.points.get(j - 1), b = res.points.get(j);
            Period p = new Period();
            p.month = b.month;
            p.year = b.year;
            int gap = (b.month - a.month + 12) % 12;
            if (a.year > 0 && b.year > 0) gap = (b.year - a.year) * 12 + b.month - a.month;
            p.months = gap <= 0 ? 12 : gap;
            p.from = a.index;
            p.to = b.index;
            p.cons = b.index - a.index;
            p.monthly = p.cons / p.months;
            if (p.cons < 0) {
                p.valid = false;
                res.invalidPeriods++;
            } else {
                res.validPeriods++;
                res.coveredMonths += p.months;
                res.totalCons += p.cons;
                if (p.months > 1) res.gapPeriods++;
                monthly.add(p.monthly);
            }
            res.periods.add(p);
        }
        res.hasAverage = res.validPeriods >= MIN_PERIODS && res.coveredMonths > 0;
        if (res.hasAverage) {
            res.average = res.totalCons / res.coveredMonths;
            Collections.sort(monthly);
            int m = monthly.size();
            res.median = m % 2 == 1 ? monthly.get(m / 2) : (monthly.get(m / 2 - 1) + monthly.get(m / 2)) / 2;
            for (Period p : res.periods) if (p.valid) p.flag = classify(p.monthly, res.median);
        }

        if (!Double.isNaN(res.oldIndex) && !Double.isNaN(res.newIndex)) {
            res.current = res.newIndex - res.oldIndex;
            if (res.current < 0) {
                res.currentFlag = NEGATIVE;
            } else {
                if (res.hasAverage) {
                    res.currentFlag = classify(res.current, res.median);
                    res.deviation = res.current - res.average;
                    if (res.average > 0) res.percent = res.deviation / res.average * 100;
                }
                try {
                    res.appAlert = Smart.high(r, Math.round(res.current));
                } catch (Throwable ignored) {
                }
            }
        }
        return res;
    }

    /** Complete l'historique avec les cycles archives, sans doublon et sans casser la suite des index. */
    private static void mergeArchive(Result res, List<Arch> archive) {
        if (archive == null || archive.isEmpty()) return;
        if (res.points.isEmpty()) {
            Arch first = archive.get(0);
            if (!Double.isNaN(first.old)) {
                int m = (first.month + 11) % 12;
                res.points.add(new Point(m, first.month == 0 ? first.year - 1 : first.year, first.old));
            }
            for (Arch a : archive) {
                res.points.add(new Point(a.month, a.year, a.neu));
                res.fromArchive++;
            }
            return;
        }
        ArrayList<Point> before = new ArrayList<>(), after = new ArrayList<>();
        double lo = res.points.get(0).index, hi = res.points.get(res.points.size() - 1).index;
        for (Arch a : archive) {
            boolean known = false;
            for (Point p : res.points) if (p.index == a.neu || (p.year == 0 && p.month == a.month)) known = true;
            if (known) continue;
            if (a.neu > hi && (Double.isNaN(res.oldIndex) || a.neu <= res.oldIndex)) after.add(new Point(a.month, a.year, a.neu));
            else if (a.neu < lo) before.add(new Point(a.month, a.year, a.neu));
            else insertInside(res, a);
        }
        res.fromArchive += before.size() + after.size();
        res.points.addAll(0, before);
        res.points.addAll(after);
    }

    /** Mois absent du fichier: insere seulement si l'index ET le mois tombent entre deux releves voisins. */
    private static void insertInside(Result res, Arch a) {
        for (int i = 0; i + 1 < res.points.size(); i++) {
            Point l = res.points.get(i), h = res.points.get(i + 1);
            if (a.neu < l.index || a.neu > h.index) continue;
            int span = (h.month - l.month + 12) % 12, at = (a.month - l.month + 12) % 12;
            if (at > 0 && at < span) {
                res.points.add(i + 1, new Point(a.month, a.year, a.neu));
                res.fromArchive++;
                return;
            }
        }
    }

    private static final Pattern ARCHIVE = Pattern.compile("table_(\\d{4})-(\\d{2})(?:_(\\d+))?\\.tsv");

    /** Releves du compteur dans files/archive (un par cycle, le plus recent), par ordre chronologique. Lecture seule. */
    static ArrayList<Arch> readArchive(File dir, String key) {
        ArrayList<Arch> out = new ArrayList<>();
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null || key == null || key.isEmpty()) return out;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        TreeMap<String, Arch> byCycle = new TreeMap<>();
        for (File f : files) {
            Matcher m = ARCHIVE.matcher(f.getName());
            if (!m.matches()) continue;
            int year = Integer.parseInt(m.group(1)), month = Integer.parseInt(m.group(2)) - 1;
            if (month < 0 || month > 11) continue;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("#")) continue;
                    String[] p = line.split("\t", 6);
                    // filtre rapide avant la normalisation (couteuse) du numero
                    if (p.length < 5 || p[4].isEmpty() || !endsAlike(p[0], key) || !Meters.key(p[0]).equals(key)) continue;
                    double neu = parse(p[4]);
                    if (!Double.isNaN(neu)) byCycle.put(m.group(1) + m.group(2), new Arch(year, month, parse(p[3]), neu));
                    break;
                }
            } catch (Exception ignored) {
            }
        }
        out.addAll(byCycle.values());
        return out;
    }

    private static boolean endsAlike(String raw, String key) {
        String t = raw.trim();
        if (t.isEmpty()) return false;
        return Character.toUpperCase(t.charAt(t.length() - 1)) == key.charAt(key.length() - 1);
    }
}
