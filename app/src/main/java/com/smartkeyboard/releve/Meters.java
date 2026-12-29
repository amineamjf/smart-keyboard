package com.smartkeyboard.releve;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** Tableau des compteurs importe depuis Excel / CSV, avec l'etat de chaque ligne. */
public final class Meters {

    public static final int NEW = 0;      // pas encore vu
    public static final int SIM = 1;      // simulation: aurait ete envoye
    public static final int SENT = 2;     // envoye
    public static final int EXTRA = 3;    // absent du tableau (vu sur l'ecran)
    public static final int NODATA = 4;   // rien a envoyer
    public static final int PHOTO = 5;    // photo requise, saute
    public static final int SUSPECT = 6;  // index suspect, non envoye
    public static final int UNKNOWN = 7;  // anomalie / annotation inconnue
    public static final int ERROR = 8;    // erreur, automatisation arretee
    public static final int UNLISTED = 9; // compteur non repertorie (ajoute a la main)

    public static final class Row {
        public String compteur = "";
        public String key = "";
        public String client = "";
        public String contrat = "";
        public String oldIdx = "";
        public String newIdx = "";
        public String anomaly = "";
        public String annotation = "";
        public String note = "";
        public int status = NEW;
        boolean status_isNew() {
            return status == NEW;
        }
        public boolean extra = false;
        public String[] cols = new String[0]; // cellules d'origine du fichier importe
        public String warn = "";             // ex: compteur different du tableau (remplace)
        public String tournee = "";          // tournee (compteurs non repertories)
        public String added = "";            // date d'ajout (compteurs non repertories)
        public String photos = "";           // noms des copies de photos (Pictures/Releve)
        public String address = "";          // adresse lue sur l'ecran de l'application d'origine
        public String readAt = "";           // date/heure de saisie du nouvel index ("?" = anterieur a cette version)
    }

    /** En-tetes du fichier importe (pour retrouver nom, adresse, contrat...). */
    public static String[] HEADS = new String[0];

    // Listes sures entre threads: l'import tourne en arriere-plan pendant que l'ecran se rafraichit
    public static final java.util.concurrent.CopyOnWriteArrayList<Row> ROWS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    public static int lastDup = 0;
    /** Derniere tournee vue (lue dans la colonne Tournee du fichier importe). */
    public static String lastTournee = "";
    private static final java.util.concurrent.ConcurrentHashMap<String, Row> MAP =
            new java.util.concurrent.ConcurrentHashMap<>();

    private Meters() {
    }

    // ---------- Normalisation ----------

    /** Majuscules, sans accents, lettres et chiffres separes par un espace. */
    public static String norm(String s) {
        if (s == null) return "";
        String t = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        t = t.toUpperCase(Locale.ROOT);
        return t.replaceAll("[^A-Z0-9]+", " ").trim();
    }

    /** Cle de comparaison: lettres et chiffres seulement. */
    public static String key(String s) {
        String k = norm(s).replace(" ", "");
        // les zeros du debut ne comptent pas: "000123" et "123" sont le meme compteur
        int i = 0;
        while (i < k.length() - 1 && k.charAt(i) == '0') i++;
        return k.substring(i);
    }

    /** Enleve le numero au debut ("03-LOCAL INHABITE" devient "LOCAL INHABITE"). */
    public static String stripCode(String normalized) {
        return normalized.replaceFirst("^\\d{1,3} ", "");
    }

    public static boolean noAnomaly(String s) {
        String n = norm(s);
        return n.isEmpty() || n.equals("RAS") || n.equals("AUCUNE")
                || stripCode(n).equals("RELEVE SANS ANOMALIE");
    }

    public static boolean noAnnotation(String s) {
        String n = norm(s);
        return n.isEmpty() || n.equals("RAS") || n.equals("AUCUNE")
                || n.equals("AUCUNE ANNOTATION");
    }

    /** Code "Local inhabite" tel qu'envoye par Smart RV2 dans le champ anomalie (INHABITE, 03-LOCAL INHABITE...). */
    public static boolean isInhabiteCode(String s) {
        String n = stripCode(norm(s));
        return n.equals("INHABITE") || n.equals("LOCAL INHABITE") || n.equals("LOCAL INHABITIE")
                || n.equals("LOCAL INABITIE") || n.equals("LOCAL INABITE");
    }

    public static boolean isLocalInhabite(String s) {
        return stripCode(norm(s)).equals("LOCAL INHABITE");
    }

    /** Nettoie un nombre venant d'Excel: 1321.0 devient 1321, 5.2E11 devient 520000000000. */
    public static String cleanNumber(String s) {
        if (s == null) return "";
        String t = s.replace(' ', ' ').trim();
        if (t.isEmpty()) return "";
        try {
            if (t.matches("[-+]?\\d+(\\.\\d+)?[eE][-+]?\\d+")) {
                t = new BigDecimal(t).toPlainString();
            }
        } catch (Exception ignored) {
        }
        if (t.matches("[-+]?\\d+\\.0+")) t = t.substring(0, t.indexOf('.'));
        return t;
    }

    private static final HashMap<String, String> ALIAS = new HashMap<>();

    static {
        ALIAS.put("INACCESSIBLE", "COMPTEUR NON ACCESSIBL");
        ALIAS.put("LOCAL INABITIE", "LOCAL INHABITE");
        ALIAS.put("LOCAL INHABITIE", "LOCAL INHABITE");
        ALIAS.put("LOCAL INABITE", "LOCAL INHABITE");
        ALIAS.put("COMPTEUR INACCESSIBLE", "COMPTEUR NON ACCESSIBL");
        ALIAS.put("BLOQUE", "COMPTEUR BLOQUE");
        ALIAS.put("INTROUVABLE", "COMPTEUR INTROUVABLE");
        ALIAS.put("ILLISIBLE", "COMPTEUR ILLISIBLE");
        ALIAS.put("DEFECTUEUX", "COMPTEUR DEFECTUEUX");
    }

    /**
     * Cherche dans la liste des choix visibles celui qui correspond au texte du tableau.
     * Retourne -1 s'il n'y a pas de correspondance sure (aucune ou plusieurs).
     */
    private static String codeOf(String normalized) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{1,3}) ").matcher(normalized);
        return m.find() ? m.group(1) : "";
    }

    private static String firstWord(String s) {
        int i = s.indexOf(' ');
        return i < 0 ? s : s.substring(0, i);
    }

    public static int bestMatch(List<String> options, String excel) {
        String e = stripCode(norm(excel));
        if (e.isEmpty()) return -1;
        // Meme numero de code (ex: 03-...) et meme premier mot: on accepte meme si l'orthographe differe
        String ec = codeOf(norm(excel));
        if (!ec.isEmpty()) {
            int hit = -1, n = 0;
            for (int i = 0; i < options.size(); i++) {
                String on = norm(options.get(i));
                if (codeOf(on).equals(ec) && firstWord(stripCode(on)).equals(firstWord(e))) {
                    hit = i;
                    n++;
                }
            }
            if (n == 1) return hit;
        }
        String alias = ALIAS.get(e);
        if (alias != null) e = alias;
        int found = -1;
        int count = 0;
        for (int i = 0; i < options.size(); i++) {
            String o = stripCode(norm(options.get(i)));
            if (o.equals(e)) {
                found = i;
                count++;
            }
        }
        if (count == 1) return found;
        if (count > 1) return -1;
        for (int i = 0; i < options.size(); i++) {
            String o = stripCode(norm(options.get(i)));
            int mn = Math.min(o.length(), e.length());
            if (mn >= 12 && (o.startsWith(e) || e.startsWith(o))) {
                found = i;
                count++;
            }
        }
        return count == 1 ? found : -1;
    }

    // ---------- Recherche intelligente ----------

    private static final java.util.concurrent.ConcurrentHashMap<Row, SF> SEARCH_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile int searchCacheN = -1;

    /** Minuscules sans accents, tout ce qui n'est pas lettre/chiffre devient un espace (sans expression reguliere). */
    static String fastNorm(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder b = new StringBuilder(s.length());
        boolean sp = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
            if (c >= 128) {
                String d = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
                c = d.isEmpty() ? ' ' : d.charAt(0);
                if (c >= 'A' && c <= 'Z') c = (char) (c + 32);
                if (c >= 128) c = Character.isLetterOrDigit(c) ? c : ' ';
            }
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c >= 128;
            if (ok) {
                b.append(c);
                sp = false;
            } else if (!sp) {
                b.append(' ');
                sp = true;
            }
        }
        return b.toString();
    }

    private static String digitsOf(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') b.append(c);
        }
        return b.toString();
    }

    /** Index d'une ligne + les valeurs qui l'ont produit: recalcule des qu'une seule change. */
    private static final class SF {
        String[] out;
        Object[] src;
    }

    private static Object[] searchSources(Row r) {
        return new Object[]{r.compteur, r.key, r.contrat, r.client, r.address, r.tournee, r.oldIdx, r.newIdx, r.cols, HEADS};
    }

    private static boolean sameSources(Object[] a, Row r) {
        return a[0] == r.compteur && a[1] == r.key && a[2] == r.contrat && a[3] == r.client && a[4] == r.address
                && a[5] == r.tournee && a[6] == r.oldIdx && a[7] == r.newIdx && a[8] == r.cols && a[9] == HEADS;
    }

    /** {" texte normalise ", " chiffres champ1 chiffres champ2 "}: recalcule seulement si la ligne a change. */
    private static String[] searchFields(Row r) {
        int n = ROWS.size();
        if (n != searchCacheN) {
            SEARCH_CACHE.clear();
            searchCacheN = n;
        }
        SF hit = SEARCH_CACHE.get(r);
        if (hit != null && sameSources(hit.src, r)) return hit.out;
        Object[] src = searchSources(r);
        StringBuilder all = new StringBuilder(" ");
        StringBuilder dig = new StringBuilder(" ");
        java.util.ArrayList<String> parts = new java.util.ArrayList<>(24);
        parts.add(r.compteur);
        parts.add(r.key);
        parts.add(r.contrat);
        try { parts.add(contractOf(r)); } catch (Throwable ignored) { }
        try { parts.add(nameOf(r)); } catch (Throwable ignored) { }
        try { parts.add(addressOf(r)); } catch (Throwable ignored) { }
        parts.add(r.client);
        parts.add(r.address);
        parts.add(r.tournee);
        parts.add(r.oldIdx);
        parts.add(r.newIdx);
        if (r.cols != null) for (String x : r.cols) parts.add(x);
        for (String x : parts) {
            if (x == null || x.isEmpty()) continue;
            String nx = fastNorm(x);
            if (nx.isEmpty()) continue;
            all.append(nx).append(' ');
            String d = digitsOf(x);
            if (!d.isEmpty()) dig.append(d).append(' ');
        }
        SF sf = new SF();
        sf.out = new String[]{all.toString(), dig.toString()};
        sf.src = src;
        SEARCH_CACHE.put(r, sf);
        return sf.out;
    }

    /** Precalcule l'index de recherche (a lancer en arriere-plan a l'ouverture du tableau). */
    public static void warmSearch() {
        try {
            for (Row r : ROWS) searchFields(r);
        } catch (Throwable ignored) {
        }
    }

    private static int lev(String a, int as, int ae, String b, int max) {
        int n = ae - as, m = b.length();
        if (Math.abs(n - m) > max) return max + 1;
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            int best = cur[0];
            char ca = a.charAt(as + i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                if (cur[j] < best) best = cur[j];
            }
            if (best > max) return max + 1;
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[m];
    }

    /** Requete preparee une fois (mots, chiffres) pour tester des milliers de lignes sans reallocation. */
    public static final class SQ {
        final String[] tok;
        final boolean[] num;
        final String[] tokNoZero;
        final String bigDigits;       // longue suite de chiffres (meme separee par espaces/tirets)
        final String bigNoZero;
        final String raw;
        public final boolean empty;

        public SQ(String query) {
            String q = fastNorm(query == null ? "" : query).trim();
            raw = query == null ? "" : query.trim().toLowerCase();
            empty = q.isEmpty();
            String[] t = empty ? new String[0] : q.split(" ");
            tok = t;
            num = new boolean[t.length];
            tokNoZero = new String[t.length];
            for (int i = 0; i < t.length; i++) {
                boolean nm = !t[i].isEmpty();
                for (int k = 0; k < t[i].length(); k++) {
                    char c = t[i].charAt(k);
                    if (c < '0' || c > '9') {
                        nm = false;
                        break;
                    }
                }
                num[i] = nm;
                int z = 0;
                while (nm && z < t[i].length() - 1 && t[i].charAt(z) == '0') z++;
                tokNoZero[i] = t[i].substring(z);
            }
            String qd = digitsOf(raw);
            boolean onlyDigitsSep = true;
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (!((c >= '0' && c <= '9') || c == ' ' || c == '-' || c == '.' || c == '/')) {
                    onlyDigitsSep = false;
                    break;
                }
            }
            if (onlyDigitsSep && qd.length() >= 4 && t.length > 1) {
                bigDigits = qd;
                int z = 0;
                while (z < qd.length() - 1 && qd.charAt(z) == '0') z++;
                bigNoZero = qd.substring(z);
            } else {
                bigDigits = null;
                bigNoZero = null;
            }
        }
    }

    /**
     * Recherche tolerante: chaque mot de la requete doit se retrouver dans une information quelconque du compteur
     * (numero complet ou partie, contrat, nom, adresse, tournee, colonnes du fichier). Les chiffres sont cherches
     * n'importe ou dans les numeros (zeros de tete, espaces et tirets ignores); les noms tolerent une faute de frappe.
     */
    public static boolean smartMatch(Row r, SQ sq) {
        if (sq.empty) return true;
        String[] f = searchFields(r);
        String text = f[0], digits = f[1];
        if (sq.bigDigits != null) return digits.contains(sq.bigDigits) || digits.contains(sq.bigNoZero);
        for (int i = 0; i < sq.tok.length; i++) {
            String tok = sq.tok[i];
            boolean ok;
            if (sq.num[i]) {
                ok = digits.contains(tok) || digits.contains(sq.tokNoZero[i]) || text.contains(tok);
            } else {
                ok = text.contains(tok);
                if (!ok && tok.length() >= 4) {
                    int max = tok.length() >= 7 ? 2 : 1;
                    char c0 = tok.charAt(0);
                    int n = text.length(), st = 0;
                    while (st < n && !ok) {
                        int en = text.indexOf(' ', st);
                        if (en < 0) en = n;
                        if (en - st >= 3 && text.charAt(st) == c0 && Math.abs((en - st) - tok.length()) <= max
                                && lev(text, st, en, tok, max) <= max) ok = true;
                        st = en + 1;
                    }
                }
            }
            if (!ok) {
                return r.note != null && !r.note.isEmpty() && sq.tok.length == 1
                        && r.note.toLowerCase().contains(sq.raw);
            }
            if (i == sq.tok.length - 1) return true;
        }
        return true;
    }

    public static boolean smartMatch(Row r, String query) {
        return smartMatch(r, new SQ(query));
    }

    // ---------- Acces au tableau ----------

    public static Row find(String key) {
        if (key == null) return null;
        Row r = MAP.get(key);
        return r != null ? r : OLDKEY.get(key);
    }

    /** Ancien numero d'un compteur remplace (colonne "Ancien N° Compteur") -> ligne du nouveau compteur. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Row> OLDKEY =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Reconstruit les anciens numeros a partir de la colonne du fichier; un numero revendique par deux lignes est ignore. */
    public static void rebuildAlias() {
        try {
            java.util.HashMap<String, Row> tmp = new java.util.HashMap<>();
            java.util.HashSet<String> dup = new java.util.HashSet<>();
            for (Row r : ROWS) {
                if (r.extra) continue;
                String o = colValue(r, "ANCIEN N COMPTEUR*", "ANCIEN COMPTEUR*", "ANCIEN NUM COMPTEUR*");
                if (o == null || o.trim().isEmpty()) continue;
                String k = key(o);
                if (k.isEmpty() || k.equals(r.key) || MAP.containsKey(k)) continue;
                if (tmp.containsKey(k) && tmp.get(k) != r) dup.add(k);
                tmp.put(k, r);
            }
            for (String d : dup) tmp.remove(d);
            OLDKEY.clear();
            OLDKEY.putAll(tmp);
        } catch (Throwable ignored) {
        }
    }

    /** Memorise (en memoire) qu'un numero affiche a l'ecran designe cette ligne (compteur remplace reconnu par le nom). */
    public static void addAlias(String key, Row r) {
        if (key == null || key.isEmpty() || r == null || MAP.containsKey(key)) return;
        OLDKEY.put(key, r);
    }

    /**
     * Informations lues sur l'ecran de l'application d'origine pour chaque compteur vu
     * (nom, adresse, contrat, ancien index): sert a completer le rapport Excel.
     */
    public static final java.util.concurrent.ConcurrentHashMap<String, String[]> SEEN =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Complete les cellules vides d'une ligne avec les infos lues a l'ecran {nom, adresse, contrat, ancien}. */
    public static void fillGaps(Row r, String[] inf) {
        if (r == null || inf == null || inf.length < 4) return;
        if (r.client.isEmpty() && !inf[0].isEmpty()) r.client = inf[0];
        if (r.address.isEmpty() && !inf[1].isEmpty() && colValue(r, "ADRESSE*", "ADR*", "RUE*", "LIEU*").isEmpty()) {
            r.address = inf[1];
        }
        if (r.contrat.isEmpty() && !inf[2].isEmpty() && colValue(r, "CONTRAT*", "N CONTRAT*", "POLICE*").isEmpty()) {
            r.contrat = inf[2];
        }
        if (r.oldIdx.isEmpty() && inf[3].matches("\\d{1,9}")) r.oldIdx = inf[3];
    }

    /** Lecture lue dans l'onglet Cloturee(s) de l'application d'origine (la reference "vraie"). */
    public static final class Closed {
        public String key = "", meter = "", ref = "", idx = "", name = "", address = "", date = "",
                conso = "", days = "", tournee = "", note = "";
    }

    public static final java.util.concurrent.ConcurrentHashMap<String, Closed> CLOSED =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static synchronized void saveClosed(File f) {
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new java.io.BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"), 65536)) {
            for (Closed c : CLOSED.values()) {
                w.write(clean(c.key) + "\t" + clean(c.meter) + "\t" + clean(c.ref) + "\t" + clean(c.idx) + "\t"
                        + clean(c.name) + "\t" + clean(c.address) + "\t" + clean(c.date) + "\t"
                        + clean(c.conso) + "\t" + clean(c.days) + "\t" + clean(c.tournee) + "\t"
                        + clean(c.note) + "\n");
            }
            w.flush();
            w.close();
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Exception ignored) {
        }
    }

    public static void loadClosed(File f) {
        if (!f.exists() || !CLOSED.isEmpty()) return;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 7) continue;
                Closed c = new Closed();
                c.key = p[0]; c.meter = p[1]; c.ref = p[2]; c.idx = p[3]; c.name = p[4];
                c.address = p[5]; c.date = p[6];
                if (p.length > 7) c.conso = p[7];
                if (p.length > 8) c.days = p[8];
                if (p.length > 9) c.tournee = p[9];
                if (p.length > 10) c.note = p[10];
                if (!c.key.isEmpty()) CLOSED.put(c.key, c);
            }
        } catch (Exception ignored) {
        }
    }

    /** Un compteur remplace garde sa ligne (ordre, ancien index): on change seulement son numero. */
    public static void rekey(Row r, String newKey, String newDisplay) {
        MAP.remove(r.key);
        r.key = newKey;
        r.compteur = newDisplay;
        MAP.put(newKey, r);
    }

    /** Informations completes lues dans l'ecran Localisation (telephone, reperage, ordre, diametre...). */
    public static final java.util.concurrent.ConcurrentHashMap<String, String> DETAIL =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static Row addExtra(String display, String key) {
        Row r = new Row();
        r.compteur = display;
        r.key = key;
        r.extra = true;
        r.status = EXTRA;
        r.note = "absent du tableau";
        // un compteur nouveau prend la tournee en cours de saisie (dernier compteur vu a l'ecran)
        if (r.tournee.isEmpty() && lastTournee != null && !lastTournee.isEmpty()) r.tournee = lastTournee;
        String det = DETAIL.get(key);
        if (det != null && !det.isEmpty()) r.note += " | " + det;
        fillGaps(r, SEEN.get(key));
        ROWS.add(r);
        MAP.put(key, r);
        return r;
    }

    /** Tournee d'une ligne, lue dans la colonne Tournee du fichier importe. */
    /** Tournees choisies pour la journee (vide = toutes). */
    public static final java.util.Set<String> ACTIVE_T = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean isActive(Row r) {
        if (ACTIVE_T.isEmpty() || r == null) return true;
        return ACTIVE_T.contains(tourneeOf(r).trim());
    }

    /** Liste triee des tournees presentes dans le tableau. */
    public static java.util.ArrayList<String> distinctTournees() {
        java.util.TreeSet<String> t = new java.util.TreeSet<>();
        for (Row r : ROWS) {
            String x = tourneeOf(r).trim();
            if (!x.isEmpty()) t.add(x);
        }
        return new java.util.ArrayList<>(t);
    }

    public static String tourneeOf(Row r) {
        if (r == null) return "";
        if (!r.tournee.isEmpty()) return r.tournee;
        return colValue(r, "TOURNEE*", "TOURNE*", "N TOURNEE*", "NUM TOURNEE*", "CODE TOURNEE*",
                "SECTEUR*");
    }

    /** Ajoute un compteur absent de l'application d'origine (sans anomalie). */
    public static Row addUnlisted(String compteur, String idx, String tournee) {
        Row r = new Row();
        r.compteur = compteur.trim();
        r.key = key(r.compteur);
        Row known = r.key.isEmpty() ? null : MAP.get(r.key);
        if (known != null) return known;   // deja dans le tableau: ni doublon, ni ecrasement
        r.newIdx = cleanNumber(idx);
        r.tournee = tournee == null ? "" : tournee.trim();
        r.added = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE)
                .format(new java.util.Date());
        r.status = UNLISTED;
        r.note = "non r\u00E9pertori\u00E9 (absent de l'application)";
        ROWS.add(r);
        MAP.put(r.key, r);
        if (!r.tournee.isEmpty()) lastTournee = r.tournee;
        return r;
    }


    // ---------- Compteurs incomplets (numero tronque ou contrat seul) ----------

    private static String digitsOnly(String s) {
        return s == null ? "" : s.replaceAll("\\D", "").replaceFirst("^0+(?=\\d)", "");
    }

    /**
     * Retrouve la ligne du tableau qui correspond a un compteur vu avec un numero tronque et/ou un
     * contrat seul. Resultat unique obligatoire (jamais de supposition): contrat identique d'abord,
     * puis fin/partie du numero (4 caracteres au moins), la liste "A realiser" servant de relais.
     */
    public static Row matchIncomplete(String id, String contract, Row self) {
        String k = key(id);
        String ct = digitsOnly(contract);
        if (!ct.isEmpty()) {
            Row hit = null;
            for (Row r : ROWS) {
                if (r == self || r.extra || r.status == UNLISTED) continue;
                if (digitsOnly(contractOf(r)).equals(ct)) {
                    if (hit != null) { hit = null; break; }
                    hit = r;
                }
            }
            if (hit != null) return hit;
            Todo t = null;
            for (Todo x : TODO.values()) if (digitsOnly(x.contract).equals(ct)) { t = x; break; }
            if (t != null) {
                Row r = MAP.get(t.key);
                if (r != null && r != self && !r.extra && r.status != UNLISTED) return r;
            }
        }
        if (k.length() >= 4) {
            Row hit = null;
            int n = 0;
            for (Row r : ROWS) {
                if (r == self || r.extra || r.status == UNLISTED) continue;
                String rk = r.key;
                if (rk.equals(k)) return r;
                if (rk.endsWith(k) || rk.contains(k)) { hit = r; n++; if (n > 1) break; }
            }
            if (n == 1) return hit;
            if (n == 0) {
                for (Todo x : TODO.values()) {
                    if (x.key.endsWith(k) || x.key.contains(k)) {
                        Row r = MAP.get(x.key);
                        if (r != null && r != self && !r.extra && r.status != UNLISTED) { hit = r; n++; if (n > 1) break; }
                    }
                }
                if (n == 1) return hit;
            }
        }
        return null;
    }

    /**
     * Fusionne les lignes "absent du tableau / non repertorie" avec la vraie ligne quand elle existe:
     * l'index saisi, la photo, l'anomalie passent sur la ligne d'origine (qui garde sa place dans la tournee).
     * Ne touche jamais une ligne deja envoyee ni une ligne qui a deja un index.
     * @return nombre de lignes fusionnees
     */
    public static int resolveIncomplete() {
        int n = 0;
        for (Row r : new ArrayList<>(ROWS)) {
            if (!(r.extra || r.status == UNLISTED)) continue;
            Row m = matchIncomplete(r.key, r.contrat, r);
            if (m == null || m.status == SENT || !m.newIdx.isEmpty()) continue;
            if (!r.newIdx.isEmpty()) { m.newIdx = r.newIdx; m.readAt = r.readAt; }
            if (m.anomaly.isEmpty()) m.anomaly = r.anomaly;
            if (m.annotation.isEmpty()) m.annotation = r.annotation;
            if (m.photos.isEmpty()) m.photos = r.photos;
            m.note = "compl\u00E9t\u00E9 depuis le num\u00E9ro partiel " + r.compteur + (m.note.isEmpty() ? "" : " | " + m.note);
            if (m.status == NEW && !m.newIdx.isEmpty()) m.status = NODATA;
            addAlias(r.key, m);
            remove(r);
            n++;
        }
        return n;
    }

    public static void remove(Row r) {
        ROWS.remove(r);
        if (MAP.get(r.key) == r) MAP.remove(r.key);
    }

    private static String isoToLocal(String iso) {
        try {
            if (iso == null || iso.trim().isEmpty()) return "";
            java.text.SimpleDateFormat in = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            in.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            java.util.Date d = in.parse(iso.length() >= 19 ? iso.substring(0, 19) : iso);
            return new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(d);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Egalite d'index: texte identique, ou meme valeur numerique ("10" = "10.0"). */
    private static boolean sameNum(String a, String b) {
        a = a == null ? "" : a.trim();
        b = b == null ? "" : b.trim();
        if (a.equals(b)) return true;
        try {
            return !a.isEmpty() && !b.isEmpty() && Double.parseDouble(a.replace(',', '.')) == Double.parseDouble(b.replace(',', '.'));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String num(Object o) {
        if (o == null || org.json.JSONObject.NULL.equals(o)) return "";
        String v = String.valueOf(o).trim();
        if (v.endsWith(".0")) v = v.substring(0, v.length() - 2);
        return v;
    }

    /**
     * Miroir de Smart RV2: ajoute les compteurs absents (meme ordre que RV2) et complete les lignes existantes.
     * Jamais ecrase: une ligne deja envoyee a l'application d'origine, ni un index saisi differemment ici
     * (signale comme conflit dans la note du compteur).
     * @return {ajoutes, mis a jour, conflits}
     */
    public static int[] mergeRv2(org.json.JSONArray items) {
        int added = 0, updated = 0, conflicts = 0;
        for (int i = 0; i < items.length(); i++) {
            try {
                org.json.JSONObject o = items.getJSONObject(i);
                String meter = o.optString("meter", "").trim();
                if (meter.isEmpty()) continue;
                String contract = o.optString("contract", "");
                String name = o.optString("name", "").trim(), addr = o.optString("address", "").trim();
                String tour = o.optString("tour", "").trim();
                String prev = num(o.opt("prev")), cur = num(o.opt("current"));
                String an = o.optString("anomaly", "").trim(), ann = o.optString("annotation", "").trim();
                String at = isoToLocal(o.optString("readAt", ""));
                Row r = MAP.get(key(meter));
                if (r == null && !contract.trim().isEmpty()) {
                    String ck = key(contract);
                    for (Row x : ROWS) {
                        String ct = !x.contrat.isEmpty() ? x.contrat : colValue(x, "CONTRAT*", "N CONTRAT*", "REF*");
                        if (ct != null && !ct.isEmpty() && key(ct).equals(ck)) {
                            r = x;
                            break;
                        }
                    }
                }
                if (r == null) {
                    r = new Row();
                    r.compteur = meter;
                    r.key = key(meter);
                    r.client = name;
                    r.contrat = contract.trim();
                    r.address = addr;
                    r.tournee = tour;
                    r.oldIdx = prev;
                    if (!cur.isEmpty()) {
                        r.newIdx = cur;
                        r.readAt = at.isEmpty() ? "?" : at;
                    }
                    if (!noAnomaly(an)) r.anomaly = an;
                    if (!noAnnotation(ann)) r.annotation = ann;
                    r.added = "RV2 " + new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(new java.util.Date());
                    r.note = "ajoute depuis Smart RV2";
                    int pos = -1;
                    String pm = o.optString("prevMeter", "").trim();
                    if (!pm.isEmpty()) {
                        Row pr = MAP.get(key(pm));
                        if (pr != null) pos = ROWS.indexOf(pr);
                    }
                    if (pos >= 0) ROWS.add(pos + 1, r);
                    else ROWS.add(r);
                    MAP.put(r.key, r);
                    added++;
                    continue;
                }
                boolean ch = false;
                if (r.client.isEmpty() && !name.isEmpty() && nameOf(r).isEmpty()) { r.client = name; ch = true; }
                if (r.address.isEmpty() && !addr.isEmpty() && addressOf(r).isEmpty()) { r.address = addr; ch = true; }
                if (r.tournee.isEmpty() && !tour.isEmpty() && tourneeOf(r).isEmpty()) { r.tournee = tour; ch = true; }
                if (r.oldIdx.isEmpty() && !prev.isEmpty()) { r.oldIdx = prev; ch = true; }
                else if (!prev.isEmpty() && !sameNum(r.oldIdx, prev)) {
                    // Smart RV2 = reference : l'ancien index corrige dans RV2 s'impose ici aussi (trace dans la note).
                    String tg = "ancien index corrige d'apres RV2 (avant: " + r.oldIdx.trim() + ")";
                    r.note = (r.note.isEmpty() ? "" : r.note + " | ") + tg;
                    r.oldIdx = prev; ch = true; conflicts++;
                }
                if (r.status != SENT) {
                    if (!cur.isEmpty()) {
                        if (r.newIdx.isEmpty()) {
                            r.newIdx = cur;
                            r.readAt = at.isEmpty() ? "?" : at;
                            if (!noAnomaly(an) && noAnomaly(r.anomaly)) r.anomaly = an;
                            if (!noAnnotation(ann) && noAnnotation(r.annotation)) r.annotation = ann;
                            ch = true;
                        } else if (!sameNum(r.newIdx, cur)) {
                            // Smart RV2 = reference de l'inventaire : sa valeur remplace celle d'ici (trace dans la note).
                            r.note = (r.note.isEmpty() ? "" : r.note + " | ") + "corrige d'apres RV2 (avant: " + r.newIdx.trim() + ")";
                            r.newIdx = cur;
                            r.readAt = at.isEmpty() ? "?" : at;
                            if (r.status == SIM) r.status = NEW;
                            ch = true;
                            conflicts++;
                        }
                    }
                } else if (!cur.isEmpty() && !sameNum(r.newIdx, cur)) {
                    // Ligne deja envoyee mais fausse par rapport a RV2 (reference): corrigee et remise "a renvoyer".
                    r.note = (r.note.isEmpty() ? "" : r.note + " | ") + "deja envoye (avant: " + r.newIdx.trim() + ") - corrige d'apres RV2, a renvoyer";
                    r.newIdx = cur;
                    r.readAt = at.isEmpty() ? "?" : at;
                    r.status = NEW;
                    ch = true;
                    conflicts++;
                }
                if (ch) updated++;
            } catch (Throwable ignored) {
            }
        }
        return new int[]{added, updated, conflicts};
    }

    /**
     * ALIGNEMENT SUR SMART RV2 (reference): apres cet appel, le « nouvel index » de chaque ligne est EXACTEMENT celui de RV2
     * (vide si RV2 n'a pas de lecture, y compris pour une ligne absente de RV2). Ne touche ni photos, ni anomalies,
     * ni annotations. Une ligne envoyee/simulee dont l'index change repasse a « pas encore vu ».
     * Appeler seulement apres une copie de sauvegarde complete.
     * @return {alignes (index pose ou modifie), vides (index supprime)}
     */
    public static synchronized int[] mirrorIdx(org.json.JSONArray items) {
        java.util.HashMap<String, String> curBy = new java.util.HashMap<>(), curByContract = new java.util.HashMap<>();
        java.util.HashMap<String, String> atBy = new java.util.HashMap<>(), atByContract = new java.util.HashMap<>();
        for (int i = 0; i < items.length(); i++) {
            org.json.JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String meter = o.optString("meter", "").trim();
            String cur = num(o.opt("current"));
            String at = isoToLocal(o.optString("readAt", ""));
            if (!meter.isEmpty()) {
                curBy.put(key(meter), cur);
                atBy.put(key(meter), at);
            }
            String ct = o.optString("contract", "").trim();
            if (!ct.isEmpty()) {
                curByContract.put(key(ct), cur);
                atByContract.put(key(ct), at);
            }
        }
        int aligned = 0, cleared = 0;
        for (Row r : ROWS) {
            String want = curBy.get(r.key), at = atBy.get(r.key);
            if (want == null) {
                String ct = !r.contrat.isEmpty() ? r.contrat : colValue(r, "CONTRAT*", "N CONTRAT*", "REF*");
                if (ct != null && !ct.trim().isEmpty()) {
                    want = curByContract.get(key(ct));
                    at = atByContract.get(key(ct));
                }
            }
            if (want == null) want = "";
            String have = r.newIdx == null ? "" : r.newIdx.trim();
            if (have.equals(want)) continue;
            r.newIdx = want;
            if (want.isEmpty()) {
                r.readAt = "";
                cleared++;
            } else {
                r.readAt = (at == null || at.isEmpty()) ? "?" : at;
                aligned++;
            }
            if (r.status == SENT || r.status == SIM) r.status = NEW;
        }
        return new int[]{aligned, cleared};
    }

    /** Cycle (YYYY-MM) d'une date ISO: a partir du jour 'cut' du mois on est dans le cycle de ce mois, avant dans celui du mois precedent. */
    public static String cycleOf(String iso, int cut) {
        try {
            if (iso == null || iso.length() < 10) return "";
            int y = Integer.parseInt(iso.substring(0, 4)), m = Integer.parseInt(iso.substring(5, 7)),
                    d = Integer.parseInt(iso.substring(8, 10));
            if (d < cut) {
                m--;
                if (m == 0) {
                    m = 12;
                    y--;
                }
            }
            return String.format(java.util.Locale.ROOT, "%04d-%02d", y, m);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Met la ligne r juste apres la ligne `after` (la retire d'abord de son ancienne place) et la reference. */
    public static synchronized boolean insertAfter(Row r, Row after) {
        if (r == null || after == null || r == after) return false;
        ROWS.remove(r);
        int to = ROWS.indexOf(after);
        if (to < 0) return false;
        ROWS.add(to + 1, r);
        MAP.put(r.key, r);
        return true;
    }

    /** Vide le tableau (apres archivage d'un cycle). */
    public static synchronized void resetTable() {
        ROWS.clear();
        MAP.clear();
    }

    /** Noms des vraies photos (.jpg) du compteur; "PHOTO PRISE" et autres marques ne comptent pas. */
    public static java.util.ArrayList<String> photoNames(Row r) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (r == null || r.photos == null) return out;
        for (String p : r.photos.split(";")) {
            String n = p.trim();
            if (n.toLowerCase().endsWith(".jpg")) out.add(n);
        }
        return out;
    }

    public static boolean hasPhoto(Row r) {
        return !photoNames(r).isEmpty();
    }

    /** Supprime les fichiers photo du compteur (galerie) et les oublie dans le tableau. */
    public static void deletePhotos(android.content.Context c, Row r) {
        for (String n : photoNames(r)) deletePhotoFile(c, n);
        removePhotoNames(r, null);
    }

    public static void deletePhotoFile(android.content.Context c, String name) {
        CleanPhotos.delete(c, name);
        try {
            c.getContentResolver().delete(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    android.provider.MediaStore.Images.Media.DISPLAY_NAME + "=?", new String[]{name});
        } catch (Throwable ignored) {
        }
    }

    /** Retire un nom (ou tous les .jpg si name == null) de la liste des photos du compteur. */
    public static void removePhotoNames(Row r, String name) {
        StringBuilder sb = new StringBuilder();
        for (String p : r.photos.split(";")) {
            String n = p.trim();
            if (n.isEmpty()) continue;
            if (name == null ? n.toLowerCase().endsWith(".jpg") : n.equals(name)) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(n);
        }
        r.photos = sb.toString();
    }

    public static void resetStatuses() {
        for (int i = ROWS.size() - 1; i >= 0; i--) {
            Row r = ROWS.get(i);
            if (r.status == UNLISTED) continue;
            if (r.extra) {
                MAP.remove(r.key);
                ROWS.remove(i);
            } else {
                r.status = NEW;
                r.note = "";
                r.photos = "";
            }
        }
    }

    public static int[] counts() {
        int[] c = new int[10];
        for (Row r : ROWS) c[r.status]++;
        return c;
    }

    /** Marque dans la note: compteur du tableau absent de l'application d'origine, a transmettre a la main. */
    public static final String OFFAPP = "\u2709 A TRANSMETTRE";

    public static boolean isOffApp(Row r) {
        return r.status == UNLISTED || (r.note != null && r.note.startsWith(OFFAPP));
    }

    public static int countOffApp() {
        int n = 0;
        for (Row r : ROWS) if (isOffApp(r)) n++;
        return n;
    }

    public static int count(int status) {
        int n = 0;
        for (Row r : ROWS) if (r.status == status) n++;
        return n;
    }

    public static String statusLabel(int s) {
        switch (s) {
            case SIM: return "Simule";
            case SENT: return "Envoye";
            case EXTRA: return "Absent du tableau";
            case NODATA: return "Sans donnee";
            case PHOTO: return "Photo requise";
            case SUSPECT: return "Index suspect";
            case UNKNOWN: return "Choix inconnu";
            case ERROR: return "Erreur";
            case UNLISTED: return "Non r\u00E9pertori\u00E9";
            default: return "Non vu";
        }
    }

    // ---------- Import ----------

    private static int colOf(String[] header, String... names) {
        for (int i = 0; i < header.length; i++) {
            String n = norm(header[i]);
            for (String want : names) {
                if (want.endsWith("*")) {
                    if (n.startsWith(want.substring(0, want.length() - 1))) return i;
                } else if (n.equals(want)) {
                    return i;
                }
            }
        }
        return -1;
    }

    public static String lastReport = "";

    private static String cName(String[] head, int c) {
        return c < 0 || c >= head.length ? "INTROUVABLE" : "'" + (head[c] == null ? "" : head[c].trim()) + "'";
    }

    private static String cell(String[] row, int c) {
        if (c < 0 || c >= row.length || row[c] == null) return "";
        return row[c].trim();
    }

    // ---------- Liste "A realiser" (lue dans l'application d'origine) ----------

    public static final class Todo {
        public String key = "", ig = "", meter = "", contract = "", name = "", phone = "",
                address = "", days = "", tournee = "", detail = "";
    }

    public static final java.util.concurrent.ConcurrentHashMap<String, Todo> TODO =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final java.util.regex.Pattern PHONE = java.util.regex.Pattern.compile(
            "^\\D{0,14}((?:\\+?212|0)[\\s.-]?[5-7](?:[\\s.-]?\\d){8})$");

    /** Numero de telephone marocain contenu dans un texte court (ex. "Tel : 06 60 99 55 97"), sinon "". */
    public static String phoneOf(String s) {
        if (s == null) return "";
        java.util.regex.Matcher m = PHONE.matcher(s.trim());
        return m.matches() ? m.group(1).replaceAll("[^0-9+]", "") : "";
    }

    /**
     * Carte de la liste "A realiser": lignes dans l'ordre IG, compteur, contrat, nom, [telephone], adresse,
     * puis "Nombre de jours : N" (la ligne d'indice j). Retourne null si la carte est incomplete.
     */
    public static Todo parseTodoCard(List<String> t, int j) {
        if (j < 5 || j >= t.size()) return null;
        String addr = t.get(j - 1).trim();
        int k = j - 2;
        String phone = phoneOf(t.get(k));
        if (!phone.isEmpty()) k--;
        if (k < 3) return null;
        String name = t.get(k).trim();
        String contract = t.get(k - 1).trim();
        String meter = t.get(k - 2).trim();
        String ig = t.get(k - 3).trim();
        if (contract.matches("[\\d\\s.,]{1,14}")) contract = contract.replaceAll("\\D", "");
        if (!ig.matches("\\d{9,}.*") || !contract.matches("\\d{3,10}") || meter.isEmpty()) return null;
        Todo c = new Todo();
        c.key = key(meter);
        if (c.key.isEmpty()) return null;
        c.meter = meter;
        c.ig = ig;
        c.contract = contract;
        c.name = name;
        c.phone = phone;
        c.address = addr;
        c.days = t.get(j).replaceAll("\\D", "");
        c.tournee = ig.substring(0, 7);
        return c;
    }

    /** Completer une fiche avec ce qui est lu sur son ecran de detail (nom, adresse, telephone). */
    public static void parseTodoDetail(List<String> dt, Todo c) {
        for (int i = 0; i < dt.size(); i++) {
            String x = dt.get(i) == null ? "" : dt.get(i).trim();
            String lx = x.toLowerCase(Locale.ROOT);
            if (lx.equals("nom") && i + 1 < dt.size()) {
                String v = dt.get(i + 1).trim();
                if (!v.isEmpty() && c.name.isEmpty()) c.name = v;
            } else if (lx.equals("adresse") && i + 1 < dt.size()) {
                String v = dt.get(i + 1).trim();
                if (!v.isEmpty()) c.address = v; // l'adresse de la fiche fait foi
            }
            if (c.phone.isEmpty()) c.phone = phoneOf(x);
        }
        c.detail = "oui";
    }

    /** Complete le tableau (contrat, nom, adresse vides) avec ce qui a ete lu dans la liste "A realiser". */
    public static int fillFromTodo() {
        int n = 0;
        for (Todo t : TODO.values()) {
            Row r = MAP.get(t.key);
            if (r == null) continue;
            boolean ch = false;
            if (contractOf(r).isEmpty() && !t.contract.isEmpty()) {
                r.contrat = t.contract;
                ch = true;
            }
            if (nameOf(r).isEmpty() && !t.name.isEmpty()) {
                r.client = t.name;
                ch = true;
            }
            if (addressOf(r).isEmpty() && !t.address.isEmpty()) {
                r.address = t.address;
                ch = true;
            }
            if (ch) n++;
        }
        return n;
    }

    public static synchronized void saveTodo(File f) {
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new java.io.BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"), 65536)) {
            for (Todo c : TODO.values()) {
                w.write(clean(c.key) + "\t" + clean(c.ig) + "\t" + clean(c.meter) + "\t" + clean(c.contract) + "\t"
                        + clean(c.name) + "\t" + clean(c.phone) + "\t" + clean(c.address) + "\t" + clean(c.days)
                        + "\t" + clean(c.tournee) + "\t" + clean(c.detail) + "\n");
            }
            w.flush();
            w.close();
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Exception ignored) {
        }
    }

    public static void loadTodo(File f) {
        if (!f.exists() || !TODO.isEmpty()) return;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 9) continue;
                Todo c = new Todo();
                c.key = p[0]; c.ig = p[1]; c.meter = p[2]; c.contract = p[3]; c.name = p[4];
                c.phone = p[5]; c.address = p[6]; c.days = p[7]; c.tournee = p[8];
                if (p.length > 9) c.detail = p[9];
                if (!c.key.isEmpty()) TODO.put(c.key, c);
            }
        } catch (Exception ignored) {
        }
    }

    /** Restaure la liste "A realiser" depuis la feuille exportee. */
    private static int importTodoSheet(List<String[]> rows, int h, String[] head, int cMeter) {
        int cTour = colOf(head, "TOURNEE*"), cCon = colOf(head, "CONTRAT*", "N CONTRAT*");
        int cName = colOf(head, "CLIENT*", "NOM*"), cTel = colOf(head, "TELEPHONE*");
        int cAdr = colOf(head, "ADRESSE*"), cIg = colOf(head, "IG*"), cDays = colOf(head, "JOURS*");
        int n = 0;
        for (int i = h + 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String meter = cell(row, cMeter);
            String k = key(meter);
            if (k.isEmpty()) continue;
            Todo c = new Todo();
            c.key = k;
            c.meter = meter;
            c.tournee = cell(row, cTour);
            c.contract = cell(row, cCon);
            c.name = cell(row, cName);
            c.phone = cell(row, cTel);
            c.address = cell(row, cAdr);
            c.ig = cell(row, cIg);
            c.days = cell(row, cDays);
            c.detail = c.phone.isEmpty() ? "" : "oui";
            TODO.put(k, c);
            n++;
        }
        if (n == 0) throw new IllegalStateException("Aucune ligne dans la feuille");
        lastWasClosed = true; // meme traitement que les lectures: le tableau n'est pas remplace
        lastDup = 0;
        lastReport = n + " interventions a realiser restaurees (contrat, telephone, adresse)";
        return n;
    }

    public static boolean lastWasClosed = false;

    /** Statut a partir de son libelle exporte (accents et casse ignores). */
    private static int statusFromLabel(String label) {
        String n = norm(label);
        for (int i = 0; i <= UNLISTED; i++) if (norm(statusLabel(i)).equals(n)) return i;
        return NEW;
    }

    /** Restaure les lectures de l'application (feuille exportee \u00AB Lectures de l'application \u00BB). */
    private static int importClosedSheet(List<String[]> rows, int h, String[] head, int cMeter) {
        int cTour = colOf(head, "TOURNEE*"), cRef = colOf(head, "REFERENCE*"), cCli = colOf(head, "CLIENT");
        int cAdr = colOf(head, "ADRESSE*"), cDate = colOf(head, "DATE HEURE");
        int cNew = colOf(head, "NOUVEL INDEX*"), cCons = colOf(head, "CONSOMMATION*");
        int cDays = colOf(head, "JOURS"), cCtl = colOf(head, "CONTROLE");
        int n = 0;
        for (int i = h + 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            String meter = cell(row, cMeter);
            String ref = cell(row, cRef);
            String k = key(meter.isEmpty() ? ref : meter);
            if (k.isEmpty()) continue;
            Closed c = new Closed();
            c.key = k;
            c.meter = meter;
            c.ref = ref;
            c.name = cell(row, cCli);
            c.address = cell(row, cAdr);
            c.date = cell(row, cDate);
            c.idx = cleanNumber(cell(row, cNew));
            c.conso = cleanNumber(cell(row, cCons));
            c.days = cell(row, cDays);
            c.tournee = cell(row, cTour);
            c.note = cell(row, cCtl);
            CLOSED.put(k, c);
            n++;
        }
        if (n == 0) throw new IllegalStateException("Aucune lecture dans la feuille");
        lastWasClosed = true;
        lastDup = 0;
        lastReport = n + " lectures de l'application restaurees (consommations, analyse)";
        return n;
    }

    /** Remplace le tableau par le contenu des feuilles. Retourne le nombre de lignes. */
    public static int importSheets(List<List<String[]>> sheets) throws Exception {
        lastWasClosed = false;
        // passe 0: feuille qui porte les colonnes d'index (le releve SmartRV); passe 1: ancien comportement
        for (int pass = 0; pass < 2; pass++)
        for (List<String[]> rows : sheets) {
            for (int h = 0; h < rows.size() && h < 30; h++) {
                String[] head = rows.get(h);
                int cCompteur = colOf(head, "N COMPTEUR", "COMPTEUR", "NUM COMPTEUR", "N COMPTEUR*", "NUMERO COMPTEUR*", "NUM COMPTEUR*");
                if (cCompteur < 0) continue;
                int cNew = colOf(head, "NOUVEL INDEX*", "NOUVEAU INDEX*", "INDEX NOUVEAU*",
                        "INDEX NOUVEL*", "INDEX ACTUEL*", "INDEX RELEVE*", "NEW INDEX*", "NOUV INDEX*");
                int cOld = colOf(head, "ANCIEN INDEX*", "INDEX ANCIEN*", "ANC INDEX*",
                        "INDEX PRECEDENT*", "DERNIER INDEX*", "OLD INDEX*", "PREV INDEX*",
                        "ENCIEN INDEX*", "ANSIEN INDEX*", "ANCIN INDEX*", "ANCIAN INDEX*");
                if (pass == 0 && cOld < 0 && cNew < 0) continue;
                // un releve SmartRV contient aussi "Telephone": avec des colonnes d'index ce n'est PAS la liste a realiser
                if (cOld < 0 && cNew < 0 && colOf(head, "TELEPHONE*") >= 0 && colOf(head, "STATUT") < 0 && colOf(head, "CONTROLE") < 0) {
                    return importTodoSheet(rows, h, head, cCompteur);
                }
                if (colOf(head, "CONTROLE") >= 0 && colOf(head, "JOURS") >= 0
                        && colOf(head, "DATE HEURE") >= 0 && colOf(head, "STATUT") < 0) {
                    return importClosedSheet(rows, h, head, cCompteur);
                }
                int cSt = colOf(head, "STATUT");
                int cNote = cSt < 0 ? -1 : colOf(head, "NOTE");
                int cPh = cSt < 0 ? -1 : colOf(head, "PHOTO*");
                int cAno = colOf(head, "ANOMALIE");
                int cAnn = colOf(head, "ANNOTATION");
                int cCli = colOf(head, "CLIENT", "NOM DU CLIENT*", "NOM CLIENT*", "NOM*");
                int cCon = colOf(head, "N CLIENT*", "N CONTRAT*", "NUM CONTRAT*", "CONTRAT*");
                String[] newHeads = new String[head.length];
                for (int j = 0; j < head.length; j++) newHeads[j] = head[j] == null ? "" : head[j].trim();
                ArrayList<Row> tmpRows = new ArrayList<>();
                HashMap<String, Row> tmpMap = new HashMap<>();
                int dup = 0;
                for (int i = h + 1; i < rows.size(); i++) {
                    String[] row = rows.get(i);
                    String comp = cell(row, cCompteur);
                    String k = key(comp);
                    if (k.isEmpty()) continue;
                    if (tmpMap.containsKey(k)) {
                        dup++;
                        continue;
                    }
                    Row r = new Row();
                    r.compteur = comp;
                    r.key = k;
                    r.client = cell(row, cCli);
                    r.contrat = cell(row, cCon);
                    r.oldIdx = cleanNumber(cell(row, cOld));
                    r.newIdx = cleanNumber(cell(row, cNew));
                    r.anomaly = cell(row, cAno);
                    r.annotation = cell(row, cAnn);
                    if (cSt >= 0) {
                        String stTxt = cell(row, cSt);
                        int dash = stTxt.indexOf(" \u2013 ");
                        if (dash >= 0) {
                            r.warn = "compteur different";
                            stTxt = stTxt.substring(0, dash);
                        }
                        r.status = statusFromLabel(stTxt);
                        r.extra = r.status == EXTRA;
                        r.note = cell(row, cNote);
                        r.photos = cell(row, cPh);
                        if (r.status == UNLISTED) r.added = "import";
                    }
                    // Un "Nouvel index" dans le fichier n'est PAS un envoi: la ligne reste "pas encore vu" et l'automatique
                    // la traite. Seule la colonne Statut (fichier exporte par l'application) peut dire "envoye".
                    repairImportOnlySent(r);
                    if (!r.newIdx.isEmpty() && r.status == NEW) r.readAt = "?";
                    r.cols = new String[row.length];
                    for (int j = 0; j < row.length; j++) r.cols[j] = row[j] == null ? "" : row[j].trim();
                    tmpRows.add(r);
                    tmpMap.put(k, r);
                }
                if (tmpRows.isEmpty()) throw new Exception("Aucune ligne apres l'en-tete");
                StringBuilder rp = new StringBuilder();
                rp.append("Colonnes: compteur=").append(cName(head, cCompteur))
                        .append(" | ancien=").append(cName(head, cOld))
                        .append(" | nouvel=").append(cName(head, cNew))
                        .append(" | client=").append(cName(head, cCli))
                        .append(" | contrat=").append(cName(head, cCon))
                        .append(" | anomalie=").append(cName(head, cAno));
                Row r0 = tmpRows.get(0);
                rp.append("\n1er compteur: ").append(r0.compteur).append(" ancien=[").append(r0.oldIdx)
                        .append("] nouvel=[").append(r0.newIdx).append("]");
                if (cOld < 0 || cNew < 0) {
                    rp.append("\nATTENTION: colonne(s) introuvable(s). En-tetes du fichier: ");
                    for (int j = 0; j < head.length && j < 30; j++) {
                        rp.append(j > 0 ? " ; " : "").append(head[j] == null ? "" : head[j].trim());
                    }
                }
                lastReport = rp.toString();
                // les compteurs non repertories ajoutes a la main survivent a un nouvel import
                ArrayList<Row> keep = new ArrayList<>();
                for (Row u : ROWS) if (u.status == UNLISTED && !tmpMap.containsKey(u.key)) keep.add(u);
                for (Row u : keep) {
                    tmpRows.add(u);
                    tmpMap.put(u.key, u);
                }
                // un nouvel import ne doit pas effacer les releves deja saisis: meme compteur (contrat d'abord) ET meme
                // ancien index => meme periode, on reporte le resultat. Un autre ancien index = nouveau mois: rien n'est reporte.
                HashMap<String, Row> prevByContract = new HashMap<>();
                for (Row o : ROWS) if (!o.contrat.trim().isEmpty()) prevByContract.put(o.contrat.trim(), o);
                int kept = 0;
                for (Row nr : tmpRows) {
                    if (nr.status == UNLISTED) continue;
                    Row o = nr.contrat.trim().isEmpty() ? null : prevByContract.get(nr.contrat.trim());
                    if (o == null) o = MAP.get(nr.key);
                    if (o == null || o.status == UNLISTED) continue;
                    boolean had = !o.newIdx.isEmpty() || o.status != NEW;
                    if (!had || !nr.newIdx.isEmpty() || !nr.status_isNew()) continue;
                    if (!o.oldIdx.trim().equals(nr.oldIdx.trim())) continue;
                    nr.newIdx = o.newIdx;
                    nr.status = o.status;
                    nr.note = o.note;
                    nr.photos = o.photos;
                    nr.readAt = o.readAt;
                    if (noAnomaly(nr.anomaly)) nr.anomaly = o.anomaly;
                    if (noAnnotation(nr.annotation)) nr.annotation = o.annotation;
                    kept++;
                }
                if (kept > 0) lastReport = lastReport + "\n" + kept + " relevé(s) déjà saisi(s) conservé(s) (même contrat, même ancien index)";
                synchronized (Meters.class) {   // jamais une ecriture du tableau entre clear et addAll
                    HEADS = newHeads;
                    ROWS.clear();
                    MAP.clear();
                    ROWS.addAll(tmpRows);
                    MAP.putAll(tmpMap);
                    rebuildAlias();
                    unreadableFile = null;
                }
                lastDup = dup;
                return ROWS.size();
            }
        }
        throw new Exception("Colonne 'N° Compteur' introuvable");
    }

    // ---------- Sauvegarde ----------

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static String joinCells(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; a != null && i < a.length; i++) {
            if (i > 0) sb.append('\u0001');
            sb.append(clean(a[i]).replace('\u0001', ' '));
        }
        return sb.toString();
    }

    private static String[] splitCells(String s) {
        if (s == null || s.isEmpty()) return new String[0];
        return s.split("\u0001", -1);
    }

    static final String IMPORT_ONLY_NOTE = "relev\u00E9 d\u00E9j\u00E0 pr\u00E9sent dans le fichier import\u00E9";

    /**
     * Ligne marquee "envoye" par le seul import: on la remet a traiter. Un vrai envoi remplace toute la note; la
     * synchronisation RV2 ou l'ecran Localisation ne font qu'y AJOUTER du texte apres " | " (conserve ici).
     */
    static void repairImportOnlySent(Row r) {
        if (r.status != SENT || r.note == null) return;
        if (r.note.equals(IMPORT_ONLY_NOTE)) r.note = "";
        else if (r.note.startsWith(IMPORT_ONLY_NOTE + " | ")) r.note = r.note.substring(IMPORT_ONLY_NOTE.length() + 3);
        else return;
        r.status = NEW;
    }

    /**
     * Index que l'automatique doit saisir: le nouvel index, sinon l'ancien pour un local inhabite (y compris les
     * autres orthographes du code). "" = rien a envoyer.
     */
    static String indexToSend(Row r) {
        if (!r.newIdx.isEmpty()) return r.newIdx;
        return isInhabiteCode(r.annotation) ? r.oldIdx : "";
    }

    /** Tableau dont la derniere lecture a echoue: on ne l'ecrase pas tant qu'il n'a pas ete relu. */
    static volatile String unreadableFile = null;

    public static synchronized boolean save(File f) {
        if (f.getAbsolutePath().equals(unreadableFile)) return false;
        File tmp = new File(f.getPath() + ".tmp");
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
            try (java.io.FileOutputStream fos = new FileOutputStream(tmp);
                 Writer w = new java.io.BufferedWriter(new OutputStreamWriter(fos, "UTF-8"), 65536)) {
                w.write("#H\t" + joinCells(HEADS) + "\n");
                w.write("#T\t" + clean(lastTournee) + "\n");
                String stamp = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.FRANCE)
                        .format(new java.util.Date());
                for (Row r : ROWS) {
                    if (r.newIdx == null || r.newIdx.isEmpty()) r.readAt = "";
                    else if (r.readAt == null || r.readAt.isEmpty()) {
                        r.readAt = colValue(r, "DATE HEURE*").isEmpty() ? stamp : "?";
                    }
                    w.write(clean(r.compteur) + "\t" + clean(r.client) + "\t" + clean(r.contrat) + "\t"
                            + clean(r.oldIdx) + "\t" + clean(r.newIdx) + "\t" + clean(r.anomaly) + "\t"
                            + clean(r.annotation) + "\t" + r.status + "\t" + clean(r.note) + "\t"
                            + (r.extra ? "1" : "0") + "\t" + joinCells(r.cols) + "\t" + clean(r.warn) + "\t"
                            + clean(r.tournee) + "\t" + clean(r.added) + "\t" + clean(r.photos) + "\t"
                            + clean(r.address) + "\t" + clean(r.readAt) + "\n");
                }
                w.flush();
                fos.getFD().sync();
            }
            try {
                java.nio.file.Files.move(tmp.toPath(), f.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.io.IOException e) {
                java.nio.file.Files.move(tmp.toPath(), f.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return f.isFile() && f.length() > 0;
        } catch (Exception e) {
            try { tmp.delete(); } catch (Throwable ignored) { }
            return false;
        }
    }

    public static synchronized void load(File f) {
        if (!f.exists()) {
            ROWS.clear();
            MAP.clear();
            return;
        }
        ArrayList<Row> tmpRows = new ArrayList<>();
        HashMap<String, Row> tmpMap = new HashMap<>();
        String[] newHeads = new String[0];
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length >= 2 && p[0].equals("#H")) {
                    newHeads = splitCells(p[1]);
                    continue;
                }
                if (p.length >= 2 && p[0].equals("#T")) {
                    lastTournee = p[1];
                    continue;
                }
                if (p.length < 10) continue;
                Row r = new Row();
                r.compteur = p[0];
                r.key = key(p[0]);
                r.client = p[1];
                r.contrat = p[2];
                r.oldIdx = p[3];
                r.newIdx = p[4];
                r.anomaly = p[5];
                r.annotation = p[6];
                try {
                    r.status = Integer.parseInt(p[7]);
                } catch (Exception e) {
                    r.status = NEW;
                }
                r.note = p[8];
                r.extra = "1".equals(p[9]);
                if (p.length > 10) r.cols = splitCells(p[10]);
                if (p.length > 11) r.warn = p[11];
                if (p.length > 12) r.tournee = p[12];
                if (p.length > 13) r.added = p[13];
                if (p.length > 14) r.photos = p[14];
                if (p.length > 15) r.address = p[15];
                if (p.length > 16) r.readAt = p[16];
                else if (!r.newIdx.isEmpty()) r.readAt = "?"; // ancien fichier: heure inconnue, on n'invente rien
                repairImportOnlySent(r);
                tmpRows.add(r);
                tmpMap.put(r.key, r);
            }
        } catch (Exception e) {
            // lecture incomplete: garder la memoire actuelle, proteger le fichier et en garder une copie
            unreadableFile = f.getAbsolutePath();
            try {
                if (f.isFile()) java.nio.file.Files.copy(f.toPath(), new File(f.getPath() + ".illisible").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) {
            }
            return;
        }
        unreadableFile = null;
        HEADS = newHeads;
        ROWS.clear();
        MAP.clear();
        ROWS.addAll(tmpRows);
        MAP.putAll(tmpMap);
        rebuildAlias();
    }

    /** Valeur d'une colonne du fichier d'origine, retrouvee par son en-tete (noms avec * = debut). */
    /** En-tetes normalises, calcules une seule fois par jeu d'en-tetes (norm() est couteux: regex + Normalizer). */
    private static final class HeadNorm {
        final String[] src;
        final String[] norm;

        HeadNorm(String[] src) {
            this.src = src;
            this.norm = new String[src.length];
            for (int i = 0; i < src.length; i++) norm[i] = norm(src[i]);
        }
    }

    private static volatile HeadNorm headNorm = null;

    private static String[] normHeads() {
        String[] h = HEADS;
        HeadNorm c = headNorm;
        if (c == null || c.src != h) {
            c = new HeadNorm(h);
            headNorm = c;
        }
        return c.norm;
    }

    public static String colValue(Row r, String... names) {
        if (r == null || r.cols == null) return "";
        String[] hn = normHeads();
        for (String want : names) {
            boolean star = want.endsWith("*");
            String pre = star ? want.substring(0, want.length() - 1) : want;
            for (int i = 0; i < hn.length && i < r.cols.length; i++) {
                String n = hn[i];
                boolean ok = star ? n.startsWith(pre) : n.equals(pre);
                if (ok && r.cols[i] != null && !r.cols[i].trim().isEmpty()) return r.cols[i].trim();
            }
        }
        return "";
    }

    public static String nameOf(Row r) {
        if (!r.client.isEmpty()) return r.client;
        return colValue(r, "NOM*", "CLIENT*", "TITULAIRE*", "ABONNE*", "RAISON*");
    }

    public static String addressOf(Row r) {
        String a = colValue(r, "ADRESSE*", "ADR*", "RUE*", "LIEU*", "LOCALISATION*");
        return a.isEmpty() ? r.address : a;
    }

    /** Coordonnees GPS {latitude, longitude} lues dans la colonne GPS du fichier, ou null. */
    public static String[] gpsOf(Row r) {
        try {
            String[] o = r == null ? null : GpsTrack.override(r.key);
            if (o != null) return o;
        } catch (Throwable ignored) {
        }
        return gpsOfTable(r);
    }

    /** Point GPS du fichier importe, sans les points releves sur le terrain. */
    public static String[] gpsOfTable(Row r) {
        String g = colValue(r, "GPS*", "COORD*", "POSITION*");
        if (g.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(-?\\d{1,3}(?:[.,]\\d+)?)\\s*[,; ]\\s*(-?\\d{1,3}(?:[.,]\\d+)?)").matcher(g);
        if (!m.find()) return null;
        String a = m.group(1).replace(',', '.'), b = m.group(2).replace(',', '.');
        try {
            double la = Double.parseDouble(a), lo = Double.parseDouble(b);
            if (Math.abs(la) > 90 || Math.abs(lo) > 180 || (la == 0 && lo == 0)) return null;
        } catch (Exception e) {
            return null;
        }
        return new String[]{a, b};
    }

    private static java.util.HashSet<String> tokens(String s) {
        java.util.HashSet<String> t = new java.util.HashSet<>();
        for (String w : norm(s).split(" ")) if (w.length() > 0) t.add(w);
        return t;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Row, Object[]> TOK =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Mots du nom du client pour une ligne (mis en cache: le tableau peut avoir 6000+ lignes). */
    @SuppressWarnings("unchecked")
    private static java.util.HashSet<String> rowTokens(Row r) {
        String nm = nameOf(r);
        Object[] e = TOK.get(r);
        if (e != null && nm.equals(e[0])) return (java.util.HashSet<String>) e[1];
        java.util.HashSet<String> t = tokens(nm);
        TOK.put(r, new Object[]{nm, t});
        return t;
    }

    /** Version rapide: n'appelle pas nameOf() pour chaque ligne si les mots sont deja en cache. */
    @SuppressWarnings("unchecked")
    private static java.util.HashSet<String> rowTokensFast(Row r) {
        Object[] e = TOK.get(r);
        if (e != null) return (java.util.HashSet<String>) e[1];
        return rowTokens(r);
    }

    /** Prechauffe le cache des mots (a appeler en arriere-plan apres le chargement du tableau). */
    public static void prewarm() {
        try {
            for (Row r : ROWS) {
                if (!r.extra) rowTokens(r);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean sameTokens(java.util.HashSet<String> a, java.util.HashSet<String> b) {
        return !a.isEmpty() && a.equals(b);
    }

    private static double overlap(java.util.HashSet<String> a, java.util.HashSet<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int n = 0;
        for (String x : a) if (b.contains(x)) n++;
        return (double) n / Math.min(a.size(), b.size());
    }

    /** Cherche un compteur du tableau par nom du client (et adresse si plusieurs): compteur remplace. */
    public static Row findByName(String name, String addr) {
        if (name == null || name.trim().isEmpty()) return null;
        java.util.HashSet<String> tn = tokens(name);
        if (tn.size() < 2) return null;
        ArrayList<Row> cand = new ArrayList<>();
        for (Row r : ROWS) {
            if (r.extra) continue;
            if (sameTokens(tn, rowTokensFast(r))) cand.add(r);
        }
        if (cand.size() == 1) return cand.get(0);
        if (cand.size() > 1 && addr != null && !addr.trim().isEmpty()) {
            java.util.HashSet<String> ta = tokens(addr);
            ArrayList<Row> good = new ArrayList<>();
            for (Row r : cand) if (overlap(ta, tokens(addressOf(r))) >= 0.6) good.add(r);
            if (good.size() == 1) return good.get(0);
            return null;
        }
        if (!cand.isEmpty()) return null;
        // 2e passe, plus souple: au moins 2 mots communs et 75 % du plus petit nom, resultat unique
        // (nom de famille + prenom avec un mot en plus ou en moins), adresse compatible si elle est connue
        ArrayList<Row> soft = new ArrayList<>();
        java.util.HashSet<String> ta2 = (addr == null || addr.trim().isEmpty()) ? null : tokens(addr);
        for (Row r : ROWS) {
            if (r.extra) continue;
            java.util.HashSet<String> rt = rowTokensFast(r);
            int common = 0;
            for (String x : tn) if (rt.contains(x)) common++;
            if (common < 2 || (double) common / Math.min(tn.size(), rt.size()) < 0.75) continue;
            if (ta2 != null && !ta2.isEmpty()) {
                java.util.HashSet<String> ra = tokens(addressOf(r));
                if (!ra.isEmpty() && overlap(ta2, ra) < 0.5) continue;
            }
            soft.add(r);
            if (soft.size() > 1) return null;
        }
        return soft.size() == 1 ? soft.get(0) : null;
    }

    /**
     * Compteur remplace sur le terrain: l'application d'origine garde le contrat et l'adresse, seul le numero change.
     * Ligne dont le contrat est identique (chiffres), a condition qu'il n'y en ait qu'une seule. Sinon null.
     */
    public static Row findByContract(String contract) {
        String ct = digitsOnly(contract);
        if (ct.length() < 4) return null;
        Row hit = null;
        for (Row r : ROWS) {
            if (r.extra || r.status == UNLISTED) continue;
            if (digitsOnly(contractOf(r)).equals(ct)) {
                if (hit != null) return null;
                hit = r;
            }
        }
        return hit;
    }

    public static String contractOf(Row r) {
        if (!r.contrat.isEmpty()) return r.contrat;
        return colValue(r, "CONTRAT*", "N CONTRAT*", "POLICE*", "ABONNEMENT*");
    }

    private static String q(String s) {
        return "\"" + (s == null ? "" : s.replace("\"", "\"\"")) + "\"";
    }

    public static String csv() {
        StringBuilder sb = new StringBuilder("﻿");
        sb.append("Compteur;Client;Ancien index;Nouvel index;Anomalie;Annotation;Statut;Note\n");
        for (Row r : ROWS) {
            sb.append(q(r.compteur)).append(';').append(q(r.client)).append(';')
                    .append(q(r.oldIdx)).append(';').append(q(r.newIdx)).append(';')
                    .append(q(r.anomaly)).append(';').append(q(r.annotation)).append(';')
                    .append(q(statusLabel(r.status))).append(';').append(q(r.note)).append('\n');
        }
        return sb.toString();
    }
}
