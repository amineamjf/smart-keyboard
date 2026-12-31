package com.smartkeyboard.releve;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;

public class ScanService extends AccessibilityService {

    private static final String APP = "com.somei.smartmobility.srmrsk";
    private static final long POLL = 60;

    /** Vitesse: true = attentes reduites. Retombe sur la vitesse normale apres tout incident. */
    public static boolean fast = false;
    private int slowLeft = 0;

    /** Attente d'une etape anomalie/annotation: a la main (un seul compteur) la moitie, en groupe inchangee. */
    private long da(long ms) {
        return AutoPlan.anomalyWaitMs(autoRunning && !aSingle, ms);
    }

    private long d(long ms) {
        return (fast && slowLeft == 0) ? Math.max(80, ms * 45 / 100) : ms;
    }
    public static ScanService instance;
    public static boolean live = false;
    public static final ArrayList<String> DUMPS = new ArrayList<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean pending = false;
    private String last = "";
    private int steps = 0;
    private int phase = 0;
    private int backsDone = 0;
    private int contTries = 0;
    private long t0 = 0;
    private long lastTap = 0;
    private long backTime = 0;

    private boolean busy = false;
    private boolean stopFlag = false;
    private boolean subRetried = false;
    private int subKbTries = 0;
    private boolean subNudged = false;
    // --- ajouts: egalite avec l'ancien index, enregistrement, anomalie manuelle ---
    private Meters.Row subRowRef = null;
    private String subKey = "";
    private boolean subEqual = false;
    private boolean aSingle = false;
    private String aOvAnn = null;
    private int aAnRetry = 0;   // un seul 2e essai si la liste Annotation est ouverte mais le choix n'y est pas vu
    private String aOvAnom = null;
    private long holdT = 0;
    private String subValue = "";
    private String subMeter = "";
    private int subPhase = 0;
    private long subPhaseT = 0;

    private static final long PHOTO_DELAY_MS = 1000;
    private int photoPhase = 0;
    private long photoT = 0;
    private int photoCount = 0;
    private int camShots = 0;
    private boolean afterPhoto = false;
    private int photoTaps = 0;
    private long photoMsgSeen = 0;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        live = false;
        ensureLoaded(this);
        stopButton = new StopButton(this);
        handler.removeCallbacks(stopWatch);
        handler.post(stopWatch);
        try {
            registerReceiver(screenOff, new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF));
        } catch (Throwable ignored) {
        }
        try {
            android.content.IntentFilter sf = new android.content.IntentFilter();
            sf.addAction(android.content.Intent.ACTION_SCREEN_OFF);
            sf.addAction(android.content.Intent.ACTION_SCREEN_ON);
            sf.addAction(android.content.Intent.ACTION_USER_PRESENT);
            registerReceiver(screenState, sf);
        } catch (Throwable ignored) {
        }
        updateScreenHidden();
        try {
            FloatCards.reset();
            FloatCards.refresh();
        } catch (Throwable ignored) {
        }
    }

    /** 1 = l'application d'origine est au premier plan, 0 = une autre ecran/application, -1 = inconnu. */
    public int originalAppFront() {
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> ws = getWindows();
            if (ws == null) return -1;
            int res = -1;
            for (android.view.accessibility.AccessibilityWindowInfo w : ws) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                if (!w.isActive() && !w.isFocused()) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                CharSequence p = r.getPackageName();
                res = (p != null && APP.equals(p.toString())) ? 1 : 0;
                if (res == 1) break;
            }
            return res;
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        try {
            FloatCards.reset();
        } catch (Throwable ignored) {
        }
        instance = null;
        handler.removeCallbacks(stopWatch);
        if (stopButton != null) stopButton.show(false);
        try {
            unregisterReceiver(screenOff);
        } catch (Throwable ignored) {
        }
        try {
            unregisterReceiver(screenState);
        } catch (Throwable ignored) {
        }
        return super.onUnbind(intent);
    }

    private void add(String s, boolean isLog) {
        synchronized (DUMPS) {
            DUMPS.add(s);
            int count = 0;
            int max = isLog ? 30 : 3;
            for (int i = DUMPS.size() - 1; i >= 0; i--) {
                boolean l = DUMPS.get(i).startsWith("LOG");
                if (l == isLog) {
                    count++;
                    if (count > max) DUMPS.remove(i);
                }
            }
        }
    }

    public void logPublic(String s) {
        log(s);
    }

    private void log(String s) {
        long ms = SystemClock.uptimeMillis() - t0;
        add("LOG " + s + " (+" + ms + "ms)\n", true);
    }

    // ---------- Recherche ----------

    private boolean userSearch = false;
    private String camKey = "";
    private long camOpenT = 0;

    /** Note dans le tableau que ce compteur a une photo (pour s'en souvenir plus tard). */
    private void markPhoto(String key) {
        try {
            Meters.Row r = Meters.find(key);
            if (r == null) return;
            if (r.photos.isEmpty()) {
                r.photos = "PHOTO PRISE";
                saveTable(this);
                log("PHOTO notee pour " + key);
            }
        } catch (Exception ignored) {
        }
    }

    /** Suivi base: on rouvre nous-memes l'application d'origine; apres 12 s on le dit au lieu de rester muet. */
    private void searchAway(Runnable search, String pkg) {
        long now = SystemClock.uptimeMillis();
        if (awayT == 0) {
            awayT = now;
            log("autre appli " + pkg);
        }
        switch (AutoPlan.away(followDb, now - awayT, awayLaunches)) {
            case STOP_SILENT:
                return;
            case LAUNCH:
                awayLaunches++;
                try {
                    android.content.Intent li = getPackageManager().getLaunchIntentForPackage(APP);
                    if (li != null) {
                        li.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        startActivity(li);
                    }
                    log("SUIVI: application d'origine hors ecran, ouverture " + awayLaunches);
                } catch (Throwable t) {
                    log("SUIVI: ouverture de l'application impossible: " + t.getClass().getSimpleName());
                }
                break;
            case FAIL:
                if (autoRunning && !aSingle && aPhase == A_HOP) {
                    autoStop("STOP: ouvrez l'application d'origine puis relancez l'automatique");
                    toast("Ouvrez l'application d'origine puis relancez");
                    return;
                }
                if (gotoKey != null) gotoFail("application d'origine pas a l'ecran");
                return;
            default:
                break;
        }
        steps--;   // l'attente de l'application ne compte pas dans les pas de recherche
        handler.postDelayed(search, 500);
    }

    public void goSearch() {
        skipTrans = true;
        if (gotoKey == null) userSearch = true;   // recherche demandee par l'utilisateur
        steps = 0;
        phase = 0;
        backsDone = 0;
        contTries = 0;
        lastTap = 0;
        t0 = SystemClock.uptimeMillis();
        awayT = 0;
        awayLaunches = 0;
        log("Recherche demandee");
        handler.removeCallbacks(searchStep);
        handler.post(searchStep);
    }

    private final Runnable searchStep = new Runnable() {
        @Override
        public void run() {
            steps++;
            if (gotoKey != null && AutoPlan.followSearchExpired(followDb && following, SystemClock.uptimeMillis() - t0)) {
                log("SUIVI: recherche de " + gotoKey + " trop longue");
                gotoFail("delai de recherche depasse");
                return;
            }
            if (steps > 160) {
                log("abandon, delai depasse");
                if (followDb && gotoKey != null) gotoFail("delai de recherche depasse");
                return;
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                handler.postDelayed(searchStep, POLL);
                return;
            }
            String pkg = String.valueOf(root.getPackageName());
            if (!APP.equals(pkg)) {
                searchAway(this, pkg);
                return;
            }
            awayT = 0;
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo box = findId(root, "searchInput", 0);
            if (box != null && !gotoTabText.isEmpty() && !closedTabDone) {
                AccessibilityNodeInfo tab = findText(root, gotoTabText, 0);
                if (tab == null && gotoTabText.startsWith("Cl")) tab = findText(root, "Cloturee", 0);
                if (tab != null) {
                    boolean sel = false;
                    AccessibilityNodeInfo q = tab;
                    for (int up = 0; up < 4 && q != null && !sel; up++) {
                        sel = q.isSelected();
                        q = q.getParent();
                    }
                    if (sel || closedTabTaps >= 3) {
                        closedTabDone = true;
                        log("DERNIER: onglet Cloturee(s) " + (sel ? "actif" : "suppose actif apres 3 essais"));
                    } else if (now - closedTabT > 900) {
                        boolean tt = tapNode(tab);
                        boolean tc = clickUp(tab);
                        closedTabTaps++;
                        closedTabT = now;
                        log("DERNIER: onglet Cloturee(s) touche " + closedTabTaps + " (" + tt + "/" + tc + ")");
                        handler.postDelayed(searchStep, d(900));
                        return;
                    } else {
                        handler.postDelayed(searchStep, POLL);
                        return;
                    }
                } else if (closedTabTaps >= 3 || now - t0 > 6000) {
                    log("DERNIER: onglet introuvable (" + gotoTabText + ")");
                    gotoTabText = "";
                }
            }
            if (box != null) {
                box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                boolean ok = box.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                Bundle args = new Bundle();
                args.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                boolean cleared = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                log("champ recherche: clic=" + ok + ", vide=" + cleared);
                if (gotoKey != null) {
                    gotoPhase = 1;
                    gotoTries = 0;
                    gotoT = now;
                    handler.postDelayed(gotoStep, d(130));
                }
                return;
            }
            AccessibilityNodeInfo go = findText(root, "Continuer", 0);
            if (go != null) {
                if (contTries >= 1 && now - lastTap < 900) {
                    handler.postDelayed(searchStep, POLL);
                    return;
                }
                contTries++;
                lastTap = now;
                if (contTries == 1) {
                    Rect r = new Rect();
                    go.getBoundsInScreen(r);
                    boolean ok = tapAbs(r.centerX(), r.centerY());
                    log("Continuer: toucher " + r.toShortString() + " (" + ok + ")");
                } else if (contTries == 2) {
                    boolean ok = tap(0.649f, 0.560f);
                    log("Continuer: toucher position fixe (" + ok + ")");
                } else {
                    boolean ok = clickUp(go);
                    log("Continuer: clic direct (" + ok + ")");
                }
                handler.postDelayed(searchStep, 150);
                return;
            }
            if (phase == 0) {
                phase = 1;
                backsDone = 1;
                backTime = now;
                boolean ok = performGlobalAction(GLOBAL_ACTION_BACK);
                log("retour demande (" + ok + ")");
                handler.postDelayed(searchStep, POLL);
                return;
            }
            if (phase == 1) {
                boolean batch = autoRunning && !aSingle;
                if (backsDone < 2 && AutoPlan.secondBack(batch, now - backTime,
                        findId(root, "modelInputIdx", 0) != null)) {
                    backsDone = 2;
                    backTime = now;
                    boolean ok = performGlobalAction(GLOBAL_ACTION_BACK);
                    log("2e retour (" + ok + ")");
                    handler.postDelayed(searchStep, POLL);
                    return;
                }
                if (now - backTime > (batch ? 5000 : 2500)) {
                    phase = 2;
                    boolean ok = tap(0.649f, 0.560f);
                    log("rien trouve, toucher position fixe (" + ok + ")");
                    handler.postDelayed(searchStep, 300);
                    return;
                }
            }
            handler.postDelayed(searchStep, POLL);
        }
    };

    // ---------- Aller a un compteur du tableau (alerte du bandeau) ----------

    private String gotoKey = null;
    /** A executer (apres 0,7 s) quand le compteur demande est affiche; annule si la recherche echoue ou est arretee. */
    private Runnable afterGoto = null;

    private void gotoSucceeded() {
        Runnable r = afterGoto;
        afterGoto = null;
        if (r != null) handler.postDelayed(r, 700);
    }

    /**
     * Bouton "Continuer": va au prochain compteur a faire (apres le dernier saisi) dans l'application d'origine,
     * puis, si demande, lance l'automatique a partir de la. Renvoie un message (vide si tout va bien).
     */
    public String continueFromHere(final boolean autoStartAfter) {
        if (autoRunning || busy) return "Une automatisation est deja en cours";
        Meters.Row nxt = ResumePoint.next(Meters.ROWS, lastRow());
        if (nxt == null) return "Rien \u00E0 reprendre: tous les compteurs sont trait\u00E9s";
        afterGoto = autoStartAfter ? new Runnable() {
            @Override
            public void run() {
                if (!timeActive()) resumeChosen = true;   // "Continuer" a deja choisi le compteur
                startAuto(false);
            }
        } : null;
        gotoMeter(nxt.key);
        return "";
    }

    // ---------- Suivre l'ordre de la base / deplacer un compteur ----------

    public static boolean followDb = true;
    /** Suivi de la base a la main, fixe et sans reglage (30/12): retour a la base apres chaque releve (voir AutoPlan.followAfterEveryEntry). */
    public static final int followMode = 0;
    public static boolean byTime = false;   // automatique groupee par heure de lecture (desactive par defaut)
    private boolean following = false;
    private int followTries = 0;
    private Meters.Row lastEntered = null;
    private Meters.Row undoRow = null;
    private int undoIndex = -1;

    /** Memorise le dernier compteur saisi (aussi sur disque: survit a un redemarrage du service). */
    private void setLastEntered(Meters.Row r) {
        lastEntered = r;
        try {
            getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("lastEnteredKey", r.key).apply();
        } catch (Exception ignored) {
        }
    }

    /** Dernier compteur saisi, retrouve sur disque si la memoire est vide. */
    private Meters.Row lastRow() {
        if (lastEntered != null && Meters.ROWS.contains(lastEntered)) return lastEntered;
        try {
            String k = getSharedPreferences("cfg", MODE_PRIVATE).getString("lastEnteredKey", "");
            Meters.Row r = k.isEmpty() ? null : Meters.find(k);
            if (r != null) {
                lastEntered = r;
                return r;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Prochain compteur de la base apres `cur` (non traite, ni ajoute a la main). */
    private Meters.Row nextAfter(Meters.Row cur) {
        if (cur == null) return null;
        int i = Meters.ROWS.indexOf(cur);
        if (i < 0) return null;
        for (int j = i + 1; j < Meters.ROWS.size(); j++) {
            Meters.Row x = Meters.ROWS.get(j);
            if (x.extra || x.status == Meters.UNLISTED || x.status != Meters.NEW || !Meters.isActive(x)
                    || Meters.isOffApp(x)) continue;
            return x;
        }
        return null;
    }

    private final Runnable followCheck = new Runnable() {
        @Override
        public void run() {
            if (!following || !followDb || autoRunning || busy || gotoKey != null) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
            Meters.Row nxt = nextAfter(lastEntered);
            if (nxt == null) {
                following = false;
                log("SUIVI: fin de la liste");
                return;
            }
            String id = readMeterId(root);
            if (id.isEmpty() && followTries < 4) {
                followTries++;
                handler.postDelayed(this, 900);
                return;
            }
            if (id.equals(nxt.key)) {
                following = false;
                log("SUIVI: ordre realigne sur " + id);
                return;
            }
            log("SUIVI: attendu " + nxt.key + " / ecran " + id);
            gotoMeter(nxt.key);
        }
    };

    /** Place le compteur affiche juste apres le dernier compteur saisi. Retourne un message. */
    public String moveCurrentAfterLast() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) {
            return "Ouvrez d'abord le compteur dans l'application";
        }
        String id = readMeterId(root);
        if (id.isEmpty()) return "Compteur illisible a l'ecran";
        Meters.Row last = lastRow();
        if (last == null) return "Aucun compteur saisi: saisissez d'abord un compteur";
        Meters.Row r = Meters.find(id);
        if (r == null) {
            // compteur absent du tableau: on l'ajoute a la base, puis on le place apres le dernier
            ensureLoaded(this);
            String label = meterLabel(root);
            int li = label.indexOf(':');
            String shown = li >= 0 ? label.substring(li + 1).trim() : label;
            r = Meters.addExtra(shown.isEmpty() ? id : shown, id);
            log("PLACER: compteur absent du tableau, ajoute: " + id);
        }
        if (r == last) return "C'est deja le dernier compteur saisi";
        int from = Meters.ROWS.indexOf(r);
        int to;
        synchronized (Meters.class) {   // l'ecriture du fichier ne doit pas voir la ligne absente
            Meters.ROWS.remove(r);
            to = Meters.ROWS.indexOf(last);
            Meters.ROWS.add(to < 0 ? Math.min(from, Meters.ROWS.size()) : to + 1, r);
        }
        if (to < 0) return "Dernier compteur introuvable dans le tableau";
        inheritTour(r, last);
        becomeBaseRow(r);
        Placements.put(new java.io.File(getFilesDir(), Placements.FILE), r, last.key);
        undoRow = r;
        undoIndex = from;
        saveTable(this);
        log("DEPLACE: " + r.key + " place apres " + last.key);
        return "\u2713 " + r.key + " plac\u00E9 apr\u00E8s " + last.key + " (position " + (to + 2) + ")";
    }

    /** Place un compteur du tableau juste apres le dernier compteur saisi (saisie rapide). */
    public String placeAfterLast(Meters.Row r) {
        if (r == null) return "";
        Meters.Row last = lastRow();
        if (last == null) return "ordre NON chang\u00E9: aucun compteur saisi avant";
        if (r == last) return "";
        int from = Meters.ROWS.indexOf(r);
        if (from < 0) return "ordre NON chang\u00E9: compteur introuvable";
        int to;
        synchronized (Meters.class) {   // l'ecriture du fichier ne doit pas voir la ligne absente
            Meters.ROWS.remove(r);
            to = Meters.ROWS.indexOf(last);
            Meters.ROWS.add(to < 0 ? Math.min(from, Meters.ROWS.size()) : to + 1, r);
        }
        if (to < 0) return "ordre NON chang\u00E9: dernier compteur introuvable";
        inheritTour(r, last);
        becomeBaseRow(r);
        Placements.put(new java.io.File(getFilesDir(), Placements.FILE), r, last.key);
        undoRow = r;
        undoIndex = from;
        saveTable(this);
        log("DEPLACE: " + r.key + " place apres " + last.key + " (saisie rapide)");
        return "plac\u00E9 apr\u00E8s " + last.key + ", position " + (to + 2);
    }

    /** Un compteur place a la main fait desormais partie de la base: il n'est plus "absent du tableau". */
    private void becomeBaseRow(Meters.Row r) {
        try {
            if (r == null || !r.extra) return;
            r.extra = false;
            if (r.status == Meters.EXTRA && (r.newIdx == null || r.newIdx.trim().isEmpty())) r.status = Meters.NEW;
            if (r.note != null && r.note.startsWith("absent du tableau")) r.note = "place a la main";
            r.added = "PLACE";
        } catch (Throwable ignored) {
        }
    }

    /** Un compteur place apres un autre et sans tournee prend la tournee du compteur qui le precede. */
    private void inheritTour(Meters.Row r, Meters.Row before) {
        try {
            if (r == null || before == null) return;
            if (!Meters.tourneeOf(r).trim().isEmpty()) return;
            String t = Meters.tourneeOf(before).trim();
            if (!t.isEmpty()) {
                r.tournee = t;
                log("TOURNEE: " + r.key + " prend la tournee " + t + " de " + before.key);
            }
        } catch (Throwable ignored) {
        }
    }

    public String undoMove() {
        if (undoRow == null || undoIndex < 0) return "Rien a annuler";
        synchronized (Meters.class) {   // l'ecriture ne doit pas voir la ligne absente
            Meters.ROWS.remove(undoRow);
            Meters.ROWS.add(Math.min(undoIndex, Meters.ROWS.size()), undoRow);
        }
        String k = undoRow.key;
        Placements.remove(new java.io.File(getFilesDir(), Placements.FILE), k);
        undoRow = null;
        undoIndex = -1;
        saveTable(this);
        return "Deplacement annule: " + k;
    }
    private int gotoPhase = 0;
    private int gotoTries = 0;
    private long gotoT = 0;

    /** Recherche et ouvre un compteur dans l'application d'origine (numero sans zeros du debut). */
    public void gotoMeter(String key) {
        if (key == null || key.isEmpty()) return;
        if (autoRunning || busy) {
            toast("Une automatisation est deja en cours");
            return;
        }
        startGoto(key);
    }

    private void startGoto(String key) {
        handler.removeCallbacks(nearStep);
        gotoKey = key;
        gotoPhase = 0;
        gotoDirect = false;
        gotoDirectTried = false;
        gotoStartT = SystemClock.uptimeMillis();
        // dans Cloturee(s) (des milliers de cartes) un suffixe court donne plusieurs cartes: on cherche le numero complet
        gotoQuery = queryFor(key);
        buildGotoAlts(key);
        log("ALLER AU COMPTEUR " + key + " (recherche: " + (gotoQuery.equals(key) ? "numero complet" : "contrat " + gotoQuery) + ")");
        if (!gotoClosed && trySwipe(key)) return;
        goSearch();
    }

    // ---------- Recherche rapide: suffixe unique + ordre appris de l'application ----------

    private String gotoQuery = "";
    private final java.util.ArrayList<String> gotoAlts = new java.util.ArrayList<>();
    private int gotoAltIdx = 0;

    /** Recherches de secours dans l'application d'origine: contrat, numero complet, nom du client, fin du numero. */
    private void buildGotoAlts(String key) {
        gotoAlts.clear();
        gotoAltIdx = 0;
        try {
            if (!gotoQuery.isEmpty()) gotoAlts.add(gotoQuery);
            if (!gotoAlts.contains(key)) gotoAlts.add(key);
            Meters.Row r = Meters.find(key);
            if (r != null) {
                String nm = Meters.nameOf(r) == null ? "" : Meters.nameOf(r).trim();
                String[] w = nm.split("\\s+");
                String q = w.length >= 2 ? w[0] + " " + w[1] : nm;
                if (q.length() >= 5 && !gotoAlts.contains(q)) gotoAlts.add(q);
            }
            String dg = key.replaceAll("\\D+", "");
            if (dg.length() > 7) {
                String suf = dg.substring(dg.length() - 7);
                if (!gotoAlts.contains(suf)) gotoAlts.add(suf);
            }
        } catch (Throwable ignored) {
        }
    }
    public static String lastSentKey = "";
    private boolean gotoClosed = false;
    private boolean gotoPhoto = false;
    private String gotoTabText = "";
    private String returnKey = "";
    private String fallbackKey = "";
    private boolean lastView = false;
    private boolean closedTabDone = false;
    private int closedTabTaps = 0;
    private long closedTabT = 0;

    /** Retrouve le dernier compteur envoye dans l'onglet "Cloturee(s)" de l'application d'origine. */
    public void gotoLastSent() {
        if (lastSentKey == null || lastSentKey.isEmpty()) {
            toast("Aucun compteur envoye depuis le demarrage");
            return;
        }
        if (autoRunning || busy) {
            toast("Une automatisation est deja en cours");
            return;
        }
        try {
            AccessibilityNodeInfo r0 = getRootInActiveWindow();
            if (r0 != null && APP.equals(String.valueOf(r0.getPackageName()))
                    && findId(r0, "modelInputIdx", 0) != null) {
                String cur = readMeterId(r0);
                if (!cur.isEmpty()) returnKey = cur;
            }
        } catch (Throwable ignored) {
        }
        gotoClosed = true;
        gotoPhoto = false;
        gotoTabText = "Cl\u00F4tur\u00E9e";
        closedTabDone = false;
        closedTabTaps = 0;
        closedTabT = 0;
        gotoMeter(lastSentKey);
    }

    /** Depuis le tableau: ouvre l'onglet Cloturee(s) de l'application d'origine sur la carte du compteur (sans l'ouvrir). */
    public void gotoClosedCard(String key) {
        if (key == null || key.isEmpty()) return;
        if (autoRunning || busy) {
            toast("Une automatisation est deja en cours");
            return;
        }
        gotoClosed = true;
        gotoPhoto = true;
        gotoTabText = "Cl\u00F4tur\u00E9e";
        closedTabDone = false;
        closedTabTaps = 0;
        closedTabT = 0;
        gotoMeter(key);
    }

    private String delLog = "";
    private boolean delSeen = false;
    private int delGone = 0;
    private long delT0 = 0;
    private long delDelay = 700;
    private long slowLogT = 0;

    /** Journalise (au plus 1 fois / 20 s) une operation lente du thread principal: aide a trouver les saccades. */
    private void slowLog(String what, long ms) {
        long n = SystemClock.uptimeMillis();
        if (ms >= 60 && n - slowLogT > 20000) {
            slowLogT = n;
            log("LENT " + what + ": " + ms + " ms");
        }
    }

    private final Runnable delWatch = new Runnable() {
        @Override
        public void run() {
            final long st0 = SystemClock.uptimeMillis();
            try {
                if (!lastView || lastSentKey == null || lastSentKey.isEmpty()) return;
                long now = SystemClock.uptimeMillis();
                if (now - delT0 > 600000) {
                    log("SUPPR: surveillance arretee (10 min)");
                    return;
                }
                if (!autoRunning && !busy && gotoKey == null && syncPhase == 0 && todoPhase == 0) {
                    AccessibilityNodeInfo root = getRootInActiveWindow();
                    if (root != null && APP.equals(String.valueOf(root.getPackageName()))) {
                        if (findId(root, "modelInputIdx", 0) != null) {
                            lastView = false;   // l'utilisateur est entre dans une carte: on arrete
                            return;
                        }
                        AccessibilityNodeInfo box = findId(root, "searchInput", 0);
                        if (box != null) {
                            CharSequence q = box.getText();
                            boolean filtered = q != null && q.toString().trim().length() > 0;
                            boolean card = findMeterCard(root, lastSentKey, 0) != null;
                            String st = (card ? "carte" : "sans carte") + (filtered ? "/filtre" : "/non filtre");
                            if (!st.equals(delLog)) {
                                delLog = st;
                                log("SUPPR: etat " + st + " (vu=" + delSeen + ")");
                            }
                            if (card) {
                                delSeen = true;
                                delGone = 0;
                            } else if (delSeen && filtered) {
                                delGone++;
                                if (delGone >= 2) {
                                    log("SUPPR: carte " + lastSentKey + " disparue de Cloturee(s), reouverture pour correction");
                String gc = GpsTrack.cancel(ScanService.this, lastSentKey);
                if (gc != null) log(gc);
                                    delSeen = false;
                                    delGone = 0;
                                    toggleLast();
                                    return;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                log("SUPPR erreur: " + e);
            }
            long dd = SystemClock.uptimeMillis() - st0;
            slowLog("surveillance suppression", dd);
            // lecture de l'ecran = appel lourd: on espace d'autant plus qu'elle est lente (jamais sous 700 ms)
            delDelay = Math.max(700, Math.min(2500, dd * 10));
            handler.postDelayed(this, delDelay);
        }
    };

    private void startDelWatch() {
        delSeen = true;   // la carte vient d'etre vue a l'ecran
        delLog = "";
        delGone = 0;
        delT0 = SystemClock.uptimeMillis();
        handler.removeCallbacks(delWatch);
        handler.postDelayed(delWatch, 800);
    }

    /** Bouton DERNIER: 1re touche = va voir le dernier compteur envoye; 2e touche = revient a la saisie. */
    public void toggleLast() {
        // un retour automatique "Suivi base" en attente ne doit pas quitter la carte que l'on verifie
        following = false;
        handler.removeCallbacks(followCheck);
        if (lastView) {
            lastView = false;
            gotoClosed = false;
            gotoTabText = "R\u00E9aliser";
            closedTabDone = false;
            closedTabTaps = 0;
            closedTabT = 0;
            fallbackKey = returnKey;
            toast("Ouverture du compteur " + lastSentKey + " pour correction");
            gotoMeter(lastSentKey);
        } else {
            gotoLastSent();
        }
    }
    private boolean skipTrans = false;
    private String swipeFrom = "";
    /** Ordre reel de l'application d'origine, appris pendant le travail: compteur -> suivant. */
    public static final java.util.HashMap<String, String> APP_NEXT = new java.util.HashMap<>();
    private int orderDirty = 0;

    /** Recherche directe: numero de contrat complet s'il existe (toujours juste), sinon numero de compteur complet. */
    private String queryFor(String key) {
        try {
            Meters.Row r = Meters.find(key);
            if (r != null && r.contrat != null) {
                String c = r.contrat.trim();
                if (c.length() >= 4 && c.matches("\\d+")) return c;
            }
        } catch (Throwable ignored) {
        }
        return key;
    }

    /** Plus court suffixe (5 chiffres minimum) qui distingue ce compteur parmi ceux des tournees actives. */
    private String suffixFor(String key) {
        try {
            int n = key.length();
            for (int len = Math.min(5, n); len < n; len++) {
                String suf = key.substring(n - len);
                boolean unique = true;
                for (Meters.Row r : Meters.ROWS) {
                    if (r.extra || r.key == null || r.key.equals(key) || !Meters.isActive(r)) continue;
                    if (r.key.endsWith(suf)) {
                        unique = false;
                        break;
                    }
                }
                if (unique) return suf;
            }
        } catch (Throwable ignored) {
        }
        return key;
    }

    /** Nombre de glissades (1 a 10) pour aller de `cur` a `key` selon l'ordre appris, 0 si inconnu.
     *  Mesure: une glissade = 0,92 s, la recherche = environ 4,4 s: au-dela de 4, la recherche est plus rapide. */
    private int hopsTo(String cur, String key) {
        String x = cur;
        for (int i = 1; i <= 10; i++) {
            x = APP_NEXT.get(x);
            if (x == null) return 0;
            if (x.equals(key)) return i;
        }
        return 0;
    }

    private int swipeLeft = 0;

    private final Runnable swipeChain = new Runnable() {
        @Override
        public void run() {
            if (gotoKey == null) return;
            if (swipeLeft > 0) {
                swipeLeft--;
                swipe(true);
                handler.postDelayed(this, d(480));
            } else {
                handler.postDelayed(swipeCheck, d(500));
            }
        }
    };

    /** Si l'ordre appris place ce compteur a 1-6 glissades de l'actuel, on glisse au lieu de chercher. */
    private boolean trySwipe(String key) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return false;
            if (findId(root, "modelInputIdx", 0) == null) return false;
            String cur = readMeterId(root);
            if (cur.isEmpty()) return false;
            int hops = hopsTo(cur, key);
            // chemin connu: glissades enchainees; sinon, proche dans la base: pas a pas; sinon recherche
            if (hops == 0) {
                // 31/12: plus de glissades a l'aveugle (7 glissades perdues dans le journal du 30/12): chemin non appris = recherche directe
                if (!AutoPlan.useNearSwipes()) {
                    log("ALLER: chemin non appris " + cur + " > " + key + ", recherche directe");
                    return false;
                }
                return followDb && AutoPlan.nearSwipes(followMode) && startNear(cur, key);
            }
            swipeFrom = cur;
            boolean ok = swipe(true);
            log("ALLER: " + hops + " glissade(s) " + cur + " > " + key + " (" + ok + ")");
            if (!ok) return false;
            skipTrans = true;
            swipeLeft = hops - 1;
            handler.removeCallbacks(swipeCheck);
            handler.removeCallbacks(swipeChain);
            handler.postDelayed(swipeChain, d(480));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------- Suivi base: compteur proche = glissades, une par une, chaque passage est appris ----------

    /** Glissade rapide: duree du geste, premiere verification, pause avant la suivante (ms). */
    private static final long NEAR_SWIPE_MS = 150, NEAR_CHECK_MS = 250, NEAR_PAUSE_MS = 180;

    private int nearLeft = 0;
    private boolean nearNext = true, nearPause = false;
    private String nearFrom = "";
    private long nearT = 0;

    private boolean startNear(String cur, String key) {
        AccessibilityNodeInfo screen = getRootInActiveWindow();
        Meters.Row curRow = screen == null ? null : lookupRow(screen, cur);
        int n = SwipePlan.steps(APP_NEXT, Meters.ROWS, cur, key, curRow, Meters.find(key));
        if (n == 0) return false;
        nearNext = n > 0;
        nearLeft = Math.abs(n);
        nearFrom = cur;
        nearPause = false;
        if (!swipe(nearNext, NEAR_SWIPE_MS)) return false;
        log("ALLER: proche, au plus " + nearLeft + " glissade(s) " + (nearNext ? "en avant" : "en arriere")
                + " " + cur + " > " + key);
        skipTrans = true;
        nearT = SystemClock.uptimeMillis();
        handler.removeCallbacks(nearStep);
        handler.postDelayed(nearStep, NEAR_CHECK_MS);
        return true;
    }

    private final Runnable nearStep = new Runnable() {
        @Override
        public void run() {
            if (gotoKey == null) return;
            long now = SystemClock.uptimeMillis();
            gotoT = now;   // la recherche avance: le chien de garde attend
            if (nearPause) {
                nearPause = false;
                skipTrans = true;
                swipe(nearNext, NEAR_SWIPE_MS);
                nearT = now;
                handler.postDelayed(this, NEAR_CHECK_MS);
                return;
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String id = (root != null && APP.equals(String.valueOf(root.getPackageName())))
                    ? readMeterId(root) : "";
            if (id.isEmpty() || id.equals(nearFrom)) {
                if (now - nearT > 2500) {
                    log("ALLER: la glissade ne change pas de compteur, recherche");
                    goSearch();
                } else {
                    handler.postDelayed(this, 80);
                }
                return;
            }
            noteTransition(nearNext ? nearFrom : id, nearNext ? id : nearFrom);
            Meters.Row want = Meters.find(gotoKey);
            if (id.equals(gotoKey) || want != null && lookupRow(root, id) == want) {
                swipeArrived();
                return;
            }
            if (--nearLeft <= 0) {
                log("ALLER: pas a proximite (ecran " + id + "), recherche");
                goSearch();
                return;
            }
            nearFrom = id;
            nearPause = true;
            handler.postDelayed(this, NEAR_PAUSE_MS);
        }
    };

    private void swipeArrived() {
        log("ALLER: arrive par glissade");
        following = followDb;
        followTries = 0;
        KeyboardService k = KeyboardService.instance;
        if (k != null) k.showNow();
        gotoKey = null;
        gotoPhase = 0;
        refreshStrip();
        gotoSucceeded();
    }

    /**
     * Apres un index envoye: on decide tout de suite, sans attendre que l'application affiche son
     * prochain compteur. Ordre appris = meme que la base: rien a faire. Ordre connu a quelques
     * glissades: on glisse. Compteur "deplace" (hors ordre): on lance la recherche aussitot.
     */
    private void predictNext(Meters.Row done) {
        if (!AutoPlan.followAtAll(followMode)) return;   // mode 2: aucun deplacement automatique
        try {
            Meters.Row nxt = nextAfter(done);
            if (nxt == null) {
                handler.postDelayed(followCheck, d(850));
                return;
            }
            String appNext = APP_NEXT.get(done.key);
            if (appNext != null && appNext.equals(nxt.key)) {
                handler.postDelayed(followCheck, d(850));   // l'application suit deja la base
                return;
            }
            if (appNext == null) {
                handler.postDelayed(followCheck, d(850));   // ordre inconnu: on regarde ou on arrive
                return;
            }
            // l'application va ailleurs: on part directement vers le compteur de la base
            final String target = nxt.key;
            log("SUIVI: ordre appris " + done.key + " > " + appNext + ", base attend " + target);
            handler.postDelayed(() -> {
                if (!following || !followDb || autoRunning || busy || gotoKey != null) return;
                gotoMeter(target);
            }, d(350));
        } catch (Throwable t) {
            handler.postDelayed(followCheck, d(850));
        }
    }

    private final Runnable swipeCheck = new Runnable() {
        @Override
        public void run() {
            if (gotoKey == null) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String id = (root != null && APP.equals(String.valueOf(root.getPackageName())))
                    ? readMeterId(root) : "";
            if (id.equals(gotoKey)) {
                swipeArrived();
                return;
            }
            log("ALLER: glissade sans effet (ecran " + id + "), recherche");
            APP_NEXT.remove(swipeFrom);
            goSearch();
        }
    };

    private void noteTransition(String from, String to) {
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) return;
        if (APP_NEXT.size() > 20000) return;
        if (to.equals(APP_NEXT.get(from))) return;
        APP_NEXT.put(from, to);
        if (++orderDirty >= 8) {
            orderDirty = 0;
            final java.io.File f = new java.io.File(getFilesDir(), "order.tsv");
            final java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, String> e : APP_NEXT.entrySet()) {
                lines.add(e.getKey() + "\t" + e.getValue());
            }
            SAVER.execute(() -> {
                try (java.io.Writer w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                        new java.io.FileOutputStream(f), "UTF-8"))) {
                    for (String l : lines) w.write(l + "\n");
                } catch (Exception ignored) {
                }
            });
        }
    }

    private static void loadOrder(java.io.File f) {
        if (!f.exists()) return;
        try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            String l;
            while ((l = br.readLine()) != null) {
                int i = l.indexOf('\t');
                if (i > 0) APP_NEXT.put(l.substring(0, i), l.substring(i + 1));
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Compteur de notre base absent de l'application d'origine ("non repertorie"): on le marque comme tel (il sera
     * saute au suivi) et on ouvre la saisie rapide pour entrer son index dans notre tableau.
     */
    private void offerOffApp(String key, boolean mark) {
        try {
            final Meters.Row r = Meters.find(key);
            if (r == null || r.extra || !r.newIdx.isEmpty() || Meters.isOffApp(r)) return;
            if (mark) {   // seulement apres un echec certain de la recherche, jamais apres une simple attente trop longue
                r.note = Meters.OFFAPP + " (absent de l'application)";
                saveTable(this);
                log("NON REPERTORIE: " + key + " absent de l'application, saisie dans notre tableau");
            } else {
                log("SUIVI: " + key + " pas trouve en " + AutoPlan.FOLLOW_SEARCH_MAX_MS / 1000 + " s, saisie a la main proposee (rien n'est marque)");
            }
            final KeyboardService k = KeyboardService.instance;
            if (k != null) {
                handler.post(() -> k.openQuickFor(r));
                // le clavier doit apparaitre sans que l'utilisateur touche le champ de recherche
                handler.postDelayed(() -> {
                    try {
                        AccessibilityNodeInfo root = getRootInActiveWindow();
                        if (root != null && APP.equals(String.valueOf(root.getPackageName()))) {
                            AccessibilityNodeInfo box = findId(root, "searchInput", 0);
                            if (box != null) {
                                box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                                box.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            }
                        }
                        k.showNow();
                    } catch (Throwable ignored2) {
                    }
                }, 350);
            }
        } catch (Throwable ignored) {
        }
    }

    private void gotoFail(String why) {
        log("ALLER: " + why);
        if (autoRunning && aPhase == A_HOP) {
            fallbackKey = "";
            gotoKey = null;
            gotoPhase = 0;
            hopFailed(why);
            return;
        }
        if (!fallbackKey.isEmpty()) {
            String fb = fallbackKey;
            fallbackKey = "";
            gotoKey = null;
            gotoPhase = 0;
            gotoClosed = false;
            gotoTabText = "R\u00E9aliser";
            closedTabDone = false;
            closedTabTaps = 0;
            closedTabT = 0;
            toast("Pas retrouve parmi les non lus: retour au compteur " + fb);
            gotoMeter(fb);
            return;
        }
        final String failedKey = gotoKey;
        afterGoto = null;
        toast("Compteur " + gotoKey + ": " + why);
        following = false;
        gotoKey = null;
        if (failedKey != null && why.startsWith("introuvable dans l'application")) offerOffApp(failedKey, true);
        else if (failedKey != null && why.startsWith("delai de recherche depasse")) offerOffApp(failedKey, false);
        gotoPhase = 0;
        gotoClosed = false;
        gotoTabText = "";
    }

    private AccessibilityNodeInfo findMeterCard(AccessibilityNodeInfo n, String key, int depth) {
        if (n == null || depth > 30) return null;
        CharSequence t = n.getText();
        if (t != null && n.isVisibleToUser()) {
            CharSequence cn = n.getClassName();
            boolean edit = cn != null && cn.toString().contains("EditText");
            if (!edit && Meters.key(t.toString()).equals(key)) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = findMeterCard(n.getChild(i), key, depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    private final Runnable gotoStep = new Runnable() {
        @Override
        public void run() {
            if (gotoKey == null) return;
            if (stopFlag) {
                gotoKey = null;
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inApp = root != null && APP.equals(String.valueOf(root.getPackageName()));
            KeyboardService k = KeyboardService.instance;
            if (gotoPhase == 1) {
                AccessibilityNodeInfo box = inApp ? findId(root, "searchInput", 0) : null;
                if (box != null && !gotoDirectTried) {
                    // ecriture directe dans la zone de recherche: pas besoin d'attendre le clavier
                    gotoDirectTried = true;
                    String dq = gotoQuery.isEmpty() ? gotoKey : gotoQuery;
                    Bundle da = new Bundle();
                    da.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, dq);
                    box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    boolean dok = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, da);
                    log("ALLER: saisie directe " + dq + " (" + dok + ") apres " + (now - gotoStartT) + " ms");
                    if (dok) {
                        gotoDirect = true;
                        gotoPhase = 2;
                        gotoT = now;
                        handler.postDelayed(gotoStep, POLL);
                        return;
                    }
                }
                if (box != null && k != null && k.typeText(gotoQuery.isEmpty() ? gotoKey : gotoQuery)) {
                    log("ALLER: numero tape " + (gotoQuery.isEmpty() ? gotoKey : gotoQuery));
                    gotoPhase = 2;
                    gotoT = now;
                    handler.postDelayed(gotoStep, d(120));
                    return;
                }
                if (box != null && gotoTries < 10 && now - gotoT > 250L * (gotoTries + 1)) {
                    gotoTries++;
                    if (gotoTries % 2 == 1) tapNode(box);
                    if (k != null) k.showNow();
                }
                if (now - gotoT > 7000) {
                    gotoFail("clavier pas pret pour la recherche");
                    return;
                }
            } else if (gotoPhase == 2) {
                AccessibilityNodeInfo card = inApp ? findMeterCard(root, gotoKey, 0) : null;
                if (card != null && gotoClosed && gotoPhoto) {
                    log("PHOTO: compteur " + gotoKey + " trouve dans Cloturee(s) (carte non ouverte)");
                    toast("Compteur " + gotoKey + " : touchez la carte pour voir la photo");
                    gotoPhoto = false;
                    gotoClosed = false;
                    gotoTabText = "";
                    gotoKey = null;
                    gotoPhase = 0;
                    return;
                }
                if (card != null && gotoClosed) {
                    log("DERNIER: compteur " + gotoKey + " trouve dans Cloturee(s) (carte non ouverte)");
                    toast("Dernier compteur: " + gotoKey + ". Touchez DERNIER pour revenir a la saisie");
                    gotoClosed = false;
                    gotoTabText = "";
                    gotoKey = null;
                    gotoPhase = 0;
                    lastView = true;
                    startDelWatch();
                    return;
                }
                if (card == null && gotoDirect && inApp && now - gotoT > 900) {
                    // la saisie directe n'a pas filtre la liste: on revient a la frappe par le clavier
                    gotoDirect = false;
                    AccessibilityNodeInfo bx = findId(root, "searchInput", 0);
                    if (bx != null) {
                        Bundle ca = new Bundle();
                        ca.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                        bx.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, ca);
                    }
                    log("ALLER: saisie directe sans effet, frappe par le clavier");
                    gotoPhase = 1;
                    gotoT = now;
                    gotoTries = 0;
                    handler.postDelayed(gotoStep, POLL);
                    return;
                }
                if (card != null) {
                    boolean ok = tapNode(card);
                    log("ALLER: carte touchee (" + ok + ") apres " + (now - gotoStartT) + " ms");
                    gotoPhase = 3;
                    gotoT = now;
                    handler.postDelayed(gotoStep, POLL);
                    return;
                }
                if (gotoAltIdx + 1 < gotoAlts.size() && now - gotoT > (gotoAltIdx == 0 ? 2000 : 1300) && inApp) {
                    // aucun resultat: recherche suivante (numero complet, nom du client, fin du numero)
                    AccessibilityNodeInfo box2 = findId(root, "searchInput", 0);
                    if (box2 != null && k != null) {
                        Bundle a2 = new Bundle();
                        a2.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                        box2.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a2);
                        gotoAltIdx++;
                        String nq = gotoAlts.get(gotoAltIdx);
                        if (k.typeText(nq)) log("ALLER: sans resultat, nouvelle recherche (" + gotoAltIdx + "): " + nq);
                        gotoQuery = nq;
                        gotoT = now;
                    }
                }
                if (now - gotoT > (gotoAltIdx >= 2 || gotoAlts.size() > 2 && gotoAltIdx + 1 < gotoAlts.size() ? 3000 : 5000)) {
                    gotoFail(AutoPlan.NOT_FOUND);
                    return;
                }
            } else if (gotoPhase == 3) {
                if (gotoClosed && now - gotoT > 1200) {
                    log("DERNIER: fiche ouverte depuis Cloturee(s)");
                    gotoClosed = false;
                    gotoKey = null;
                    gotoPhase = 0;
                    refreshStrip();
                    return;
                }
                if (inApp && findId(root, "modelInputIdx", 0) != null) {
                    log("ALLER: ecran du releve ouvert, total " + (now - gotoStartT) + " ms");
                    following = followDb;
                    followTries = 0;
                    if (k != null) k.showNow();
                    gotoKey = null;
                    gotoPhase = 0;
                    refreshStrip();
                    gotoSucceeded();
                    return;
                }
                if (now - gotoT > 4000) {
                    gotoFail("ecran du releve non ouvert");
                    return;
                }
            }
            handler.postDelayed(gotoStep, POLL);
        }
    };

    // ---------- Envoi du releve ----------

    /** Vrai si une automatisation ou une action (anomalie, photo) est en cours. */
    private boolean typingFailed = false;

    /** Le clavier ne doit pas s'ouvrir: envoi a la main en cours (l'index est quand meme saisi). */
    public boolean holdKeyboard() {
        return AutoPlan.holdKeyboard(busy && photoPhase == 0 && camPhase == 0, autoRunning && !aSingle,
                typingFailed, SystemClock.uptimeMillis() - subPhaseT);
    }

    /** Bouton marche/arret: l'ecran s'eteint, l'automatisation en cours s'arrete. */
    private final android.content.BroadcastReceiver screenOff = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, android.content.Intent i) {
            if (busy || autoRunning || photoPhase != 0 || camPhase != 0 || gotoKey != null) {
                userStop("ecran eteint");
            }
        }
    };

    /** Vrai quand l'ecran est eteint ou verrouille: toutes les fenetres flottantes sont retirees. */
    static volatile boolean screenHidden = false;

    private final android.content.BroadcastReceiver screenState = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, android.content.Intent i) {
            updateScreenHidden();
        }
    };

    /** Ecran eteint ou verrou affiche = true. En cas de doute (erreur), on ne cache rien. */
    private void updateScreenHidden() {
        boolean hid = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            hid = (pm != null && !pm.isInteractive()) || (km != null && km.isKeyguardLocked());
        } catch (Throwable ignored) {
        }
        if (hid != screenHidden) {
            screenHidden = hid;
            log(hid ? "ecran eteint/verrouille: fenetres flottantes masquees" : "ecran deverrouille: fenetres flottantes reaffichees");
            try {
                FloatCards.refresh();
            } catch (Throwable ignored) {
            }
        }
    }

    private StopButton stopButton;
    private long stopAwayT = 0;
    private boolean stopShownLogged = false;

    /** Affiche le bouton STOP tant qu'une automatisation tourne. */
    private final Runnable stopWatch = new Runnable() {
        @Override
        public void run() {
            if (stopButton != null) {
                boolean onlyGoto = gotoKey != null && !busy && !autoRunning && photoPhase == 0 && camPhase == 0;
                long nowW = SystemClock.uptimeMillis();
                if (onlyGoto && originalAppFront() == 0) {
                    if (stopAwayT == 0) stopAwayT = nowW;
                } else {
                    stopAwayT = 0;
                }
                if (AutoPlan.staleFollowGoto(onlyGoto, stopAwayT == 0, stopAwayT == 0 ? 0 : nowW - stopAwayT)) {
                    log("SUIVI: recherche de " + gotoKey + " abandonnee, l'application d'origine n'est plus au premier plan");
                    gotoKey = null;
                    gotoPhase = 0;
                    following = false;
                    stopAwayT = 0;
                }
                boolean showStop = busy || autoRunning || photoPhase != 0 || camPhase != 0 || gotoKey != null;
                if (showStop && !stopShownLogged) {
                    log("STOP affiche: busy=" + busy + " auto=" + autoRunning + " photo=" + photoPhase + " cam=" + camPhase
                            + " goto=" + (gotoKey != null));
                }
                stopShownLogged = showStop;
                updateScreenHidden();
                stopButton.show(showStop && !screenHidden);
            }
            handler.postDelayed(this, 300);
        }
    };

    /** Arret demande par l'utilisateur: tout s'arrete et le clavier reprend son comportement habituel. */
    void userStop(String how) {
        log("arret par l'utilisateur: " + how);
        // envoi a la main interrompu: la valeur reste dans le tableau mais n'est pas envoyee sans confirmation
        if (busy && !closureFlow && !(autoRunning && !aSingle) && subKey != null && !subKey.isEmpty()) {
            Meters.Row r = Meters.find(subKey);
            if (r != null && !r.extra && r.status != Meters.SENT) {
                r.note = AutoRules.keepMaybeSent(r, "saisi: " + subValue + " (a confirmer)");
                saveTable(this);
            }
        }
        kbBack = false;
        stopAll();
        if (stopButton != null) stopButton.show(false);
        handler.postDelayed(refocus, 600);
    }

    public boolean isBusyNow() {
        return busy || autoRunning;
    }

    public void stopAll() {
        if (resumeDialog != null) resumeDialog.dismiss();
        resumeChosen = false;
        stopFlag = true;
        autoRunning = false;
        aSingle = false;
        aOvAnn = null;
        aOvAnom = null;
        aWaitSubmit = false;
        closureFlow = false;
        handler.removeCallbacks(autoStep);
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(submitStep);
        handler.removeCallbacks(searchStep);
        handler.removeCallbacks(photoStep);
        handler.removeCallbacks(gotoStep);
        handler.removeCallbacks(followCheck);
        handler.removeCallbacks(swipeChain);
        handler.removeCallbacks(swipeCheck);
        handler.removeCallbacks(nearStep);
        swipeLeft = 0;
        handler.removeCallbacks(syncStep);
        handler.removeCallbacks(todoStepR);
        if (todoPhase != 0) {
            // rien ne se perd: ce qui est lu est enregistre avant l'arret
            final java.io.File tf0 = new java.io.File(getFilesDir(), "todo.tsv");
            SAVER.execute(() -> Meters.saveTodo(tf0));
        }
        handler.removeCallbacks(learnStep);
        learning = false;
        syncPhase = 0;
        todoPhase = 0;
        following = false;
        gotoKey = null;
        afterGoto = null;
        photoPhase = 0;
        busy = false;
        log("STOP demande");
    }

    private String lastWhy = "";

    private boolean fail(String m) {
        lastWhy = m;
        log(m);
        return false;
    }

    /**
     * Bouton VALIDER: ne reste jamais muet. Libere un envoi bloque, lit la vraie valeur du champ de l'application
     * (et non seulement ce que le clavier a retenu), reessaie si l'ecran n'est pas encore pret et dit pourquoi en cas d'echec.
     */
    public void validateNow(String typed) {
        try {
            long now = SystemClock.uptimeMillis();
            if (busy) {
                if (now - subPhaseT > 1500) {
                    handler.removeCallbacks(submitStep);
                    busy = false;
                    log("VALIDER: etat bloque libere");
                } else {
                    toast("Envoi en cours...");
                    return;
                }
            }
            String v = typed == null ? "" : typed.trim();
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && APP.equals(String.valueOf(root.getPackageName()))) {
                    AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
                    if (field != null && !isEmptyField(field)) {
                        String ft = textOf(field);
                        if (ft != null && !ft.trim().isEmpty()) v = ft.trim();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (v.isEmpty()) {
                toast("Valider : saisissez d'abord l'index");
                return;
            }
            attemptSubmit(v, 0);
        } catch (Throwable t) {
            toast("Valider : " + t.getClass().getSimpleName());
        }
    }

    private void attemptSubmit(final String v, final int n) {
        lastWhy = "";
        boolean ok = submit(v);
        if (ok || busy || autoRunning) return;
        if (lastWhy.isEmpty()) return;   // simulation ou flux deja lance
        boolean retry = lastWhy.contains("pas dans l'application") || lastWhy.contains("ce n'est pas l'ecran");
        if (retry && n < 3) {
            handler.postDelayed(() -> attemptSubmit(v, n + 1), 300);
        } else {
            toast("Valider : " + lastWhy);
        }
    }

    public boolean submit(String value) {
        if (busy) {
            return fail("envoi deja en cours");
        }
        if (value == null || value.length() == 0) {
            return fail("envoi: rien a envoyer");
        }
        subEqual = false;
        if (!afterPhoto) photoCount = 0;
        boolean wasAfterPhoto = afterPhoto;
        afterPhoto = false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) {
            return fail("envoi: pas dans l'application");
        }
        AccessibilityNodeInfo btn = findId(root, "btn-cloture-success", 0);
        AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
        if (btn == null || field == null) {
            return fail("envoi: ce n'est pas l'ecran Releve");
        }
        String cur = textOf(field);
        // retour de l'appareil photo: l'index ne vaut que pour le compteur photographie
        if (wasAfterPhoto && AutoPlan.otherMeter(photoLabel, meterLabel(root))) {
            return fail("envoi refuse: autre compteur apres la photo, " + value + " n'est pas saisi");
        }
        subKey = readMeterId(root);
        subRowRef = lookupRow(root, subKey);
        subMeter = meterLabel(root);
        preRecord(value);
        if (wasAfterPhoto && live && isEmptyField(field)) {
            subValue = value;
            subMeter = meterLabel(root);
            confirmSend(value);
            t0 = SystemClock.uptimeMillis();
            stopFlag = false;
            boolean tf = tapNode(field);
            if (KeyboardService.instance != null) KeyboardService.instance.showNow();
            busy = true;
            subResends = 0;
            typingFailed = false;
            subPhase = 3;
            subPhaseT = SystemClock.uptimeMillis();
            subRetried = false;
            subKbTries = 0;
            subNudged = false;
            log("apres photo: champ vide, saisie de " + value + " (" + tf + ")");
            handler.postDelayed(submitStep, 250);
            return true;
        }
        if (!value.equals(cur)) {
            return fail("envoi refuse: champ=" + cur + " mais clavier=" + value);
        }
        // Lecture egale a l'ancien index: anomalie / annotation du tableau, sinon attente 1 s
        if (live && !autoRunning && !wasAfterPhoto && !subKey.isEmpty()) {
            ensureLoaded(this);
            Meters.Row rr = lookupRow(root, subKey);
            subRowRef = rr;
            if (rr != null && sameNumber(rr.oldIdx, value)) {
                if (Meters.isInhabiteCode(rr.anomaly) && Meters.noAnnotation(rr.annotation)) rr.annotation = "LOCAL INHABITE";
                if (!Meters.noAnomaly(rr.anomaly) && !Meters.isInhabiteCode(rr.anomaly)) {
                    clearField(field);
                    return startFromRow(rr, subKey, value, false);
                }
                if (!Meters.noAnnotation(rr.annotation)) {
                    return startFromRow(rr, subKey, value, true);
                }
                subEqual = true;
            }
        }
        subValue = value;
        subMeter = meterLabel(root);
        t0 = SystemClock.uptimeMillis();
        if (!live) {
            return fail("SIMULATION ok: valeur " + value + ", " + subMeter);
        }
        confirmSend(value);
        stopFlag = false;
        kbHides = 0;
        final boolean later = hideKbForButton();   // le toucher part apres la fermeture du clavier
        if (!later && !tapNode(btn)) {
            return fail("envoi: position du bouton invalide");
        }
        busy = true;
        subPhase = 1;
        subOkTries = 0;
        subOkT = 0;
        subPhaseT = SystemClock.uptimeMillis();
        subTaps = 1;
        subResends = 0;
        typingFailed = false;
        msgSeenT = 0;
        subTapT = subPhaseT;
        if (later) {
            handler.postDelayed(() -> {
                if (!busy || stopFlag || subPhase != 1) return;
                AccessibilityNodeInfo now1 = getRootInActiveWindow();
                AccessibilityNodeInfo b1 = now1 == null ? null : findId(now1, "btn-cloture-success", 0);
                if (b1 != null && AutoPlan.otherMeter(subMeter, meterLabel(now1))) {
                    finish("STOP: le compteur a change avant J'ai fini, rien n'est envoye");
                    return;
                }
                if (b1 != null && !tapNode(b1)) clickUp(b1);
                subTapT = SystemClock.uptimeMillis();
            }, d(350));
        }
        KeyboardService kbs = KeyboardService.instance;
        if (!later && !(autoRunning && !aSingle) && kbs != null && keyboardShown()) {
            kbs.requestHideSelf(0);   // comme en groupe: le message ne s'ouvre plus derriere le clavier
            kbBack = true;
        }
        log("ENVOI REEL " + value + ", " + subMeter + ", J'ai fini 1 touche"
                + (subEqual ? " (egal a l'ancien)" : ""));
        final boolean batch = autoRunning && !aSingle;
        handler.postDelayed(submitStep, AutoPlan.stepMs(batch, subEqual ? 1000 : 150, POLL));
        return true;
    }

    private boolean treeDumped = false;
    private long subOkT = 0;
    /** A la main: la ressaisie ecrit directement dans le champ (sans attendre le clavier); sinon retour a l'ancienne saisie. */
    private boolean subDirectFirst = false;
    private int subOkTries = 0;
    private boolean subDirect = false;
    private int sub2Taps = 0;
    private long sub2TapT = 0;
    private boolean aSecondFail = false, aSecondTimeout = false;   // 2e toucher sans reponse
    private long aFailT = 0;   // DIAG (temporaire): mesure du temps de reprise
    private Meters.Row aAnchor = null, aHopTarget = null;   // Suivi base: position de la passe dans la base
    private long awayT = 0;
    private int awayLaunches = 0;
    private int subTaps = 0;
    private long subTapT = 0;

    private final Runnable submitStep = new Runnable() {
        @Override
        public void run() {
            if (stopFlag) {
                finish("arret demande");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inApp = root != null
                    && APP.equals(String.valueOf(root.getPackageName()));
            if (!inApp) {
                if (now - subPhaseT > 5000) finish("STOP: ecran illisible");
                else handler.postDelayed(submitStep, POLL);
                return;
            }
            AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
            // a la main, pendant la ressaisie (phases 3 et 4) le message n'est pas lu: quatre lectures de l'ecran en moins
            AccessibilityNodeInfo dialog = ((subPhase == 3 || subPhase == 4) && !(autoRunning && !aSingle))
                    ? null : findAlert(root);
            String meter = meterLabel(root);
            // ressaisie apres un message: seulement sur le compteur pour lequel l'index a ete tape
            if (subPhase >= 2 && subPhase <= 4 && AutoPlan.otherMeter(subMeter, meter)) {
                if (field != null && subValue.equals(textOf(field).replace(" ", ""))) clearField(field);
                finish("STOP: le compteur a change pendant la saisie (" + meter + "), rien n'est envoye");
                return;
            }
            AccessibilityNodeInfo photoMsg = findText(root, "Photo obligatoire", 0);
            if (photoMsg != null && autoRunning && photoMode != 0) {
                AccessibilityNodeInfo okq = findExact(root, "Ok", 0);
                if (okq != null) tapNode(okq);
                if (photoMode == 1) finish("PHOTO_SKIP");
                else finish("STOP: photo demandee (mode arret)");
                return;
            }
            if (photoMsg != null) {
                if (photoMsgSeen == 0) {
                    photoMsgSeen = now;
                    log("PHOTO: message vu, attente 1,5 s");
                }
                if (now - photoMsgSeen < 1500) {
                    handler.postDelayed(submitStep, POLL);
                    return;
                }
                photoMsgSeen = 0;
                if (photoCount >= 1 && !(autoRunning && !aSingle)) {
                    finish("STOP: photo encore demandee apres la prise");
                    return;
                }
                AccessibilityNodeInfo okp = findExact(root, "Ok", 0);
                if (okp != null) tapNode(okp);
                photoCount++;
                if (autoRunning && !aId.isEmpty()) aPhotoAsked.add(aId);
                startPhoto();
                return;
            }
            if (subPhase == 1) {
                if (dialog != null) {
                    boolean batch = autoRunning && !aSingle;
                    if (msgSeenT == 0) msgSeenT = now;
                    if (now - subOkT > (batch ? AutoPlan.okWaitMs(true, false) : AutoPlan.okRetryByHandMs(subOkTries))) {
                        subOkT = now;
                        subOkTries++;
                        pressOk(root, dialog);
                        if (subOkTries == 1 && (batch || !treeDumped)) {
                            treeDumped = true;
                            StringBuilder dsb = new StringBuilder();
                            dump(root, 0, dsb);
                            log("ARBRE message:\n" + dsb);
                        }
                    }
                    // le message reste affiche: on retouche Ok quelques fois avant d'abandonner
                    if (subOkTries > 8) {
                        finish("STOP: message impossible a fermer (Ok)");
                        return;
                    }
                    handler.postDelayed(submitStep, POLL);
                    return;
                } else if (subOkTries > 0) {
                    // message ferme: on passe a la ressaisie
                    log("TEMPS Ok: message ferme " + (now - msgSeenT) + " ms apres son apparition");
                    msgSeenT = 0;
                    subOkTries = 0;
                    subPhase = 2;
                    subPhaseT = now;
                    handler.postDelayed(submitStep, AutoPlan.stepMs(autoRunning && !aSingle, d(250), POLL));
                    return;
                } else if (meter.length() > 0 && !meter.equals(subMeter)) {
                    finish("FIN OK: compteur suivant apres une seule validation");
                    return;
                } else if (meter.equals(subMeter) && field != null && subTaps < 4
                        && now - subTapT > 1800 && textOf(field).replace(" ", "").equals(subValue)) {
                    // le clic sur "J'ai fini" n'a rien declenche: meme ecran, meme valeur dans le champ
                    AccessibilityNodeInfo again = findId(root, "btn-cloture-success", 0);
                    if (again != null) {
                        if (hideKbForButton()) {
                            handler.postDelayed(submitStep, d(350));
                            return;
                        }
                        subTaps++;
                        subTapT = now;
                        boolean t = tapNode(again);
                        if (!t) t = clickUp(again);
                        log("J'ai fini: nouvel essai " + subTaps + " (" + t + ")");
                    }
                }
                if (now - subPhaseT > 7500) {
                    aSecondTimeout = autoRunning && !aSingle;   // la reponse peut encore arriver
                    finish("STOP: ni message ni changement apres 6 s");
                    return;
                }
            } else if (subPhase == 2) {
                if (dialog == null && field != null && isEmptyField(field)) {
                    boolean t = tapNode(field);
                    log("champ vide: toucher pour saisir (" + t + ")");
                    subPhase = 3;
                    subPhaseT = now;
                    subRetried = false;
                    subKbTries = 0;
                    subNudged = false;
                    subDirect = false;
                    subDirectFirst = true;
                    if (!(autoRunning && !aSingle)) {   // a la main: toucher et ecrire dans le meme tour, sans attendre un tour de lecture
                        subDirect = true;
                        Bundle s2f = new Bundle();
                        s2f.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, subValue);
                        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                        boolean f2 = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, s2f);
                        log("ressaisie directe de " + subValue + " (" + f2 + ")");
                        subPhase = 4;
                        subPhaseT = now;
                        handler.postDelayed(submitStep, POLL);
                        return;
                    }
                    handler.postDelayed(submitStep, AutoPlan.stepMs(autoRunning && !aSingle, d(250), POLL));
                    return;
                }
                if (now - subPhaseT > 5000) {
                    finish("STOP: champ non vide ou message encore present");
                    return;
                }
            } else if (subPhase == 3) {
                KeyboardService k = KeyboardService.instance;
                if (subDirectFirst && !(autoRunning && !aSingle) && field != null && isEmptyField(field) && !subDirect) {
                    subDirect = true;
                    Bundle sf = new Bundle();
                    sf.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, subValue);
                    field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    boolean fok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, sf);
                    log("ressaisie directe de " + subValue + " (" + fok + ")");
                    subPhase = 4;
                    subPhaseT = now;
                    handler.postDelayed(submitStep, POLL);
                    return;
                }
                if (field != null && isEmptyField(field) && k != null
                        && AutoPlan.readyToType(autoRunning && !aSingle, field.isFocused(), keyboardShown() || holdKeyboard(),
                                now - subPhaseT, d(250))
                        && k.typeText(subValue)) {
                    log("saisie de " + subValue);
                    subPhase = 4;
                    subPhaseT = now;
                    handler.postDelayed(submitStep, AutoPlan.stepMs(autoRunning && !aSingle, 150, POLL));
                    return;
                }
                // dernier recours: ecrire la valeur directement dans le champ
                if (field != null && isEmptyField(field) && subKbTries >= 3 && !subDirect) {
                    subDirect = true;
                    Bundle sa = new Bundle();
                    sa.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, subValue);
                    field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    boolean sok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, sa);
                    log("saisie directe de " + subValue + " (" + sok + ")");
                    subPhase = 4;
                    subPhaseT = now;
                    handler.postDelayed(submitStep, 200);
                    return;
                }
                // le clavier peut tarder: on le redemande et on retouche le champ plusieurs fois
                if (field != null && subKbTries < 10 && now - subPhaseT > 450L * (subKbTries + 1)) {
                    subKbTries++;
                    subRetried = true;
                    if (subKbTries % 2 == 1) tapNode(field);
                    if (k != null) k.showNow();
                }
                if (now - subPhaseT > 7000) {
                    finish("STOP: clavier pas pret pour la saisie");
                    return;
                }
            } else if (subPhase == 4) {
                // ressaisie directe sans effet apres 0,7 s: retour a la saisie par le clavier, comme avant
                if (subDirectFirst && field != null && now - subPhaseT > 700 && !subValue.equals(textOf(field))) {
                    subDirectFirst = false;
                    subDirect = false;
                    if (!isEmptyField(field)) clearField(field);
                    log("ressaisie directe sans effet: saisie par le clavier");
                    subPhase = 3;
                    subPhaseT = now;
                    subKbTries = 0;
                    subNudged = false;
                    handler.postDelayed(submitStep, POLL);
                    return;
                }
                // l'application web met parfois du temps a exposer le texte saisi
                if (field != null) {
                    try {
                        field.refresh();
                    } catch (Exception ignored) {
                    }
                }
                if (field != null && subValue.equals(textOf(field))) {
                    AccessibilityNodeInfo btn = findId(root, "btn-cloture-success", 0);
                    if (btn == null) {
                        finish("STOP: bouton J'ai fini introuvable");
                        return;
                    }
                    if (hideKbForSecond()) {   // l'ecran se redessine: le bouton est relu au tour suivant
                        handler.postDelayed(submitStep, autoRunning && !aSingle ? d(350) : 150);
                        return;
                    }
                    if (!(autoRunning && !aSingle)) kbHides = 0;   // les nouveaux essais ferment aussi le clavier
                    boolean t = tapNode(btn);
                    log("J'ai fini 2: toucher (" + t + ")");
                    subPhase = 5;
                    subPhaseT = now;
                    sub2Taps = 1;
                    sub2TapT = now;
                    handler.postDelayed(submitStep, AutoPlan.stepMs(autoRunning && !aSingle, d(250), 100));
                    return;
                }
                if (!subDirect && now - subPhaseT > 900 && field != null && !subValue.equals(textOf(field))) {
                    subDirect = true;
                    Bundle sb2 = new Bundle();
                    sb2.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, subValue);
                    field.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    boolean sok2 = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, sb2);
                    log("saisie directe (champ non rempli): " + subValue + " (" + sok2 + ")");
                }
                if (!subNudged && now - subPhaseT > 1200 && field != null) {
                    subNudged = true;
                    log("champ encore vide apres la saisie: nouvelle lecture");
                    tapNode(field);
                }
                if (now - subPhaseT > 4500) {
                    String c = field == null ? "?" : textOf(field);
                    finish("STOP: champ=" + c + " au lieu de " + subValue);
                    return;
                }
            } else if (subPhase == 5) {
                boolean quick = AutoPlan.quickSecondPress(autoRunning && !aSingle, aRow);
                if (dialog != null) {
                    aSecondFail = quick;
                    finish("STOP: le message est revenu");
                    return;
                }
                if (meter.length() > 0 && !meter.equals(subMeter)) {
                    log("DIAG J'ai fini 2: reponse en " + (now - subPhaseT) + " ms");
                    finish("FIN OK: compteur suivant");
                    return;
                }
                // 2e clic sans effet: meme ecran, meme valeur, pas de message -> on reclique
                if (meter.equals(subMeter) && field != null && AutoPlan.mayRetapSecond(quick, now - sub2TapT, sub2Taps)
                        && textOf(field).replace(" ", "").equals(subValue)) {
                    AccessibilityNodeInfo again2 = findId(root, "btn-cloture-success", 0);
                    if (again2 != null) {
                        if (hideKbForSecond()) {
                            handler.postDelayed(submitStep, autoRunning && !aSingle ? d(350) : 150);
                            return;
                        }
                        sub2Taps++;
                        sub2TapT = now;
                        boolean t2 = tapNode(again2);
                        if (!t2) t2 = clickUp(again2);
                        log("J'ai fini 2: nouvel essai " + sub2Taps + " (" + t2 + ")");
                    }
                }
                if (AutoPlan.secondTimedOut(quick, now - subPhaseT)) {
                    log("DIAG J'ai fini 2: sans reponse apres " + (now - subPhaseT) + " ms, " + sub2Taps + " touchers");
                    aSecondFail = quick;
                    aSecondTimeout = autoRunning && !aSingle;   // la reponse peut encore arriver
                    finish("STOP: pas de changement apres la 2e validation");
                    return;
                }
            }
            handler.postDelayed(submitStep, POLL);
        }
    };

    /** Marque le compteur "a confirmer" pendant l'envoi; l'index lui-meme n'est ecrit qu'a la fin de l'envoi. */
    private void preRecord(String value) {
        try {
            if (subKey == null || subKey.isEmpty() || value == null || value.isEmpty()) return;
            Meters.Row r = subRowRef != null ? subRowRef : Meters.find(subKey);
            if (r == null) return;   // compteur hors tableau: la ligne n'est creee qu'apres un envoi reussi
            // l'index n'entre dans la colonne "Nouvel index" qu'a la fin de l'envoi (recordIndex), jamais avant
            // tant que l'envoi n'est pas lance (champ different, simulation), la valeur reste "a confirmer"
            if (r.status != Meters.SENT && !AutoRules.maybeSent(r)
                    && (r.note.isEmpty() || r.note.startsWith("saisi: ") || r.note.startsWith("index "))) {
                r.note = "saisi: " + value + " (a confirmer)";
            }
            saveTable(this);
        } catch (Exception e) {
            log("preRecord: " + e.getMessage());
        }
    }

    /** L'envoi part vraiment: la valeur est voulue par l'utilisateur. */
    private void confirmSend(String value) {
        Meters.Row r = subRowRef != null ? subRowRef : Meters.find(subKey);
        if (r == null || r.note == null || !r.note.startsWith("saisi: " + value + " (a confirmer)")) return;
        r.note = "saisi: " + value + " (envoi en cours)" + r.note.substring(("saisi: " + value + " (a confirmer)").length());
        saveTable(this);
    }

    private int subResends = 0;
    private long msgSeenT = 0;

    /** A la main: au lieu de s'arreter, ressaisit le meme index sur le meme compteur. true = envoi relance. */
    private boolean resend(String msg) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return false;
        boolean same = !subMeter.isEmpty() && subMeter.equals(meterLabel(root));
        if (stopFlag || !AutoPlan.retrySend(autoRunning && !aSingle, msg, subResends, same)) return false;
        AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
        long now = SystemClock.uptimeMillis();
        long wait = POLL;
        if (findAlert(root) != null) {
            subPhase = 1;                       // "Ok", puis ressaisie
        } else if (field == null) {
            return false;
        } else if (isEmptyField(field)) {
            subPhase = 2;                       // toucher le champ et ressaisir
        } else if (subValue.equals(textOf(field).replace(" ", ""))) {
            subPhase = 1;                       // valeur en place: retoucher "J'ai fini"
            subTaps = 0;
            subTapT = now - 2000;
        } else {
            clearField(field);
            subPhase = 2;
            wait = 300;
        }
        subResends++;
        if (msg.startsWith("STOP: champ=") || msg.startsWith("STOP: clavier")) typingFailed = true;
        subOkTries = 0;
        subOkT = 0;
        msgSeenT = 0;
        kbHides = 0;
        subPhaseT = now;
        log(msg + " -> nouvel essai " + subResends + "/" + AutoPlan.MAX_SEND_RETRIES);
        handler.removeCallbacks(submitStep);
        handler.postDelayed(submitStep, wait);
        return true;
    }

    private void finish(String msg) {
        if (busy && msg.startsWith("STOP") && resend(msg)) return;
        if (msg.startsWith("STOP") && subResends >= AutoPlan.MAX_SEND_RETRIES) {
            toast("Index " + subValue + " non confirme apres " + (subResends + 1) + " essais");
        }
        if (msg.startsWith("STOP") && !autoRunning && subKey != null && !subKey.isEmpty()) {
            try {
                Meters.Row r = Meters.find(subKey);
                if (r != null && !r.extra && r.status != Meters.SENT) {
                    String n = AutoRules.keepMaybeSent(r, "index " + subValue + " non confirme: " + msg);
                    if (nameGuess.contains(subKey)) n = n + " | " + AutoRules.OTHER_SCREEN + " (" + subKey + ")";
                    r.status = Meters.ERROR;
                    r.note = n;
                    saveTable(this);
                }
            } catch (Exception ignored) {
            }
        }
        busy = false;
        photoMsgSeen = 0;
        closureFlow = false;
        log(msg);
        if (kbBack) {   // saisie a la main: le clavier revient pour le compteur suivant
            kbBack = false;
            handler.postDelayed(refocus, 1200);
        }
        if (msg.startsWith("STOP")) slowLeft = 8;
        else if (msg.startsWith("FIN OK") && slowLeft > 0) slowLeft--;
        if (msg.startsWith("FIN OK")) recordIndex();
        if (aWaitSubmit) autoSubmitDone(msg);
    }

    /** Memorise dans la base du clavier l'index saisi dans l'application d'origine. */
    private void recordIndex() {
        try {
            if (subKey == null || subKey.isEmpty() || subValue == null || subValue.isEmpty()) return;
            Meters.Row r = subRowRef != null ? subRowRef : Meters.find(subKey);
            if (r == null) {
                String shown = subMeter == null ? "" : subMeter;
                int i = shown.indexOf(':');
                if (i >= 0) shown = shown.substring(i + 1).trim();
                r = Meters.addExtra(shown.isEmpty() ? subKey : shown, subKey);
            }
            final String prevIdx = r.newIdx;
            r.newIdx = subValue;
            r.readAt = "";   // valeur enregistree: nouvelle heure de releve (comme avant, quand la saisie etait copiee)
            shPendRow = null;
            shPendVal = "";
            addWitness(r, subValue);
            lastSentKey = subKey;
            try {
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("lastSent", subKey).apply();
            } catch (Exception ignored) {
            }
            Meters.Row followBase = r;
            if (!r.extra && r.status != Meters.UNLISTED) {
                // compteur cherche a la main dans la meme tournee que la position suivie = simple detour:
                // la position dans l'ordre de la base ne bouge pas (on revient ensuite au compteur attendu)
                Meters.Row pos = lastRow();
                boolean detour = userSearch && pos != null && pos != r
                        && Meters.tourneeOf(pos).equals(Meters.tourneeOf(r)) && !Meters.tourneeOf(r).isEmpty();
                followBase = AutoPlan.followBase(detour, pos, r);
                if (detour) log("SUIVI: detour sur " + r.key + ", position conservee apres " + pos.key);
                else setLastEntered(r);
            }
            if (userSearch) {
                userSearch = false;
                if (!r.extra && !autoRunning) {
                    following = followDb;
                }
            }
            // apres chaque releve manuel on revient automatiquement a l'ordre de la base, meme sans recherche prealable
            if (followDb && AutoPlan.followAfterEveryEntry(followMode) && !autoRunning && !r.extra && r.status != Meters.UNLISTED) following = true;
            if (following && followDb && !autoRunning) {
                followTries = 0;
                handler.removeCallbacks(followCheck);
                if (!r.extra) r.status = Meters.SENT;   // le compteur envoye ne doit jamais redevenir "suivant"
                predictNext(followBase);
            }
            if (!r.extra) {
                r.status = Meters.SENT;
                String gpsMsg = GpsTrack.onSent(this, r);
                if (gpsMsg != null) log(gpsMsg);
                r.note = (r.warn.isEmpty() ? "" : "\u26A0 " + r.warn + " | ") + "saisi: " + subValue
                        + (prevIdx.isEmpty() || sameNumber(prevIdx, subValue) ? ""
                        : " (corrige, etait " + prevIdx + ")");
                if (gpsMsg != null && gpsMsg.startsWith("GPS: point ") && !gpsMsg.contains("existant") && !gpsMsg.contains("annule"))
                    r.note += " | " + gpsMsg.substring(5).replaceAll(" pour [^ ]+", "");
                registerReplacement(r, subKey, subMeter, subValue);
            } else {
                r.note = "absent du tableau, saisi: " + subValue;
            }
            saveTable(this);
        } catch (Exception e) {
            log("enregistrement de l'index: " + e.getMessage());
        }
    }

    /**
     * Compteur remplace sur le terrain: le numero affiche n'est pas dans le tableau mais le nom et
     * l'adresse correspondent a une ligne. On garde les deux numeros et on cree une ligne pour le
     * nouveau compteur, avec son index, pour qu'il apparaisse dans le rapport.
     */
    private void registerReplacement(Meters.Row old, String screenKey, String label, String value) {
        try {
            if (old == null || old.warn.isEmpty() || screenKey == null || screenKey.isEmpty()
                    || screenKey.equals(old.key) || old.extra) return;
            String shown = label == null ? "" : label;
            int i = shown.indexOf(':');
            if (i >= 0) shown = shown.substring(i + 1).trim();
            if (shown.isEmpty()) shown = screenKey;
            String oldNum = old.compteur;
            old.warn = "compteur remplace: ancien " + oldNum + " -> nouveau " + shown;
            if (!old.note.contains("REMPLACE par")) {
                old.note = "REMPLACE par " + shown + " | " + old.note;
            }
            Meters.Row nr = Meters.find(screenKey);
            if (nr == null) nr = Meters.addExtra(shown, screenKey);
            nr.newIdx = value;
            nr.note = "nouveau compteur (remplace " + oldNum + "), saisi: " + value;
            if (nr.tournee.isEmpty()) nr.tournee = Meters.tourneeOf(old);
            log("REMPLACEMENT note: " + oldNum + " -> " + shown + " = " + value);
        } catch (Throwable t) {
            log("remplacement: " + t.getMessage());
        }
    }

    /** L'utilisateur confirme: ce compteur remplace celui du tableau (meme ligne, nouveau numero). */
    public String confirmReplacement() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) {
                return "Ouvrez le compteur dans l'application";
            }
            String id = readMeterId(root);
            Meters.Row r = id.isEmpty() ? null : lookupRow(root, id);
            if (r == null || r.warn.isEmpty() || id.equals(r.key)) return "Aucun remplacement a confirmer";
            String shown = meterLabel(root);
            int i = shown.indexOf(':');
            if (i >= 0) shown = shown.substring(i + 1).trim();
            if (shown.isEmpty()) shown = id;
            String oldNum = r.compteur;
            Meters.rekey(r, id, shown);
            r.warn = "";
            r.note = "REMPLACE confirme: ancien " + oldNum + (r.note.isEmpty() ? "" : " | " + r.note);
            missId = "";
            missRow = null;
            saveTable(this);
            log("REMPLACEMENT confirme: " + oldNum + " -> " + shown);
            refreshStrip();
            return "\u2713 Remplace dans le tableau: " + oldNum + " > " + shown;
        } catch (Throwable t) {
            return "Remplacement impossible: " + t.getMessage();
        }
    }

    // ---------- Completer les index depuis l'onglet Cloturee(s) ----------

    private int syncPhase = 0;
    private long syncT = 0, syncBackT = 0, syncTapT = 0;
    private int syncTabTaps = 0, syncPages = 0, syncStuck = 0;
    private int syncCards = 0, syncFilled = 0, syncFixed = 0, syncMissing = 0;
    private String syncPrevSig = "", syncToday = "";
    private final java.util.HashSet<String> syncSeen = new java.util.HashSet<>();

    // ne JAMAIS ecrire dans le tableau depuis les cartes: elles ne contiennent pas le nouvel index
    private static final boolean SYNC_WRITES = true;
    private boolean syncAll = false;
    private boolean syncAnalyze = false;
    private boolean syncAnalyzeNext = false;

    /** Analyse de la consommation: lit la liste Cloturee(s) sans ouvrir de carte (contrat, compteur, consommation). */
    public void analyzeConso() {
        syncAnalyzeNext = true;
        syncClosed(false);
    }
    private int syncEmpty = 0;
    private boolean gotoDirect = false, gotoDirectTried = false;
    private long gotoStartT = 0;
    private boolean syncProbed = false;
    private final java.util.ArrayList<Object[]> syncQueue = new java.util.ArrayList<>();
    private Object[] syncCur = null;
    private int syncOpened = 0, syncDetailFail = 0;
    private boolean syncOlderSeen = false;
    private String syncProbeText = "";
    private int syncRows = 0, syncEqNew = 0, syncEqOld = 0, syncEqCon = 0;

    public void syncClosed() {
        syncClosed(false);
    }

    /** all=false: seulement aujourd'hui; all=true: tout l'historique de la liste. */
    public void syncClosed(boolean all) {
        syncAll = all;
        if (autoRunning || busy || gotoKey != null || syncPhase != 0 || todoPhase != 0) {
            syncAnalyzeNext = false;
            toast("Occupe: reessayez dans un instant");
            return;
        }
        syncAnalyze = syncAnalyzeNext;
        syncAnalyzeNext = false;
        ensureLoaded(this);
        syncPhase = 1;
        syncT = SystemClock.uptimeMillis();
        syncBackT = 0;
        syncTapT = 0;
        syncTabTaps = 0;
        syncPages = 0;
        syncStuck = 0;
        syncCards = syncFilled = syncFixed = syncMissing = 0;
        syncEmpty = 0;
        syncProbed = false;
        syncProbeText = "";
        syncQueue.clear();
        syncCur = null;
        syncOpened = syncDetailFail = 0;
        syncOlderSeen = false;
        syncRefSet = false;
        syncExitToStart = false;
        syncOutT = 0;
        syncRows = syncEqNew = syncEqOld = syncEqCon = 0;
        syncPrevSig = "";
        syncSeen.clear();
        syncToday = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.FRANCE)
                .format(new java.util.Date());
        stopFlag = false;
        toast("Completer depuis Cloturee(s): demarrage");
        log("SYNC v95: debut (date " + syncToday + ")");
        handler.removeCallbacks(syncStep);
        handler.post(syncStep);
    }

    private void syncEnd(String why) {
        syncPhase = 0;
        saveTable(this);
        final java.io.File cf = new java.io.File(getFilesDir(), "closed.tsv");
        SAVER.execute(() -> Meters.saveClosed(cf));
        String msg = "SYNC " + why + ": " + syncCards + " lus, " + syncFilled + " remplis, "
                + syncFixed + " corriges, " + syncMissing + " hors tableau, " + syncOpened
                + " cartes ouvertes, " + syncDetailFail + " non lues";
        if (syncAnalyze) {
            toast("Analyse: " + syncRows + " consommations lues. Ouvrez le tableau (Outils > Corriger les anciens index)");
            log("ANALYSE consommation: " + syncRows + " cartes lues dans la liste");
            syncAnalyze = false;
        }
        log("SYNC v70 diagnostic: 3e nombre de la carte = nouvel index du tableau pour " + syncEqNew
                + " / ancien index pour " + syncEqOld + " / contrat pour " + syncEqCon
                + " (sur " + syncRows + " cartes rattachees)");
        log(msg);
        toast(msg);
    }

    /** Applique le nouvel index lu dans la fiche d'une carte: remplit un trou ou corrige le tableau. */
    private void syncApply(Meters.Closed cl, String val) {
        cl.idx = String.valueOf(Long.parseLong(val));
        Meters.Row r = Meters.find(cl.key);
        if (r == null) {
            syncMissing++;
            cl.note = "hors tableau";
            Meters.CLOSED.put(cl.key, cl);
            return;
        }
        cl.tournee = Meters.tourneeOf(r);
        if (!cl.conso.matches("\\d{1,9}") && r.oldIdx.matches("\\d{1,9}")
                && Long.parseLong(cl.idx) >= Long.parseLong(r.oldIdx)) {
            cl.conso = String.valueOf(Long.parseLong(cl.idx) - Long.parseLong(r.oldIdx));
        }
        if (r.newIdx.isEmpty()) {
            cl.note = "rempli depuis l'application";
            if (SYNC_WRITES) {
                r.newIdx = cl.idx;
                r.note = "complete depuis Cloturee(s): " + cl.idx + (r.note.isEmpty() ? "" : " | " + r.note);
                if (r.status == Meters.NEW || r.status == Meters.ERROR) r.status = Meters.SENT;
            }
            syncFilled++;
        } else if (!sameNumber(r.newIdx, cl.idx)) {
            cl.note = "corrige (le tableau avait " + r.newIdx + ")";
            if (SYNC_WRITES) {
                r.note = "corrige depuis l'application (etait " + r.newIdx + ")"
                        + (r.note.isEmpty() ? "" : " | " + r.note);
                r.newIdx = cl.idx;
            }
            syncFixed++;
        } else {
            cl.note = "identique";
        }
        Meters.CLOSED.put(cl.key, cl);
    }

    private boolean isSelectedUp(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo q = n;
        for (int up = 0; up < 4 && q != null; up++) {
            if (q.isSelected()) return true;
            q = q.getParent();
        }
        return false;
    }

    private long syncOutT = 0;
    private int syncExit = 0, syncExitTries = 0;
    private long syncExitT = 0, syncTypeT = 0;
    private boolean syncTyped = false;
    private boolean syncRefSet = false;

    private boolean syncExitToStart = false;

    /** Vrai si l'ecran de detail d'une carte est affiche (les ecrans caches restent dans l'arbre de la page web). */
    private boolean detailVisible(AccessibilityNodeInfo root) {
        java.util.ArrayList<String> vt = new java.util.ArrayList<>();
        collectTexts(root, vt, 0);
        for (String x : vt) {
            if (x != null && x.trim().equalsIgnoreCase("Nouvel Index")) return true;
        }
        return false;
    }

    private boolean listVisible(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo b = findId(root, "searchInput", 0);
        return b != null && b.isVisibleToUser();
    }

    private void syncBeginExit(long now) {
        syncPhase = 6;
        syncExit = 0;
        syncExitT = now;
        syncExitTries = 0;
        syncTapT = 0;
        syncTyped = false;
        handler.postDelayed(syncStep, d(250));
    }

    /** Fin du balayage de la liste: s'il y a des cartes en attente, on les lit une par une. */
    private void syncFinishScan(String why) {
        if (syncQueue.isEmpty()) {
            syncEnd(why);
            return;
        }
        log("SYNC: " + why + " - lecture de " + syncQueue.size() + " cartes une par une");
        toast("Lecture de " + syncQueue.size() + " cartes...");
        syncPhase = 5;
        syncT = SystemClock.uptimeMillis();
        syncTyped = false;
        syncTabTaps = 0;
        handler.post(syncStep);
    }

    private void collectExact(AccessibilityNodeInfo n, String s, java.util.ArrayList<AccessibilityNodeInfo> out,
                              int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && t.toString().trim().equalsIgnoreCase(s)) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collectExact(n.getChild(i), s, out, depth + 1);
    }

    private final Runnable syncStep = new Runnable() {
        @Override
        public void run() {
            try {
                step();
            } catch (Throwable e) {
                log("SYNC ERREUR interne: " + e);
                try {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } catch (Throwable ignored) {
                }
                if (syncPhase != 0) syncEnd("erreur interne");
            }
        }

        private void step() {
            if (syncPhase == 0) return;
            if (stopFlag) {
                syncEnd("arrete");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inApp = root != null && APP.equals(String.valueOf(root.getPackageName()));
            if (syncPhase == 1) {
                if (!inApp) {
                    if (now - syncT > 8000) {
                        syncEnd("application non ouverte");
                        return;
                    }
                    handler.postDelayed(this, 200);
                    return;
                }
                if (detailVisible(root)) {
                    log("SYNC: fiche ouverte au depart, sortie par le menu");
                    syncExitToStart = true;
                    syncBeginExit(now);
                    return;
                }
                AccessibilityNodeInfo tab = findText(root, "Cl\u00F4tur\u00E9e", 0);
                if (tab != null && listVisible(root)) {
                    syncPhase = 2;
                    syncT = now;
                    handler.post(this);
                    return;
                }
                AccessibilityNodeInfo go = findText(root, "Continuer", 0);
                if (go != null && now - syncTapT > 900) {
                    syncTapT = now;
                    tapNode(go);
                } else if (go == null && now - syncBackT > 1100) {
                    syncBackT = now;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    log("SYNC: retour vers la liste");
                }
                if (now - syncT > 14000) {
                    syncEnd("liste Interventions introuvable");
                    return;
                }
                handler.postDelayed(this, 200);
                return;
            }
            if (syncPhase == 2) {
                AccessibilityNodeInfo tab = inApp ? findText(root, "Cl\u00F4tur\u00E9e", 0) : null;
                if (tab != null && !isSelectedUp(tab) && syncTabTaps < 3) {
                    if (now - syncTapT > 900) {
                        syncTapT = now;
                        syncTabTaps++;
                        boolean a = tapNode(tab);
                        boolean b = clickUp(tab);
                        log("SYNC: onglet Cloturee(s) touche " + syncTabTaps + " (" + a + "/" + b + ")");
                    }
                    handler.postDelayed(this, 300);
                    return;
                }
                syncPhase = 3;
                syncT = now;
                handler.postDelayed(this, d(700));
                return;
            }
            if (syncPhase == 4) {
                // detail d'une carte: le nouvel index se trouve apres le libelle "Nouvel Index"
                if (!inApp) {
                    // la fenetre peut disparaitre un instant (transition, message flottant): on attend avant de conclure
                    if (syncOutT == 0) syncOutT = now;
                    if (now - syncOutT > 6000) {
                        syncEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                syncOutT = 0;
                Meters.Closed cl = (Meters.Closed) syncCur[0];
                java.util.ArrayList<String> dt = new java.util.ArrayList<>();
                collectTexts(root, dt, 0);
                for (int q = dt.size() - 1; q >= 0; q--) {
                    if (dt.get(q) == null || !dt.get(q).matches("(?s).*[\\p{L}\\p{N}].*")) dt.remove(q);
                }
                String val = "";
                boolean sameMeter = false;
                for (int i = 0; i < dt.size(); i++) {
                    String x = dt.get(i).trim();
                    if (x.equals(cl.meter)) sameMeter = true;
                    if (x.equalsIgnoreCase("Nouvel Index") && i + 1 < dt.size()) {
                        String v = dt.get(i + 1).replaceAll("[\\s.,]", "");
                        if (v.matches("\\d{1,9}")) val = v;
                    }
                }
                if (!val.isEmpty() && sameMeter) {
                    syncApply(cl, val);
                    syncOpened++;
                    syncSeen.add(cl.key);
                    syncBeginExit(now);
                    return;
                }
                if (now - syncT > 5000) {
                    StringBuilder ds = new StringBuilder();
                    for (int q = 0; q < dt.size() && q < 25; q++) {
                        String x = dt.get(q);
                        ds.append(x.length() > 30 ? x.substring(0, 30) : x).append(" | ");
                    }
                    log("SYNC: detail illisible pour " + cl.meter + " (" + dt.size() + " textes): " + ds);
                    syncDetailFail++;
                    syncSeen.add(cl.key);
                    syncBeginExit(now);
                    return;
                }
                handler.postDelayed(this, 250);
                return;
            }
            if (syncPhase == 5) {
                // lecture des cartes en attente, une par une: recherche du compteur dans Cloturee(s), ouverture, lecture
                if (!inApp) {
                    if (syncOutT == 0) syncOutT = now;
                    if (now - syncOutT > 6000) {
                        syncEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                syncOutT = 0;
                if (syncQueue.isEmpty()) {
                    syncEnd("termine");
                    return;
                }
                if (now - syncT > 45000) {
                    syncEnd("delai depasse pendant la lecture des cartes");
                    return;
                }
                AccessibilityNodeInfo box = findId(root, "searchInput", 0);
                if (box == null || !box.isVisibleToUser()) {
                    handler.postDelayed(this, 300);
                    return;
                }
                AccessibilityNodeInfo tab = findText(root, "Cl\u00F4tur\u00E9e", 0);
                if (tab != null && !isSelectedUp(tab) && syncTabTaps < 6) {
                    if (now - syncTapT > 900) {
                        syncTapT = now;
                        syncTabTaps++;
                        tapNode(tab);
                        clickUp(tab);
                        log("SYNC: onglet Cloturee(s) re-touche " + syncTabTaps);
                    }
                    handler.postDelayed(this, 300);
                    return;
                }
                Object[] it = syncQueue.get(0);
                Meters.Closed cl = (Meters.Closed) it[0];
                AccessibilityNodeInfo card = findText(root, cl.meter, 0);
                if (card != null) {
                    syncQueue.remove(0);
                    syncCur = it;
                    tapNode(card);
                    clickUp(card);
                    syncTyped = false;
                    syncTabTaps = 0;
                    syncT = now;
                    syncPhase = 4;
                    handler.postDelayed(this, 900);
                    return;
                }
                if (!syncTyped || now - syncTypeT > 2500) {
                    int tries = (Integer) it[1] + 1;
                    it[1] = tries;
                    if (tries > 3) {
                        log("SYNC: carte introuvable apres 3 recherches: " + cl.meter);
                        syncQueue.remove(0);
                        syncDetailFail++;
                        syncTyped = false;
                        handler.postDelayed(this, 200);
                        return;
                    }
                    String qs = cl.key.length() > 7 ? cl.key.substring(cl.key.length() - 7) : cl.key;
                    Bundle sa = new Bundle();
                    sa.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, qs);
                    box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, sa);
                    syncTyped = true;
                    syncTypeT = now;
                }
                handler.postDelayed(this, 250);
                return;
            }
            if (syncPhase == 6) {
                // sortie de la fiche: icone des 3 traits (haut gauche), puis "Interventions" dans le menu
                if (!inApp) {
                    if (syncOutT == 0) syncOutT = now;
                    if (now - syncOutT > 6000) {
                        syncEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                syncOutT = 0;
                if (listVisible(root) && !detailVisible(root)) {
                    syncPhase = syncExitToStart ? 1 : 5;
                    syncExitToStart = false;
                    syncT = now;
                    syncTyped = false;
                    handler.postDelayed(this, d(400));
                    return;
                }
                if (now - syncExitT > 30000) {
                    syncEnd("sortie de la fiche impossible");
                    return;
                }
                java.util.ArrayList<AccessibilityNodeInfo> items = new java.util.ArrayList<>();
                collectExact(root, "Interventions", items, 0);
                DisplayMetrics dd6 = dm();
                AccessibilityNodeInfo menuItem = null;
                for (AccessibilityNodeInfo mi : items) {
                    Rect b = new Rect();
                    mi.getBoundsInScreen(b);
                    if (b.width() > 0 && b.centerX() > 0 && b.centerX() < dd6.widthPixels * 0.75f
                            && b.centerY() > dd6.heightPixels * 0.05f) {
                        menuItem = mi;
                        break;
                    }
                }
                if (menuItem != null) {
                    if (now - syncTapT > 900) {
                        syncTapT = now;
                        boolean a = tapNode(menuItem);
                        log("SYNC: sortie, 'Interventions' touche (" + a + ")");
                    }
                    handler.postDelayed(this, 400);
                    return;
                }
                if (syncExit == 0 || now - syncTapT > 1600) {
                    syncExit = 1;
                    syncTapT = now;
                    syncExitTries++;
                    if (syncExitTries > 4) {
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        log("SYNC: sortie, menu introuvable, retour systeme");
                        syncExitTries = 0;
                    } else {
                        boolean a = tap(0.052f, 0.026f);
                        log("SYNC: sortie, icone du menu touchee (" + a + ")");
                    }
                }
                handler.postDelayed(this, 350);
                return;
            }
            if (syncPhase == 3) {
                if (!inApp) {
                    // la fenetre peut disparaitre un instant (transition, message flottant): on attend avant de conclure
                    if (syncOutT == 0) syncOutT = now;
                    if (now - syncOutT > 6000) {
                        syncEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                syncOutT = 0;
                java.util.ArrayList<String> t = new java.util.ArrayList<>();
                collectTexts(root, t, 0);
                // l'arbre contient des textes vides entre les lignes: on les retire pour que les positions soient fixes
                for (int q = t.size() - 1; q >= 0; q--) {
                    if (t.get(q) == null || !t.get(q).matches("(?s).*[\\p{L}\\p{N}].*")) t.remove(q);
                }
                boolean older = false;
                StringBuilder sig = new StringBuilder();
                for (int i = 0; i < t.size(); i++) {
                    if (!t.get(i).toLowerCase().contains("onsommation") || i < 6) continue;
                    String date = t.get(i - 1).trim();
                    String contract = t.get(i - 4).trim();
                    String meter = t.get(i - 5).trim();
                    if (contract.matches("[\\d\\s.,]{1,14}")) contract = contract.replaceAll("\\D", "");
                    if (!date.matches("\\d{4}-\\d{2}-\\d{2}.*") || !contract.matches("\\d{1,9}")) continue;
                    String key = Meters.key(meter);
                    sig.append(key).append(';');
                    if (!syncAll && !syncRefSet) {
                        // la liste va du plus recent au plus ancien: sans carte aujourd'hui, le jour de reference
                        // est celui de la premiere carte (dernier jour travaille)
                        syncRefSet = true;
                        String d0 = date.substring(0, 10);
                        if (d0.compareTo(syncToday) < 0) {
                            log("SYNC: aucune carte aujourd'hui, jour de reference " + d0);
                            syncToday = d0;
                        }
                    }
                    if (!syncAll && date.substring(0, 10).compareTo(syncToday) < 0) {
                        older = true;
                        continue;
                    }
                    if (syncSeen.contains(key)) continue;
                    boolean queued = false;
                    for (Object[] q : syncQueue) {
                        if (key.equals(((Meters.Closed) q[0]).key)) queued = true;
                    }
                    if (queued) continue;
                    syncCards++;
                    Meters.Closed cl = new Meters.Closed();
                    cl.key = key;
                    cl.meter = meter;
                    cl.ref = t.get(i - 6).trim();
                    cl.name = t.get(i - 3).trim();
                    cl.address = t.get(i - 2).trim();
                    cl.date = date;
                    cl.conso = t.get(i).replaceAll("\\D", "");
                    cl.days = i + 1 < t.size() && t.get(i + 1).startsWith("Nombre")
                            ? t.get(i + 1).replaceAll("\\D", "") : "";
                    Meters.Row r = Meters.find(key);
                    // aujourd'hui: on ouvre toutes les cartes (remplir + verifier); historique: seulement les trous
                    boolean need = syncAll ? (r != null && r.newIdx.isEmpty()) : true;
                    if (syncAnalyze) {
                        // analyse: la consommation lue dans la liste est conservee, aucune carte n'est ouverte
                        need = false;
                        cl.idx = r != null ? r.newIdx : "";
                        cl.tournee = r != null ? Meters.tourneeOf(r) : "";
                        cl.note = "consommation lue dans la liste de l'application";
                        Meters.CLOSED.put(key, cl);
                        syncRows++;
                    }
                    if (need) syncQueue.add(new Object[]{cl, 0});
                    else syncSeen.add(key);
                }
                if (sig.length() == 0) {
                    // aucune carte reconnue: la liste charge peut-etre encore; on attend et on journalise les textes
                    syncEmpty++;
                    if (syncEmpty == 1 || syncEmpty == 4) {
                        StringBuilder dump = new StringBuilder();
                        for (int q = 0; q < t.size() && q < 40; q++) {
                            String x = t.get(q);
                            dump.append(x.length() > 28 ? x.substring(0, 28) : x).append(" | ");
                        }
                        log("SYNC: aucune carte reconnue (" + t.size() + " textes): " + dump);
                    }
                    if (syncEmpty == 2) {
                        StringBuilder rawd = new StringBuilder();
                        dumpTree(root, rawd, 0, new int[]{0});
                        log("SYNC arbre brut: " + rawd);
                    }
                    if (syncEmpty == 2 || syncEmpty == 4 || syncEmpty == 6) {
                        // l'arbre de la liste web est parfois incomplet: un petit defilement le force a se reconstruire
                        DisplayMetrics dn = dm();
                        Path pn = new Path();
                        boolean up = syncEmpty != 4;
                        pn.moveTo(dn.widthPixels * 0.5f, dn.heightPixels * (up ? 0.66f : 0.50f));
                        pn.lineTo(dn.widthPixels * 0.5f, dn.heightPixels * (up ? 0.50f : 0.66f));
                        dispatchGesture(new GestureDescription.Builder().addStroke(
                                new GestureDescription.StrokeDescription(pn, 0, 300)).build(), null, null);
                        log("SYNC: petit defilement pour reconstruire l'arbre");
                    }
                    if (syncEmpty >= 8) {
                        syncEnd("aucune carte reconnue (voir le texte dans le journal)");
                        return;
                    }
                    handler.postDelayed(this, d(1000));
                    return;
                }
                if (older) syncOlderSeen = true;
                syncPages++;
                if (syncPages % 20 == 0) {
                    toast("Sync: " + syncOpened + " cartes lues, " + syncFilled + " remplis");
                    saveTable(ScanService.this);
                }
                String s2 = sig.toString();
                if (s2.equals(syncPrevSig)) syncStuck++;
                else syncStuck = 0;
                syncPrevSig = s2;
                if (syncOlderSeen) {
                    syncFinishScan("termine (cartes d'un jour precedent atteintes)");
                    return;
                }
                if (syncStuck >= 3) {
                    syncFinishScan("termine (fin de liste)");
                    return;
                }
                if (syncPages > (syncAll ? 3000 : 600)) {
                    syncFinishScan("limite de pages atteinte");
                    return;
                }
                DisplayMetrics dd = dm();
                Path p = new Path();
                p.moveTo(dd.widthPixels * 0.5f, dd.heightPixels * 0.74f);
                p.lineTo(dd.widthPixels * 0.5f, dd.heightPixels * 0.36f);
                dispatchGesture(new GestureDescription.Builder().addStroke(
                        new GestureDescription.StrokeDescription(p, 0, 380)).build(), null, null);
                handler.postDelayed(this, d(900));
            }
        }
    };

    // ---------- Lecture de la liste "A realiser" (meme defilement que la liste Cloturee(s)) ----------
    private int todoPhase = 0;
    private long todoT = 0, todoTapT = 0, todoBackT = 0, todoOutT = 0, todoExitT = 0, todoTypeT = 0;
    private int todoTabTaps = 0, todoPages = 0, todoStuck = 0, todoEmpty = 0, todoTop = 0;
    private int todoExit = 0, todoExitTries = 0, todoDump = 0;
    private int todoCards = 0, todoOpened = 0, todoFail = 0;
    private String todoPrevSig = "";
    private boolean todoDetails = false, todoTyped = false, todoExitToStart = false;
    private final java.util.HashSet<String> todoSeen = new java.util.HashSet<>();
    private final java.util.ArrayList<Meters.Todo> todoQueue = new java.util.ArrayList<>();
    private final java.util.HashMap<String, Integer> todoTries = new java.util.HashMap<>();
    private Meters.Todo todoCur = null;
    private boolean todoInline = false;
    private boolean todoSkipScan = false;
    private int todoSaveN = 0;

    private boolean todoHasUnread() {
        for (Meters.Todo c : Meters.TODO.values()) if (c.detail.isEmpty()) return true;
        return false;
    }

    /** Enregistre la liste lue sans attendre la fin (la session peut etre fermee a tout moment). */
    private void todoSaveSoon(int every) {
        if (++todoSaveN % every != 0) return;
        final java.io.File tf3 = new java.io.File(getFilesDir(), "todo.tsv");
        SAVER.execute(() -> Meters.saveTodo(tf3));
    }
    private long todoBackWaitT = 0;

    /** Lit la liste "A realiser": contrat, compteur, nom, telephone, adresse. details=true ouvre aussi chaque fiche. */
    public void readTodo(boolean details) {
        if (autoRunning || busy || gotoKey != null || syncPhase != 0 || todoPhase != 0) {
            toast("Occupe: reessayez dans un instant");
            return;
        }
        ensureLoaded(this);
        Meters.loadTodo(new java.io.File(getFilesDir(), "todo.tsv"));
        todoDetails = details;
        todoInline = false;   // le retour par la touche Retour n'est pas fiable: on utilise la sortie par le menu
        todoSkipScan = details && todoHasUnread();
        todoPhase = 1;
        todoT = SystemClock.uptimeMillis();
        todoTapT = todoBackT = todoOutT = todoExitT = todoTypeT = 0;
        todoTabTaps = todoPages = todoStuck = todoEmpty = todoTop = 0;
        todoExit = todoExitTries = todoDump = 0;
        todoCards = todoOpened = todoFail = 0;
        todoPrevSig = "";
        todoTyped = false;
        todoExitToStart = false;
        todoSeen.clear();
        todoQueue.clear();
        todoTries.clear();
        todoCur = null;
        stopFlag = false;
        toast("Lecture de A realiser: demarrage");
        log("TODO: debut (fiches " + (details ? "oui" : "non") + ")");
        handler.removeCallbacks(todoStepR);
        handler.post(todoStepR);
    }

    private long todoRelaunchT = 0;
    private boolean todoResume = false;

    /** L'application d'origine n'est plus a l'ecran: on attend, puis on la relance. Vrai = abandon. */
    private boolean todoLost(long now) {
        if (todoOutT == 0) todoOutT = now;
        long w = now - todoOutT;
        if (w > 30000) return true;
        if (w > 8000 && now - todoRelaunchT > 9000) {
            todoRelaunchT = now;
            try {
                android.content.Intent li = getPackageManager().getLaunchIntentForPackage(APP);
                if (li != null) {
                    li.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(li);
                    todoResume = true;
                }
            } catch (Throwable ignored) {
            }
            log("TODO: application hors ecran, relance");
        }
        return false;
    }

    private void todoEnd(String why) {
        todoPhase = 0;
        int filled = Meters.fillFromTodo();
        Meters.resolveIncomplete();
        saveTable(this);
        final java.io.File tf = new java.io.File(getFilesDir(), "todo.tsv");
        SAVER.execute(() -> Meters.saveTodo(tf));
        String msg = "A REALISER " + why + ": " + todoCards + " cartes lues, " + Meters.TODO.size()
                + " en memoire, " + todoOpened + " fiches ouvertes, " + todoFail + " non lues, "
                + filled + " lignes du tableau completees";
        log(msg);
        toast(msg);
    }

    private void todoBeginExit(long now) {
        todoPhase = 6;
        todoExit = 0;
        todoExitT = now;
        todoExitTries = 0;
        todoTapT = 0;
        todoTyped = false;
        handler.postDelayed(todoStepR, d(250));
    }

    /** Apres lecture d'une fiche: retour par la touche Retour (le defilement est conserve) ou sortie par le menu. */
    private void todoAfterRead(long now) {
        if (!todoInline) {
            todoBeginExit(now);
            return;
        }
        todoPhase = 8;
        todoBackWaitT = now;
        todoOutT = 0;
        performGlobalAction(GLOBAL_ACTION_BACK);
        handler.postDelayed(todoStepR, d(700));
    }

    /** Le retour a perdu la position dans la liste: on lit les fiches restantes une par une (recherche). */
    private void todoToQueueMode(long now, String why) {
        log("TODO: " + why + " - lecture des fiches restantes par recherche");
        todoInline = false;
        todoQueue.clear();
        for (Meters.Todo c : Meters.TODO.values()) if (c.detail.isEmpty()) todoQueue.add(c);
        todoExitToStart = false;
        todoBeginExit(now);
    }

    private void todoFinishScan(String why) {
        log("TODO: " + why);
        if ("fin de liste".equals(why) && todoSeen.size() > 0) {
            // la liste de l'application est la reference: ce qui n'y figure plus (deja saisi) quitte la liste
            int gone = 0;
            for (String k : new java.util.ArrayList<>(Meters.TODO.keySet())) {
                if (!todoSeen.contains(k)) {
                    Meters.TODO.remove(k);
                    gone++;
                }
            }
            if (gone > 0) log("TODO: " + gone + " compteurs deja traites retires de la liste");
        }
        if (!todoDetails) {
            todoEnd("termine");
            return;
        }
        todoQueue.clear();
        for (Meters.Todo c : Meters.TODO.values()) if (c.detail.isEmpty()) todoQueue.add(c);
        if (todoQueue.isEmpty()) {
            todoEnd("termine");
            return;
        }
        toast("Lecture de " + todoQueue.size() + " fiches...");
        todoPhase = 5;
        todoT = SystemClock.uptimeMillis();
        todoTyped = false;
        todoTabTaps = 0;
        handler.post(todoStepR);
    }

    private final Runnable todoStepR = new Runnable() {
        @Override
        public void run() {
            try {
                step();
            } catch (Throwable e) {
                log("TODO ERREUR interne: " + e);
                if (todoPhase != 0) todoEnd("erreur interne");
            }
        }

        private void step() {
            if (todoPhase == 0) return;
            if (stopFlag) {
                todoEnd("arrete");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inApp = root != null && APP.equals(String.valueOf(root.getPackageName()));
            if (todoResume && inApp) {
                // l'application est revenue: on repart de la liste (ce qui est deja lu est conserve)
                todoResume = false;
                todoOutT = 0;
                todoExitToStart = false;
                todoPhase = 1;
                todoT = now;
                todoTabTaps = 0;
                log("TODO: application revenue, reprise");
            }
            if (todoPhase == 1) {
                if (!inApp) {
                    if (now - todoT > 8000) {
                        todoEnd("application non ouverte");
                        return;
                    }
                    handler.postDelayed(this, 200);
                    return;
                }
                if (detailVisible(root)) {
                    log("TODO: fiche ouverte au depart, sortie par le menu");
                    todoExitToStart = true;
                    todoBeginExit(now);
                    return;
                }
                AccessibilityNodeInfo tab = findText(root, "Réaliser", 0);
                if (tab != null && listVisible(root)) {
                    todoPhase = 2;
                    todoT = now;
                    handler.post(this);
                    return;
                }
                AccessibilityNodeInfo go = findText(root, "Continuer", 0);
                if (go != null && now - todoTapT > 900) {
                    todoTapT = now;
                    tapNode(go);
                } else if (go == null && now - todoBackT > 1100) {
                    todoBackT = now;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    log("TODO: retour vers la liste");
                }
                if (now - todoT > 14000) {
                    todoEnd("liste Interventions introuvable");
                    return;
                }
                handler.postDelayed(this, 200);
                return;
            }
            if (todoPhase == 2) {
                AccessibilityNodeInfo tab = inApp ? findText(root, "Réaliser", 0) : null;
                if (tab != null && !isSelectedUp(tab) && todoTabTaps < 3) {
                    if (now - todoTapT > 900) {
                        todoTapT = now;
                        todoTabTaps++;
                        boolean a = tapNode(tab);
                        boolean b = clickUp(tab);
                        log("TODO: onglet A Realiser touche " + todoTabTaps + " (" + a + "/" + b + ")");
                    }
                    handler.postDelayed(this, 300);
                    return;
                }
                if (todoSkipScan) {
                    todoSkipScan = false;
                    todoFinishScan("reprise: lecture des fiches non lues");
                    return;
                }
                todoPhase = 7;
                todoTop = 0;
                todoT = now;
                handler.postDelayed(this, d(700));
                return;
            }
            if (todoPhase == 7) {
                // retour en haut de la liste: quelques gestes rapides vers le bas
                if (!inApp) {
                    handler.postDelayed(this, 300);
                    return;
                }
                if (todoTop >= 10) {
                    todoPhase = 3;
                    todoT = now;
                    handler.postDelayed(this, d(700));
                    return;
                }
                todoTop++;
                DisplayMetrics dt7 = dm();
                Path p7 = new Path();
                p7.moveTo(dt7.widthPixels * 0.5f, dt7.heightPixels * 0.40f);
                p7.lineTo(dt7.widthPixels * 0.5f, dt7.heightPixels * 0.85f);
                dispatchGesture(new GestureDescription.Builder().addStroke(
                        new GestureDescription.StrokeDescription(p7, 0, 120)).build(), null, null);
                handler.postDelayed(this, d(550));
                return;
            }
            if (todoPhase == 3) {
                if (!inApp) {
                    if (todoLost(now)) {
                        todoEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                todoOutT = 0;
                java.util.ArrayList<String> t = new java.util.ArrayList<>();
                collectTexts(root, t, 0);
                for (int q = t.size() - 1; q >= 0; q--) {
                    if (t.get(q) == null || !t.get(q).matches("(?s).*[\\p{L}\\p{N}].*")) t.remove(q);
                }
                StringBuilder sig = new StringBuilder();
                java.util.ArrayList<String> shown = new java.util.ArrayList<>();
                for (int i = 0; i < t.size(); i++) {
                    if (!t.get(i).trim().startsWith("Nombre de jours")) continue;
                    Meters.Todo c = Meters.parseTodoCard(t, i);
                    if (c == null) continue;
                    sig.append(c.key).append(';');
                    shown.add(c.key);
                    Meters.Todo old = Meters.TODO.get(c.key);
                    if (old != null) {
                        // on garde ce qui a deja ete lu dans la fiche
                        if (!old.detail.isEmpty()) {
                            if (c.phone.isEmpty()) c.phone = old.phone;
                            if (!old.address.isEmpty()) c.address = old.address;
                            c.detail = old.detail;
                        }
                    }
                    Meters.TODO.put(c.key, c);
                    if (todoSeen.add(c.key)) todoCards++;
                }
                if (todoDetails && todoInline && sig.length() > 0) {
                    // on entre dans chaque carte visible dont la fiche n'a pas encore ete lue, puis on revient et on continue
                    for (String k : shown) {
                        Meters.Todo c2 = Meters.TODO.get(k);
                        if (c2 == null || !c2.detail.isEmpty()) continue;
                        AccessibilityNodeInfo node = findText(root, c2.meter, 0);
                        if (node == null || !node.isVisibleToUser()) continue;
                        todoCur = c2;
                        tapNode(node);
                        clickUp(node);
                        todoPhase = 4;
                        todoT = now;
                        handler.postDelayed(this, 900);
                        return;
                    }
                }
                if (sig.length() == 0) {
                    todoEmpty++;
                    if (todoEmpty == 1) {
                        StringBuilder dump = new StringBuilder();
                        for (int q = 0; q < t.size() && q < 40; q++) {
                            String x = t.get(q);
                            dump.append(x.length() > 28 ? x.substring(0, 28) : x).append(" | ");
                        }
                        log("TODO: aucune carte reconnue (" + t.size() + " textes): " + dump);
                    }
                    if (todoEmpty == 2 || todoEmpty == 4 || todoEmpty == 6) {
                        DisplayMetrics dn = dm();
                        Path pn = new Path();
                        boolean up = todoEmpty != 4;
                        pn.moveTo(dn.widthPixels * 0.5f, dn.heightPixels * (up ? 0.66f : 0.50f));
                        pn.lineTo(dn.widthPixels * 0.5f, dn.heightPixels * (up ? 0.50f : 0.66f));
                        dispatchGesture(new GestureDescription.Builder().addStroke(
                                new GestureDescription.StrokeDescription(pn, 0, 300)).build(), null, null);
                    }
                    if (todoEmpty >= 8) {
                        todoEnd("aucune carte reconnue (voir le journal)");
                        return;
                    }
                    handler.postDelayed(this, d(1000));
                    return;
                }
                todoEmpty = 0;
                todoPages++;
                if (todoPages % 5 == 0) {
                    toast("A realiser: " + todoCards + " cartes lues");
                    final java.io.File tf2 = new java.io.File(getFilesDir(), "todo.tsv");
                    SAVER.execute(() -> Meters.saveTodo(tf2));
                }
                String s2 = sig.toString();
                if (s2.equals(todoPrevSig)) todoStuck++;
                else todoStuck = 0;
                todoPrevSig = s2;
                if (todoStuck >= 3) {
                    todoFinishScan("fin de liste");
                    return;
                }
                if (todoPages > 900) {
                    todoFinishScan("limite de pages atteinte");
                    return;
                }
                DisplayMetrics dd = dm();
                Path p = new Path();
                p.moveTo(dd.widthPixels * 0.5f, dd.heightPixels * 0.74f);
                p.lineTo(dd.widthPixels * 0.5f, dd.heightPixels * 0.36f);
                dispatchGesture(new GestureDescription.Builder().addStroke(
                        new GestureDescription.StrokeDescription(p, 0, 380)).build(), null, null);
                handler.postDelayed(this, d(900));
                return;
            }
            if (todoPhase == 5) {
                if (!inApp) {
                    if (todoLost(now)) {
                        todoEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                todoOutT = 0;
                if (todoQueue.isEmpty()) {
                    todoEnd("termine");
                    return;
                }
                if (now - todoT > 45000) {
                    todoEnd("delai depasse pendant la lecture des fiches");
                    return;
                }
                AccessibilityNodeInfo box = findId(root, "searchInput", 0);
                if (box == null || !box.isVisibleToUser()) {
                    handler.postDelayed(this, 300);
                    return;
                }
                AccessibilityNodeInfo tab = findText(root, "Réaliser", 0);
                if (tab != null && !isSelectedUp(tab) && todoTabTaps < 6) {
                    if (now - todoTapT > 900) {
                        todoTapT = now;
                        todoTabTaps++;
                        tapNode(tab);
                        clickUp(tab);
                    }
                    handler.postDelayed(this, 300);
                    return;
                }
                Meters.Todo cl = todoQueue.get(0);
                AccessibilityNodeInfo card = findText(root, cl.meter, 0);
                if (card != null) {
                    todoQueue.remove(0);
                    todoCur = cl;
                    tapNode(card);
                    clickUp(card);
                    todoTyped = false;
                    todoTabTaps = 0;
                    todoT = now;
                    todoPhase = 4;
                    handler.postDelayed(this, 500);
                    return;
                }
                if (!todoTyped || now - todoTypeT > 2500) {
                    Integer tr = todoTries.get(cl.key);
                    int tries = (tr == null ? 0 : tr) + 1;
                    todoTries.put(cl.key, tries);
                    if (tries > 3) {
                        log("TODO: carte introuvable apres 3 recherches: " + cl.meter);
                        todoQueue.remove(0);
                        cl.detail = "non";
                        todoFail++;
                        todoTyped = false;
                        handler.postDelayed(this, 200);
                        return;
                    }
                    String qs = cl.key.length() > 7 ? cl.key.substring(cl.key.length() - 7) : cl.key;
                    Bundle sa = new Bundle();
                    sa.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, qs);
                    box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, sa);
                    todoTyped = true;
                    todoTypeT = now;
                }
                handler.postDelayed(this, 250);
                return;
            }
            if (todoPhase == 4) {
                // fiche ouverte: on LIT seulement (nom, adresse, telephone), rien n'est saisi ni envoye
                if (!inApp) {
                    if (todoLost(now)) {
                        todoEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                todoOutT = 0;
                java.util.ArrayList<String> dt = new java.util.ArrayList<>();
                collectTexts(root, dt, 0);
                for (int q = dt.size() - 1; q >= 0; q--) {
                    if (dt.get(q) == null || !dt.get(q).matches("(?s).*[\\p{L}\\p{N}].*")) dt.remove(q);
                }
                boolean sameMeter = false;
                for (String x : dt) if (x.contains(todoCur.meter)) sameMeter = true;
                if (sameMeter && detailVisible(root)) {
                    if (todoDump < 3) {
                        todoDump++;
                        StringBuilder ds = new StringBuilder();
                        for (int q = 0; q < dt.size() && q < 40; q++) {
                            String x = dt.get(q);
                            ds.append(x.length() > 34 ? x.substring(0, 34) : x).append(" | ");
                        }
                        log("TODO fiche " + todoCur.meter + " (" + dt.size() + " textes): " + ds);
                    }
                    Meters.parseTodoDetail(dt, todoCur);
                    todoOpened++;
                    todoSaveSoon(3);
                    todoAfterRead(now);
                    return;
                }
                if (now - todoT > 5000) {
                    log("TODO: fiche illisible pour " + todoCur.meter + " (" + dt.size() + " textes)");
                    todoCur.detail = "non";
                    todoFail++;
                    todoAfterRead(now);
                    return;
                }
                handler.postDelayed(this, 150);
                return;
            }
            if (todoPhase == 8) {
                if (!inApp) {
                    if (todoLost(now)) {
                        todoEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                todoOutT = 0;
                if (listVisible(root) && !detailVisible(root)) {
                    if (todoCur != null && findText(root, todoCur.meter, 0) == null) {
                        todoToQueueMode(now, "position perdue apres le retour");
                        return;
                    }
                    todoPrevSig = "";
                    todoStuck = 0;
                    todoPhase = 3;
                    todoT = now;
                    handler.postDelayed(this, d(500));
                    return;
                }
                if (now - todoBackWaitT > 3000) {
                    todoToQueueMode(now, "la touche Retour ne quitte pas la fiche");
                    return;
                }
                handler.postDelayed(this, 300);
                return;
            }
            if (todoPhase == 6) {
                if (!inApp) {
                    if (todoLost(now)) {
                        todoEnd("application quittee");
                    } else {
                        handler.postDelayed(this, 300);
                    }
                    return;
                }
                todoOutT = 0;
                if (listVisible(root) && !detailVisible(root)) {
                    todoPhase = todoExitToStart ? 1 : 5;
                    todoExitToStart = false;
                    todoT = now;
                    todoTyped = false;
                    handler.postDelayed(this, d(120));
                    return;
                }
                if (now - todoExitT > 30000) {
                    todoEnd("sortie de la fiche impossible");
                    return;
                }
                java.util.ArrayList<AccessibilityNodeInfo> items = new java.util.ArrayList<>();
                collectExact(root, "Interventions", items, 0);
                DisplayMetrics dd6 = dm();
                AccessibilityNodeInfo menuItem = null;
                for (AccessibilityNodeInfo mi : items) {
                    Rect b = new Rect();
                    mi.getBoundsInScreen(b);
                    if (b.width() > 0 && b.centerX() > 0 && b.centerX() < dd6.widthPixels * 0.75f
                            && b.centerY() > dd6.heightPixels * 0.05f) {
                        menuItem = mi;
                        break;
                    }
                }
                if (menuItem != null) {
                    if (now - todoTapT > 900) {
                        todoTapT = now;
                        tapNode(menuItem);
                    }
                    handler.postDelayed(this, 400);
                    return;
                }
                if (todoExit == 0 || now - todoTapT > 1600) {
                    todoExit = 1;
                    todoTapT = now;
                    todoExitTries++;
                    if (todoExitTries > 4) {
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        todoExitTries = 0;
                    } else {
                        tap(0.052f, 0.026f);
                    }
                }
                handler.postDelayed(this, 350);
            }
        }
    };

    private static boolean sameNumber(String a, String b) {
        if (a == null || b == null) return false;
        if (!a.matches("\\d{1,9}") || !b.matches("\\d{1,9}")) return false;
        return Long.parseLong(a) == Long.parseLong(b);
    }

    /** Option: envoyer sans attendre quand l'index tape est complet et normal pour ce compteur (saisie a la main). */
    public static boolean instantOk = false;

    /** Appele par le clavier juste apres un chiffre: l'index est-il complet et normal ? Ne fait que lire. */
    public boolean instantReady(String v) {
        try {
            if (!instantOk || !Smart.on || autoRunning || busy || v == null) return false;
            ensureLoaded(this);
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return false;
            if (findId(root, "searchInput", 0) != null || findId(root, "modelInputIdx", 0) == null) return false;
            if (findAlert(root) != null || findText(root, "Photo obligatoire", 0) != null) return false;
            String id = readMeterId(root);
            Meters.Row r = id.isEmpty() ? null : lookupRow(root, id);
            if (r == null || !r.oldIdx.matches("\\d{3,9}") || !v.matches("\\d{3,9}") || nameGuess.contains(id)) return false;
            boolean out = manualOut(r, Long.parseLong(r.oldIdx), Long.parseLong(v));
            return AutoPlan.instantOk(true, r.oldIdx, v, out);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Appele par le clavier: faut-il envoyer tout seul le nombre tape ? */
    public boolean autoOk(String v) {
        try {
            if (autoRunning || busy) return false;
            ensureLoaded(this);
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return true;
            // Recherche d'un compteur (ou tout ecran sans champ "nouvel index"): ce qu'on tape n'est PAS un index,
            // on ne valide jamais tout seul (sinon le numero cherche serait envoye comme index quand l'ecran Releve s'ouvre).
            if (findId(root, "searchInput", 0) != null || findId(root, "modelInputIdx", 0) == null) {
                log("OK auto annule: ecran de recherche ou sans champ index");
                return false;
            }
            String id = readMeterId(root);
            Meters.Row r = id.isEmpty() ? null : lookupRow(root, id);
            if (r == null || !r.oldIdx.matches("\\d{1,9}") || !v.matches("\\d{1,9}")) {
                holdT = 0;
                return true;
            }
            long o = Long.parseLong(r.oldIdx);
            long n = Long.parseLong(v);
            if (manualOut(r, o, n)) {
                holdT = SystemClock.uptimeMillis();
                log("attente: " + v + (n < o ? " trop bas par rapport a l'ancien " : " trop haut par rapport a l'ancien ") + o
                        + " (" + Smart.describe(r) + " / -" + maxDrop + ", valider a la main)");
                refreshStrip();
                return false;
            }
            holdT = 0;
            return true;
        } catch (Exception e) {
            return true;
        }
    }

    private void toast(String m) {
        try {
            android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    /** Demarre le flux automatique pour un seul compteur, puis s'arrete au suivant. */
    private boolean startFromRow(Meters.Row rr, String key, String value, boolean annotationFlow) {
        aRow = rr;
        aId = key;
        aValue = value;
        aSingle = true;
        aOvAnn = null;
        aOvAnom = null;
        aSeen.clear();
        aSent = 0;
        aSkipped = 0;
        aWaitSubmit = false;
        closureFlow = false;
        stopFlag = false;
        t0 = SystemClock.uptimeMillis();
        autoRunning = true;
        log("egal a l'ancien index: " + (annotationFlow ? "annotation " + rr.annotation
                : "anomalie " + rr.anomaly) + " (tableau)");
        if (annotationFlow) {
            aAnRetry = 0;
            aGo(A_AN_OPEN, 100);
        } else {
            aArrow = 0;
            aGo(A_ZL_ARROW, 100);
        }
        return true;
    }

    /** Bouton "+ COMPTEUR" du clavier: ouvre la saisie d'un compteur non repertorie. */
    public void openAddMeter() {
        ensureLoaded(this);
        String tournee = "";
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && APP.equals(String.valueOf(root.getPackageName()))) {
                String id = readMeterId(root);
                Meters.Row r = id.isEmpty() ? null : lookupRow(root, id);
                if (r != null) tournee = Meters.tourneeOf(r);
            }
        } catch (Exception ignored) {
        }
        if (tournee.isEmpty()) tournee = Meters.lastTournee;
        android.content.Intent i = new android.content.Intent(this, AddMeterActivity.class);
        i.putExtra("tournee", tournee);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    /**
     * Note l'anomalie du compteur affiche dans NOTRE base (tableau, export Excel) sans rien toucher dans
     * l'application d'origine. 0 = local inhabite, 1 = compteur bloque, 2 = inaccessible, 3 = abonne absent.
     */
    public String noteAnomaly(int kind) {
        ensureLoaded(this);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) {
            return "Ouvrez d'abord l'ecran Releve";
        }
        String id = readMeterId(root);
        if (id.isEmpty()) return "Numero de compteur illisible";
        Meters.Row r = lookupRow(root, id);
        if (r == null) {
            String label = meterLabel(root);
            int i = label.indexOf(':');
            String shown = i >= 0 ? label.substring(i + 1).trim() : label;
            r = Meters.addExtra(shown.isEmpty() ? id : shown, id);
        }
        String what;
        if (kind == 0) {
            r.annotation = "LOCAL INHABITE";
            what = "local inhabite";
        } else if (kind == 3) {
            r.annotation = "ABONNE ABSENT";
            what = "abonne absent";
        } else if (kind == 1) {
            r.anomaly = "COMPTEUR BLOQUE";
            what = "compteur bloque";
            if (r.newIdx.isEmpty() && r.oldIdx.matches("\\d{1,9}")) r.newIdx = r.oldIdx;
        } else {
            r.anomaly = "COMPTEUR INACCESSIBLE";
            what = "compteur inaccessible";
        }
        String stamp = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.FRANCE)
                .format(new java.util.Date());
        r.note = "anomalie notee (" + stamp + "), non envoyee" + (r.note.isEmpty() ? "" : " | " + r.note);
        saveTable(this);
        log("ANOMALIE notee dans la base: " + what + ", " + id);
        return "\u2713 Not\u00E9 : " + what + " (" + id + ")";
    }

    /** Bouton ANOMALIE du clavier: 0 = local inhabite, 1 = compteur bloque, 2 = inaccessible. */
    public void startManualAnomaly(int kind) {
        ensureLoaded(this);
        if (autoRunning || busy) {
            toast("Une automatisation est deja en cours");
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))
                || findId(root, "modelInputIdx", 0) == null) {
            toast("Ouvrez d'abord l'ecran Releve");
            return;
        }
        String id = readMeterId(root);
        if (id.isEmpty()) {
            toast("Numero de compteur illisible");
            return;
        }
        if (!live) {
            log("ANOMALIE: mode SIMULATION, rien n'est touche");
            toast("Mode SIMULATION: activez le mode REEL");
            return;
        }
        Meters.Row r = lookupRow(root, id);
        if (r == null) {
            String label = meterLabel(root);
            int i = label.indexOf(':');
            String shown = i >= 0 ? label.substring(i + 1).trim() : label;
            r = Meters.addExtra(shown.isEmpty() ? id : shown, id);
        }
        String val = "";
        if (kind == 0) {
            val = r.oldIdx;
            KeyboardService k = KeyboardService.instance;
            if (!val.matches("\\d{1,9}") && k != null) val = k.typedValue();
            if (!val.matches("\\d{1,9}")) {
                toast("Ancien index inconnu: tapez l'index puis reessayez");
                return;
            }
        }
        if (kind != 0) {
            AccessibilityNodeInfo fld = findId(root, "modelInputIdx", 0);
            if (fld != null && !isEmptyField(fld)) clearField(fld);
        }
        aRow = r;
        aId = id;
        aValue = val;
        if (kind == 0) r.annotation = "LOCAL INHABITE";
        else if (kind == 1) r.anomaly = "COMPTEUR BLOQUE";
        else r.anomaly = "COMPTEUR INACCESSIBLE";
        saveTable(this);
        aSingle = true;
        aOvAnn = kind == 0 ? "LOCAL INHABITE" : null;
        aOvAnom = kind == 1 ? "COMPTEUR BLOQUE" : (kind == 2 ? "COMPTEUR INACCESSIBLE" : null);
        aSeen.clear();
        aSent = 0;
        aSkipped = 0;
        aWaitSubmit = false;
        closureFlow = false;
        stopFlag = false;
        t0 = SystemClock.uptimeMillis();
        autoRunning = true;
        log("ANOMALIE manuelle: " + (kind == 0 ? "local inhabite (index " + val + ")"
                : (kind == 1 ? "compteur bloque" : "compteur inaccessible")) + ", " + id);
        if (kind == 0) {
            aAnRetry = 0;
            aGo(A_AN_OPEN, 100);
        } else {
            aArrow = 0;
            aGo(A_ZL_ARROW, 100);
        }
    }

    private String textOf(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        return t == null ? "" : t.toString().trim();
    }

    /** Message "Attention": index juge trop eleve OU index egal au precedent. */
    private AccessibilityNodeInfo findAlert(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo a = findText(root, "jug", 0);
        if (a == null) a = findText(root, "gal au pr", 0);
        if (a == null) a = findText(root, "saisir \u00e0 nouveau", 0);
        if (a == null) a = findText(root, "saisir a nouveau", 0);
        return a;
    }

    private boolean isEmptyField(AccessibilityNodeInfo n) {
        String t = textOf(n);
        return t.length() == 0 || t.equalsIgnoreCase("Index");
    }

    private String meterLabel(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo m = findText(root, "compteur :", 0);
        return m == null ? "" : textOf(m);
    }

    private boolean tapNode(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        wm.getDefaultDisplay().getRealMetrics(dm);
        if (r.width() <= 0 || r.height() <= 0) return false;
        if (r.centerX() < 0 || r.centerX() > dm.widthPixels) return false;
        if (r.centerY() < 0 || r.centerY() > dm.heightPixels) return false;
        return tapAbs(r.centerX(), r.centerY());
    }

    // ---------- Photo ----------

    private void startPhoto() {
        busy = true;
        photoPhase = 1;
        photoBackT = 0;
        photoTaps = 0;
        photoSnap = 0;
        camShots = 0;
        photoLabel = subMeter;
        photoT = SystemClock.uptimeMillis();
        photoStart = photoT;
        photoConfirmed = false;
        log("PHOTO: OK touche, ouverture de l'appareil photo");
        handler.postDelayed(photoStep, 500);
    }

    private final Runnable photoStep = new Runnable() {
        @Override
        public void run() {
            if (stopFlag) {
                photoPhase = 0;
                finish("arret demande (photo)");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String pkg = root == null ? "" : String.valueOf(root.getPackageName());
            boolean inApp = APP.equals(pkg);
            // on recommence les touchers tant que la photo n'est pas prise (a la main: 60 s au plus)
            boolean single = !(autoRunning && !aSingle);
            if (single && now - photoStart > 60000) {
                photoPhase = 0;
                finish("STOP: photo non validee apres 60 s, rien n'est envoye");
                return;
            }
            boolean cam = root != null && !inApp && pkg.toLowerCase().contains("camera");

            if (photoPhase == 1) {
                if (inApp && (closureFlow || findText(root, "Photo obligatoire", 0) == null)) {
                    if (closureFlow) tapCameraClosure();
                    else tapCamera();
                    photoPhase = 2;
                    photoT = now;
                    handler.postDelayed(photoStep, 300);
                    return;
                }
                if (inApp && now - photoT > 1500) {
                    AccessibilityNodeInfo okw = findExact(root, "Ok", 0);
                    if (okw != null) tapNode(okw);
                    photoT = now;
                    log("PHOTO: message encore la, Ok re-touche");
                }
                if (now - photoT > 3000) {
                    photoPhase = 0;
                    finish("STOP: fenetre photo non fermee");
                    return;
                }
            } else if (photoPhase == 2) {
                if (root != null && !inApp && pkg.length() > 0) {
                    photoPhase = 3;
                    photoT = now;
                    log("PHOTO: appareil ouvert (" + pkg + ")");
                    handler.postDelayed(photoStep, PHOTO_DELAY_MS);
                    return;
                }
                if (inApp && now - photoT > 2500) {
                    if (!closureFlow && findText(root, "Photo obligatoire", 0) != null) {
                        photoPhase = 1;
                        photoT = now;
                        handler.postDelayed(photoStep, POLL);
                        return;
                    }
                    if (closureFlow || findId(root, "modelInputIdx", 0) != null) {
                        log("PHOTO: l'appareil ne s'est pas ouvert, bouton re-touche");
                        if (closureFlow) tapCameraClosure();
                        else tapCamera();
                        photoT = now;
                        handler.postDelayed(photoStep, 300);
                        return;
                    }
                }
                if (now - photoT > 5000) {
                    photoPhase = 0;
                    finish("STOP: l'appareil photo ne s'ouvre pas");
                    return;
                }
            } else if (photoPhase == 3) {
                if (inApp) {   // jamais de declencheur hors de l'appareil photo
                    photoPhase = 5;
                    photoT = now;
                    handler.postDelayed(photoStep, 100);
                    return;
                }
                camShots++;
                boolean ok = tap(0.5f, 0.856f);
                log("PHOTO: declencheur touche (" + ok + ")");
                photoPhase = 4;
                photoT = now;
                photoDumped = false;
                handler.postDelayed(photoStep, 500);
                return;
            } else if (photoPhase == 4) {
                // On n'appuie sur "valider" que lorsque son indicateur est visible.
                if (inApp) {
                    // l'appareil photo s'est deja ferme tout seul
                    log("PHOTO: retour a l'application sans validation");
                    photoPhase = 5;
                    photoT = now;
                    handler.postDelayed(photoStep, 100);
                    return;
                }
                if (root != null && pkg.length() > 0) {
                    AccessibilityNodeInfo cf = findConfirm(root, 0);
                    if (cf != null) {
                        // copie de la photo (avec bandeau) AVANT de valider, sans retarder la suite
                        if (photoProof && photoSnap == 0) {
                            photoSnap = 1;
                            photoSnapT = now;
                            snapProof();
                            handler.postDelayed(photoStep, 40);
                            return;
                        }
                        if (photoSnap == 1 && now - photoSnapT < 900) {
                            handler.postDelayed(photoStep, 40);
                            return;
                        }
                        photoSnap = 0;
                        boolean ok = tapNode(cf);
                        photoConfirmed = true;
                        log("PHOTO: indicateur de validation trouve, touche (" + ok + ")");
                        photoPhase = 5;
                        photoT = now;
                        handler.postDelayed(photoStep, 500);
                        return;
                    }
                    if (cam && AutoPlan.reshoot(autoRunning, now - photoT, camShots)) {
                        log("PHOTO: pas de validation, declencheur a retoucher");
                        photoPhase = 3;
                        handler.postDelayed(photoStep, 100);
                        return;
                    }
                    if (!photoDumped && now - photoT > 3000) {
                        photoDumped = true;
                        StringBuilder sb = new StringBuilder();
                        dump(root, 0, sb);
                        log("PHOTO: indicateur introuvable apres 3 s, ecran de l'appareil:\n" + sb);
                    }
                    if (now - photoT > 7000) {
                        boolean ok = tap(0.793f, 0.862f);
                        photoConfirmed = true;
                        log("PHOTO: toujours rien apres 7 s, toucher de secours (" + ok + ")");
                        photoPhase = 5;
                        photoT = now;
                        handler.postDelayed(photoStep, 500);
                        return;
                    }
                }
            } else if (photoPhase == 5) {
                if (cam) {   // l'appareil est encore la: valider, sinon reprendre la photo
                    if (now - photoT > 1500) {
                        photoT = now;
                        AccessibilityNodeInfo again = findConfirm(root, 0);
                        if (again != null) {
                            log("PHOTO: valider re-touche (" + tapNode(again) + ")");
                        } else if (photoTaps < 3) {
                            photoTaps++;
                            log("PHOTO: valider re-touche (" + tap(0.793f, 0.862f) + ")");
                        } else {
                            photoTaps = 0;
                            photoPhase = 3;
                            log("PHOTO: toujours dans l'appareil, nouvelle photo");
                        }
                    }
                    handler.postDelayed(photoStep, 500);
                    return;
                }
                // a la main: appareil ferme sans validation = pas de photo (en groupe: inchange)
                if (inApp && single && !photoConfirmed) {
                    photoPhase = 0;
                    finish("STOP: photo non validee, rien n'est envoye");
                    return;
                }
                if (closureFlow) {
                    if (inApp && findText(root, "Cl\u00f4turer l", 0) != null) {
                        photoPhase = 0;
                        closureFlow = false;
                        log("PHOTO: retour a la cloture");
                        autoClosureBack();
                        return;
                    }
                } else if (inApp && findId(root, "modelInputIdx", 0) != null) {
                    // laisser l'ecran se stabiliser avant de reprendre
                    if (photoBackT == 0) {
                        photoBackT = now;
                        handler.postDelayed(photoStep, 450);
                        return;
                    }
                    if (now - photoBackT < 450) {
                        handler.postDelayed(photoStep, POLL);
                        return;
                    }
                    photoBackT = 0;
                    photoPhase = 0;
                    busy = false;
                    afterPhoto = true;
                    markPhoto(subKey);
                    log("PHOTO: retour au releve, nouvelle validation");
                    if (!submit(subValue)) finish("STOP: nouvel envoi impossible apres la photo");
                    return;
                }
                if (now - photoT > 1500 && photoTaps < 3) {
                    photoTaps++;
                    photoT = now;
                    boolean ok2 = tap(0.793f, 0.862f);
                    log("PHOTO: valider re-touche (" + ok2 + ")");
                    handler.postDelayed(photoStep, 500);
                    return;
                }
                if (now - photoT > 3000) {
                    photoPhase = 0;
                    finish("STOP: retour au releve impossible");
                    return;
                }
            }
            handler.postDelayed(photoStep, POLL);
        }
    };

    private boolean photoDumped = false;
    private String photoLabel = "";
    private long photoStart = 0;
    private boolean photoConfirmed = false;
    private long photoBackT = 0;

    // ---------- Copie de la photo avec bandeau (preuve) ----------

    /** Copie de chaque photo avec bandeau (compteur, contrat, client): activee par defaut. */
    public static boolean photoProof = false;
    private int photoSnap = 0;      // 0 = rien, 1 = capture en cours
    private long photoSnapT = 0;

    /** Photo prise par l'automatisation: compteur en cours de traitement. */
    private void snapProof() {
        final Meters.Row r = autoRunning && aRow != null ? aRow : subRowRef;
        final String id = autoRunning && aId != null && !aId.isEmpty() ? aId : subKey;
        snapProofFor(r, id);
    }

    private void snapProofFor(Meters.Row r, String id) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            log("PHOTO: copie impossible (Android 11 minimum)");
            photoSnap = 0;
            return;
        }
        final String compteur = r != null && !r.compteur.isEmpty() ? r.compteur : (id == null ? "" : id);
        final String contrat = r == null ? "" : Meters.contractOf(r);
        final String tournee = r == null ? "" : Meters.tourneeOf(r);
        // petit delai: laisse finir la transition de l'ecran de confirmation
        snap30(r, compteur, contrat, tournee);
    }

    @android.annotation.TargetApi(30)
    private void snap30(final Meters.Row row, final String compteur, final String contrat,
                        final String tournee) {
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, SHOT_EXEC,
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult res) {
                            android.graphics.Bitmap copy = null;
                            try {
                                android.graphics.Bitmap hw = android.graphics.Bitmap
                                        .wrapHardwareBuffer(res.getHardwareBuffer(), res.getColorSpace());
                                if (hw != null) {
                                    copy = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                    hw.recycle();
                                }
                                res.getHardwareBuffer().close();
                            } catch (Throwable t) {
                                log("PHOTO: copie echouee (" + t.getMessage() + ")");
                            }
                            photoSnap = 0;
                            if (copy == null) return;
                            final android.graphics.Bitmap shot = copy;
                            new Thread(() -> saveProof(shot, row, compteur, contrat, tournee)).start();
                        }

                        @Override
                        public void onFailure(int code) {
                            photoSnap = 0;
                            log("PHOTO: capture d'ecran refusee (code " + code + ")");
                        }
                    });
        } catch (Throwable t) {
            photoSnap = 0;
            log("PHOTO: capture impossible (" + t.getMessage() + ")");
        }
    }

    /** La capture est copiee hors du fil principal (sinon le clavier gele sur les telephones lents). */
    private static final java.util.concurrent.Executor SHOT_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private float fitSize(android.graphics.Paint pt, String text, float max, float min, float avail) {
        float sz = max;
        while (sz > min) {
            pt.setTextSize(sz);
            if (pt.measureText(text) <= avail) break;
            sz -= 1f;
        }
        pt.setTextSize(sz);
        return sz;
    }

    /** Dessine le bandeau sous la capture et l'enregistre dans Pictures/Releve (galerie). */
    private void saveProof(android.graphics.Bitmap shot, Meters.Row row, String compteur,
                           String contrat, String tournee) {
        try {
            int w = shot.getWidth(), h = shot.getHeight();
            int pad = Math.max(14, w / 36);
            String when = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.FRANCE)
                    .format(new java.util.Date());
            java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            lines.add("N\u00B0 compteur : " + compteur);
            if (!contrat.isEmpty()) lines.add("Contrat : " + contrat);
            lines.add(when + (tournee.isEmpty() ? "" : "   |   Tourn\u00E9e " + tournee));

            android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setColor(0xFFFFFFFF);
            pt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            float avail = w - 2f * pad;
            float[] size = new float[lines.size()];
            float total = pad * 1.4f;
            for (int i = 0; i < lines.size(); i++) {
                float max = i == 0 ? w / 15f : w / 22f;
                size[i] = fitSize(pt, lines.get(i), max, w / 40f, avail);
                total += size[i] * 1.3f;
            }
            int stripH = (int) total;
            android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(
                    w, h + stripH, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(out);
            c.drawBitmap(shot, 0, 0, null);
            android.graphics.Paint bg = new android.graphics.Paint();
            bg.setColor(0xFF111827);
            c.drawRect(0, h, w, h + stripH, bg);
            float y = h + pad * 0.7f;
            for (int i = 0; i < lines.size(); i++) {
                pt.setTextSize(size[i]);
                pt.setColor(i == 0 ? 0xFFFFFFFF : 0xFFCBD5E1);
                y += size[i] * 1.05f;
                c.drawText(lines.get(i), pad, y, pt);
                y += size[i] * 0.25f;
            }
            shot.recycle();

            String safe = compteur.replaceAll("[^A-Za-z0-9_-]", "");
            if (safe.isEmpty()) safe = "compteur";
            String name = safe + "_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",
                    java.util.Locale.FRANCE).format(new java.util.Date()) + ".jpg";
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Releve");
            android.net.Uri uri = getContentResolver().insert(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) {
                log("PHOTO: enregistrement de la copie impossible");
                out.recycle();
                return;
            }
            try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, os);
            }
            out.recycle();
            if (row != null) {
                row.photos = row.photos.isEmpty() ? name : row.photos + "; " + name;
                saveTable(this);
            }
            log("PHOTO: copie enregistree (Pictures/Releve/" + name + ")");
        } catch (Throwable t) {
            log("PHOTO: copie echouee (" + t.getMessage() + ")");
        }
    }

    /** Cherche le bouton de validation de la photo (apparait apres la prise). */
    private AccessibilityNodeInfo findConfirm(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return null;
        if (n.isVisibleToUser() && isConfirmNode(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = findConfirm(n.getChild(i), depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    private boolean isConfirmNode(AccessibilityNodeInfo n) {
        String t = n.getText() == null ? "" : n.getText().toString().trim().toLowerCase();
        String d = n.getContentDescription() == null ? ""
                : n.getContentDescription().toString().trim().toLowerCase();
        String id = n.getViewIdResourceName() == null ? ""
                : n.getViewIdResourceName().toLowerCase();
        String all = t + "|" + d + "|" + id;
        String[] bad = {"retake", "reprendre", "refaire", "annuler", "cancel", "retry",
                "shutter", "declench", "d\u00E9clench", "capture", "back", "close", "discard",
                "\u0625\u0644\u063A\u0627\u0621"};
        for (String b : bad) if (all.contains(b)) return false;
        String[] exact = {"ok", "ok.", "valider", "terminer", "termin\u00E9", "termine", "done",
                "save", "enregistrer", "accepter", "accept", "confirmer", "confirm", "apply",
                "appliquer", "utiliser la photo", "use photo", "\u062A\u0645",
                "\u0645\u0648\u0627\u0641\u0642", "\u062D\u0641\u0638", "\u2713", "\u2714"};
        for (String e : exact) if (t.equals(e) || d.equals(e)) return true;
        String[] part = {"valid", "confirm", "enregistr", "save", "accept", "done", "termin",
                "\u062A\u0623\u0643\u064A\u062F"};
        for (String p : part) if (d.contains(p) || t.contains(p)) return true;
        String[] ids = {"confirm", "done", "btn_ok", "btn_save", "save", "accept", "apply",
                "complete", "positive"};
        for (String s : ids) if (id.contains(s)) return true;
        return false;
    }

    /** Appele par le bandeau (toucher): ouvre l'appareil photo de l'application d'origine. */
    private int camPhase = 0;
    private long camT = 0;
    private String camMeter = "";
    private String camValue = "";

    /**
     * Touche de la bulle "HORS LIMITE": ouvre "Commentaire", touche l'icone de l'appareil photo,
     * prend la photo et la valide. N'envoie JAMAIS l'index.
     */
    public void openCameraNow() {
        handler.post(() -> {
            if (busy || autoRunning) {
                log("appareil photo: occupe (busy=" + busy + ", auto=" + autoRunning + ")");
                return;
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) {
                log("appareil photo: fenetre active = "
                        + (root == null ? "aucune" : String.valueOf(root.getPackageName())));
                return;
            }
            camMeter = readMeterId(root);
            AccessibilityNodeInfo fv = findId(root, "modelInputIdx", 0);
            String tv = fv == null ? "" : textOf(fv).replace(" ", "");
            camValue = tv.matches("\\d{1,9}") ? tv : "";
            camLabel = meterLabel(root);
            camT = SystemClock.uptimeMillis();
            camStart = camT;
            camShot = 0;
            camTries = 0;
            camBacks = 0;
            camConfirmed = false;
            stopFlag = false;
            handler.removeCallbacks(camStep);
            if (findId(root, "modale-cloture", 0) != null) {
                camPhase = 1;
                handler.post(camStep);
                return;
            }
            AccessibilityNodeInfo com = findId(root, "btn-cloture-error", 0);
            if (com == null) {
                log("appareil photo: bouton Commentaire introuvable");
                return;
            }
            boolean t = tapNode(com);
            log("appareil photo: Commentaire touche (" + t + ")");
            camPhase = 1;
            handler.postDelayed(camStep, 300);
        });
    }

    /** Icone de l'appareil photo dans la fenetre "Cloture de l'intervention" (Commentaire). */
    private AccessibilityNodeInfo findModalCam(AccessibilityNodeInfo n, boolean inModal, int depth) {
        if (n == null || depth > 30) return null;
        String vid = n.getViewIdResourceName();
        if (vid != null && vid.endsWith("modale-cloture")) inModal = true;
        if (inModal && n.isClickable() && String.valueOf(n.getClassName()).endsWith("Button")) {
            String t = textOf(n).toLowerCase();
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (!t.contains("annuler") && !t.contains("cl\u00F4turer") && !t.contains("cloturer")
                    && r.top > 100 && r.top < 600 && r.width() > 0) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = findModalCam(n.getChild(i), inModal, depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    private String camLabel = "";
    private long camStart = 0;
    private int camShot = 0, camTries = 0, camBacks = 0;
    private boolean camConfirmed = false;

    private void camFail(String why) {
        camEnd(why);
        toast("Photo non validee : l'index n'est pas envoye");
    }

    private void camEnd(String msg) {
        camPhase = 0;
        log("appareil photo: " + msg);
    }

    private final Runnable camStep = new Runnable() {
        @Override
        public void run() {
            if (camPhase == 0) return;
            if (stopFlag) {
                camEnd("arret demande");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String pkg = root == null ? "" : String.valueOf(root.getPackageName());
            boolean inApp = APP.equals(pkg);
            if (camPhase < 6 && now - camStart > 60000) {
                camFail("abandon apres 60 s");
                return;
            }
            if (camPhase == 1) {
                AccessibilityNodeInfo cam = inApp ? findModalCam(root, false, 0) : null;
                if (cam != null) {
                    boolean t = tapNode(cam);
                    log("appareil photo: icone touchee (" + t + ")");
                    camPhase = 2;
                    camT = now;
                    handler.postDelayed(this, 300);
                    return;
                }
                if (now - camT > 4000) {
                    StringBuilder sb = new StringBuilder();
                    if (root != null) dump(root, 0, sb);
                    camEnd("icone introuvable, ecran:\n" + sb);
                    return;
                }
            } else if (camPhase == 2) {
                if (root != null && !inApp && pkg.length() > 0) {
                    log("appareil photo: ouvert (" + pkg + ")");
                    camPhase = 3;
                    camT = now;
                    handler.postDelayed(this, PHOTO_DELAY_MS);
                    return;
                }
                if (inApp && now - camT > 2500 && camTries < 3) {
                    camTries++;
                    log("appareil photo: pas ouvert, icone re-touchee");
                    camPhase = 1;
                    camT = now;
                    handler.postDelayed(this, POLL);
                    return;
                }
                if (now - camT > 5000) {
                    camFail("l'appareil photo ne s'ouvre pas");
                    return;
                }
            } else if (camPhase == 3) {
                if (inApp) {   // jamais de declencheur hors de l'appareil photo
                    camPhase = 4;
                    camT = now;
                    handler.postDelayed(this, 100);
                    return;
                }
                camShot++;
                camConfirmed = false;
                boolean ok = tap(0.5f, 0.856f);
                log("appareil photo: declencheur touche (" + ok + ")");
                camPhase = 4;
                camT = now;
                handler.postDelayed(this, 500);
                return;
            } else if (camPhase == 4) {
                if (inApp) {   // ferme sans validation: la photo n'est pas acquise
                    if (camBacks < 2) {
                        camBacks++;
                        log("appareil photo: ferme sans validation, nouvel essai");
                        camPhase = 1;
                        camT = now;
                        handler.postDelayed(this, 500);
                        return;
                    }
                    camFail("photo jamais validee");
                    return;
                }
                if (root != null && pkg.length() > 0) {
                    AccessibilityNodeInfo cf = findConfirm(root, 0);
                    if (cf != null) {
                        boolean ok = tapNode(cf);
                        log("appareil photo: validation touchee (" + ok + ")");
                        camConfirmed = true;
                        camPhase = 5;
                        camT = now;
                        camTries = 0;
                        handler.postDelayed(this, 500);
                        return;
                    }
                    if (pkg.toLowerCase().contains("camera") && AutoPlan.reshoot(autoRunning, now - camT, camShot)) {
                        log("appareil photo: pas de validation, declencheur a retoucher");
                        camPhase = 3;
                        handler.postDelayed(this, 100);
                        return;
                    }
                    if (now - camT > 7000) {
                        boolean ok = tap(0.793f, 0.862f);
                        log("appareil photo: toucher de secours (" + ok + ")");
                        camConfirmed = true;
                        camPhase = 5;
                        camT = now;
                        camTries = 0;
                        handler.postDelayed(this, 500);
                        return;
                    }
                }
            } else if (camPhase == 5) {
                if (inApp && camConfirmed) {
                    markPhoto(camMeter);
                    log("appareil photo: photo validee");
                    camPhase = 6;
                    camT = now;
                    handler.postDelayed(this, 500);
                    return;
                }
                if (pkg.toLowerCase().contains("camera") && now - camT > 1500) {
                    camT = now;
                    AccessibilityNodeInfo again = findConfirm(root, 0);
                    if (again != null) {
                        log("appareil photo: valider re-touche (" + tapNode(again) + ")");
                    } else if (camTries < 3) {
                        camTries++;
                        log("appareil photo: valider re-touche (" + tap(0.793f, 0.862f) + ")");
                    } else {
                        camTries = 0;
                        camPhase = 3;
                        log("appareil photo: toujours dans l'appareil, nouvelle photo");
                    }
                }
            } else if (camPhase == 6) {
                // photo enregistree: on touche "Cloturer l'intervention" (bouton vert sous l'icone)
                AccessibilityNodeInfo cl = inApp ? findText(root, "Cl\u00F4turer l", 0) : null;
                if (cl != null) {
                    boolean ok = tapNode(cl);
                    if (!ok) ok = clickUp(cl);
                    log("appareil photo: Cloturer l'intervention touche (" + ok + ")");
                    try {
                        Meters.Row r = camMeter.isEmpty() ? null : Meters.find(camMeter);
                        if (r != null) {
                            r.note = "photo + cloture (Commentaire)" + (r.note.isEmpty() ? "" : " | " + r.note);
                            saveTable(ScanService.this);
                        }
                    } catch (Throwable ignored) {
                    }
                    camPhase = 7;
                    camT = now;
                    handler.postDelayed(this, 700);
                    return;
                }
                if (now - camT > 4000) {
                    camEnd("bouton Cloturer l'intervention introuvable");
                    return;
                }
            } else if (camPhase == 7) {
                // retour a l'ecran de saisie: on continue avec l'index qui etait hors limites
                if (inApp && findId(root, "modelInputIdx", 0) != null
                        && findId(root, "modale-cloture", 0) == null) {
                    String now0 = readMeterId(root);
                    if (camValue.isEmpty() || !now0.equals(camMeter)) {
                        camEnd("retour a la saisie, mais " + (camValue.isEmpty() ? "pas d'index memorise"
                                : "autre compteur (" + now0 + "), pas d'envoi"));
                        return;
                    }
                    camPhase = 0;
                    holdT = 0;
                    afterPhoto = true;
                    photoLabel = camLabel;
                    log("appareil photo: retour a la saisie, envoi de " + camValue);
                    if (!submit(camValue)) log("appareil photo: envoi impossible apres la photo");
                    return;
                }
                if (now - camT > 6000) {
                    camEnd("ecran de saisie non retrouve apres la cloture");
                    return;
                }
            }
            handler.postDelayed(this, POLL);
        }
    };

    private void tapCamera() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
        if (field == null) {
            log("appareil photo: champ introuvable");
            return;
        }
        Rect f = new Rect();
        field.getBoundsInScreen(f);
        AccessibilityNodeInfo cam = findRightOf(root, f, 0);
        if (cam == null) cam = findClickRightOf(root, f, 0);
        if (cam == null) {
            // dernier recours: toucher a droite du champ, a la hauteur du champ
            StringBuilder sbd = new StringBuilder();
            dump(root, 0, sbd);
            log("appareil photo: ecran:\n" + sbd);
            log("appareil photo: bouton introuvable (aucun envoi, aucune touche)");
            return;
        }
        boolean t = tapNode(cam);
        log("appareil photo: bouton touche (" + t + ")");
        if (!t) {
            Rect cr = new Rect();
            cam.getBoundsInScreen(cr);
            boolean g = tapAbs(cr.centerX(), cr.centerY());
            log("appareil photo: geste de secours (" + g + ")");
        }
    }

    private float dp40() {
        return 40f * getResources().getDisplayMetrics().density;
    }

    /** Variante large: n'importe quel element cliquable a droite du champ (icone, vue...). */
    private AccessibilityNodeInfo findClickRightOf(AccessibilityNodeInfo n, Rect f, int depth) {
        if (n == null || depth > 30) return null;
        if (n.isClickable()) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.left >= f.right - 5 && r.bottom > f.top && r.top < f.bottom
                    && r.width() < f.height() * 3) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = findClickRightOf(n.getChild(i), f, depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    private AccessibilityNodeInfo findRightOf(AccessibilityNodeInfo n, Rect f, int depth) {
        if (n == null || depth > 30) return null;
        if (n.isClickable() && String.valueOf(n.getClassName()).endsWith("Button")) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.left >= f.right - 5 && r.bottom > f.top && r.top < f.bottom) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo x = findRightOf(n.getChild(i), f, depth + 1);
            if (x != null) return x;
        }
        return null;
    }

    // ---------- Automatisation (tableau Excel) ----------

    public static boolean autoRunning = false;
    /** true: un ecart hors limites est saute (a confirmer); false: automatise quand meme. */
    public static boolean skipHigh = true;
    /** Option, desactivee par defaut: en groupe, s'arreter sur un compteur dont la hausse est anormale pour lui. */
    public static boolean stopAbnormal = false;
    /** Affichage en groupe: 0 = comme avant (defaut), 1 = clavier masque + cartes flottantes, 2 = clavier masque seul. */
    public static int groupView = 0;

    /** Vrai pendant la passe groupee quand le clavier doit rester masque (option). */
    public static boolean groupHide() {
        ScanService s = instance;
        return s != null && AutoPlan.hideKeyboardInGroup(groupView, autoRunning && !s.aSingle, s.typingFailed);
    }

    /** Vrai pendant la passe groupee quand les cartes flottantes doivent rester visibles (option). */
    public static boolean groupCards() {
        ScanService s = instance;
        return s != null && AutoPlan.cardsInGroup(groupView, autoRunning && !s.aSingle);
    }
    /** Anomalies (texte normalise) que l'auto doit sauter au lieu de photographier. */
    public static final java.util.Set<String> SKIP_ANOMS =
            java.util.Collections.synchronizedSet(new java.util.TreeSet<String>());
    public static final String SKIP_TAG = "SAUTE AUTO: ";
    /** Marque des compteurs sautes parce que leur nombre de jours est inferieur au minimum. */
    public static final String EARLY_TAG = SKIP_TAG + "TROP TOT: ";
    /** true: l'auto saute les compteurs dont le nombre de jours est inferieur a earlyMin. */
    public static boolean earlyOn = false;
    public static int earlyMin = EarlyRule.MIN_DEFAULT;
    public static int photoMode = 0;       // 0 = photo auto, 1 = sauter, 2 = arreter
    public static long maxJump = 0;        // seuil FIXE facultatif (0 = desactive): le seuil intelligent par compteur est la regle
    /** Plafond d'arret (m3): au-dela d'une hausse de ce montant l'automatisation s'arrete sur le compteur;
     *  en dessous, tout est envoye et seulement signale dans le tableau. 0 = ancien comportement (sauter les hausses fortes). */
    public static long ceiling = 60;
    public static long maxDrop = 10;       // baisse maximale acceptee (ancien - nouvel)

    /** Vrai si le nouvel index est hors de la plage [ancien - maxDrop, ancien + maxJump]. */
    public static boolean outOfRange(long o, long n) {
        return (maxJump > 0 && n > o + maxJump) || n < o - maxDrop;
    }

    /** Idem, mais la hausse acceptee vient de l'historique du compteur (seuil intelligent) quand il existe. */
    /** Saisie a la main seulement (jamais en groupe): hors limites, y compris le minimum pour un compteur sans historique. */
    private static boolean manualOut(Meters.Row r, long o, long n) {
        return outOfRange(r, o, n) || AutoPlan.noHistoryOut(Smart.on, Smart.usual(r) >= 0, n - o, Smart.minRise);
    }

    public static boolean outOfRange(Meters.Row r, long o, long n) {
        return n - o > Smart.limit(r) || n < o - maxDrop;
    }
    private static boolean cfgLoaded = false;

    private static final int A_READ = 1, A_SW_WAIT = 2, A_CLEAR = 3,
            A_AN_OPEN = 10, A_AN_PICK = 11, A_AN_CHECK = 12, A_AN_BACK = 13,
            A_EN_TAP = 20, A_EN_TYPE = 21, A_EN_GO = 22, A_EN_WAIT = 23,
            A_ZL_ARROW = 30, A_ZL_BTN = 31, A_ZL_CLOSURE = 32, A_ZL_OPEN = 33,
            A_ZL_PICK = 34, A_ZL_CHECK = 35, A_ZL_PHOTO = 36, A_ZL_CLOSE = 37, A_ZL_NEXT = 38,
            A_RECOVER = 40, A_HOP = 41;

    private int aPhase = 0;
    private long aT = 0;
    private int aTries = 0;
    private int aScrolls = 0;
    private int aArrow = 0;
    private int aSwipeTries = 0;
    private int aRecover = 0;
    private int aRetries = 0;
    private int aScrollDir = -1;
    private int aStuck = 0;
    private String aLastOpts = "";
    private final java.util.HashSet<String> aBefore = new java.util.HashSet<>();
    // -1: suivant = glisser de la queue de la fleche (droite) vers sa tete (gauche), comme dans l app; +1: inverse (appris auto)
    private int aSent = 0;
    private int aSkipped = 0;
    private int aEarly = 0, aLate = 0;
    private Meters.Row aRow = null;
    private String aId = "";
    private String aValue = "";
    private String aPrevId = "";
    private String aOptKey = "";
    private boolean aWaitSubmit = false;
    private boolean closureFlow = false;
    private final java.util.HashSet<String> aSeen = new java.util.HashSet<>();
    private static final java.util.regex.Pattern OPTION_PAT =
            java.util.regex.Pattern.compile("^\\d{2}-.+");

    public static void ensureLoaded(android.content.Context c) {
        if (!cfgLoaded) {
            cfgLoaded = true;
            android.content.SharedPreferences sp =
                    c.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE);
            photoMode = sp.getInt("photoMode", 0);
            skipHigh = sp.getBoolean("skipHigh", true);
            earlyOn = sp.getBoolean("earlyOn2", false);
            earlyMin = sp.getInt("earlyMin", EarlyRule.MIN_DEFAULT);
            SKIP_ANOMS.clear();
            for (String t : sp.getString("skipAnoms", "").split("\u0001")) {
                if (!t.isEmpty()) SKIP_ANOMS.add(t);
            }
            photoProof = sp.getBoolean("photoProof4", false);
            fast = sp.getBoolean("fast", false);
            followDb = sp.getBoolean("follow", true);
            byTime = sp.getBoolean("byTime", false);
            Meters.ACTIVE_T.clear();
            for (String t : sp.getString("tournees", "").split("\u0001")) {
                if (!t.isEmpty()) Meters.ACTIVE_T.add(t);
            }
            lastSentKey = sp.getString("lastSent", "");
            // ancienne version restee en sens inverse: l'ordre appris alors est a l'envers. Mis de cote, pas efface.
            if (sp.getInt("swDir2", -1) > 0) {
                new java.io.File(c.getFilesDir(), "order.tsv")
                        .renameTo(new java.io.File(c.getFilesDir(), "order_inverse.tsv"));
                sp.edit().remove("swDir2").apply();
            }
            loadOrder(new java.io.File(c.getFilesDir(), "order.tsv"));
            Meters.loadClosed(new java.io.File(c.getFilesDir(), "closed.tsv"));
            maxJump = sp.getLong("maxJump3", 0);
            maxDrop = sp.getLong("maxDrop", 10);
            ceiling = sp.getLong("ceiling60", 60);
            stopAbnormal = sp.getBoolean("stopAbn", false);
            groupView = Math.max(0, Math.min(2, sp.getInt("groupView", 0)));
            instantOk = sp.getBoolean("instantOk", false);
            Smart.factorX10 = sp.getInt("smartX", 20);
            Smart.minRise = sp.getLong("smartMin8", 8);
            Smart.on = sp.getBoolean("smartOn", true);
            Smart.win = Math.max(2, Math.min(12, sp.getInt("smartWin", 4)));
            Smart.minHist = Math.max(2, Math.min(Smart.win, sp.getInt("smartHist", 2)));
        }
        if (Meters.ROWS.isEmpty()) {
            Meters.load(new java.io.File(c.getFilesDir(), "table.tsv"));
            SAVER.execute(Meters::prewarm);
        }
    }

    /** Apres une restauration: relit les reglages (les fichiers de donnees sont deja recharges). */
    public static void reloadAfterRestore(android.content.Context c) {
        cfgLoaded = false;
        ensureLoaded(c);
    }

    public static void saveTournees(android.content.Context c) {
        StringBuilder sb = new StringBuilder();
        for (String t : Meters.ACTIVE_T) sb.append(t).append('\u0001');
        c.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE).edit()
                .putString("tournees", sb.toString()).apply();
    }

    private static String skipAnomsString() {
        StringBuilder sb = new StringBuilder();
        synchronized (SKIP_ANOMS) {
            for (String t : SKIP_ANOMS) sb.append(t).append('\u0001');
        }
        return sb.toString();
    }

    /** Compteurs que l'auto a sautes (avec la raison dans la note). */
    public static boolean isSkipped(Meters.Row r) {
        if (r.note != null && r.note.contains(EARLY_TAG) && r.status == Meters.NEW) return true;   // trop tot: reste "Non vu"
        return r.note != null && r.note.contains(SKIP_TAG) && r.status != Meters.SENT
                && (r.status == Meters.PHOTO || r.status == Meters.SUSPECT || r.status == Meters.NODATA
                || r.status == Meters.UNKNOWN || r.status == Meters.ERROR);
    }

    public static int countSkipped() {
        int n = 0;
        for (Meters.Row r : Meters.ROWS) if (isSkipped(r)) n++;
        return n;
    }

    /** Remet les compteurs sautes a "non vu" pour que l'auto les retraite (apres correction dans le tableau). */
    public static int requeueSkipped() {
        int n = 0;
        for (Meters.Row r : Meters.ROWS) {
            if (isSkipped(r)) {
                r.status = Meters.NEW;
                r.note = "a retraiter (etait saute)";
                n++;
            }
        }
        return n;
    }

    public static void saveCfg(android.content.Context c) {
        c.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE).edit()
                .putInt("photoMode", photoMode).putLong("maxJump3", maxJump)
                .putLong("maxDrop", maxDrop).putLong("ceiling60", ceiling).putInt("smartX", Smart.factorX10)
                .putLong("smartMin8", Smart.minRise).putBoolean("skipHigh", skipHigh).putBoolean("stopAbn", stopAbnormal).putInt("groupView", groupView).putBoolean("instantOk", instantOk)
                .putBoolean("earlyOn2", earlyOn).putInt("earlyMin", earlyMin)
                .putBoolean("smartOn", Smart.on).putInt("smartWin", Smart.win).putInt("smartHist", Smart.minHist)
                .putString("skipAnoms", skipAnomsString()).apply();
    }

    private static final java.util.concurrent.ExecutorService SAVER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.atomic.AtomicBoolean SAVE_PENDING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Ecriture en arriere-plan (plusieurs demandes rapprochees = une seule ecriture): ne bloque plus le clavier. */
    private static final Object TABLE_SAVE_LOCK = new Object();

    public static void saveTable(final android.content.Context c) {
        final java.io.File f = new java.io.File(c.getApplicationContext().getFilesDir(), "table.tsv");
        if (!SAVE_PENDING.compareAndSet(false, true)) return;
        SAVER.execute(() -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            // liberer la demande AVANT d'ecrire: toute modification faite pendant l'ecriture
            // (ou pendant la sauvegarde automatique) programme une nouvelle ecriture
            SAVE_PENDING.set(false);
            synchronized (TABLE_SAVE_LOCK) {
                Meters.save(f);
            }
            AutoBackup.maybe(c);
        });
    }

    /** Sauvegarde synchrone apres toutes les ecritures deja en file; reservee aux transitions de cycle. */
    public static boolean saveTableAndWait(final android.content.Context c) {
        final java.io.File f = new java.io.File(c.getApplicationContext().getFilesDir(), "table.tsv");
        java.util.concurrent.FutureTask<Boolean> task = new java.util.concurrent.FutureTask<>(() -> {
            synchronized (TABLE_SAVE_LOCK) {
                return Meters.save(f);
            }
        });
        try {
            SAVER.execute(task);
            return task.get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable t) {
            task.cancel(false);
            return false;
        }
    }

    private String modeName() {
        return photoMode == 0 ? "photo auto" : (photoMode == 1 ? "photo: sauter" : "photo: arreter");
    }

    private boolean aForce = false;

    public void startAuto() {
        startAuto(false);
    }

    /** force=true: ne traite que les compteurs "index suspect", sans limite (confirmation en masse). */
    public void startAuto(boolean force) {
        aFailT = 0;
        if (autoRunning) {
            log("auto deja en cours");
            return;
        }
        if (busy) {
            log("auto: un envoi est en cours");
            return;
        }
        if (Meters.ROWS.isEmpty()) {
            log("auto: tableau vide, importez un fichier");
            return;
        }
        if (force && Meters.count(Meters.SUSPECT) == 0) {
            toast("Aucun compteur suspect a confirmer");
            return;
        }
        if (!force && !resumeChosen && !logRead) {
            readLogThenStart();
            return;
        }
        logRead = false;
        if (!force && timeActive() && !resumeChosen && askResume()) return;
        if (!force && !timeActive() && !resumeChosen && askNext()) return;
        final Meters.Row from = resumeFrom;
        resumeFrom = null;
        resumeChosen = false;
        handler.removeCallbacks(gotoStep);
        handler.removeCallbacks(followCheck);
        following = false;
        gotoKey = null;
        afterGoto = null;
        // une lecture de l'ecran Localisation en cours changerait d'ecran pendant l'automatique
        infoBusy = false;
        handler.removeCallbacks(infoStep);
        aForce = force;
        aRetries = 0;
        stopFlag = false;
        aSeen.clear();
        aSent = 0;
        aSkipped = 0;
        aEarly = 0;
        aLate = 0;
        aWaitSubmit = false;
        closureFlow = false;
        t0 = SystemClock.uptimeMillis();
        autoRunning = true;
        if (groupView != 0) {   // option: le clavier disparait pendant toute la passe groupee
            try {
                KeyboardService k0 = KeyboardService.instance;
                if (k0 != null) k0.requestHideSelf(0);
                FloatCards.refresh();
            } catch (Throwable ignored) {
            }
        }
        reconcileSent();
        aTried.clear();
        aAgain.clear();
        aSecondRound = false;
        aPhotoAsked.clear();
        aRow = null;
        aAnchor = null;
        aHopTarget = null;
        aId = "";
        aAnnDone = "";
        aFailed = 0;
        aLost = 0;
        watchSig = "";
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, 5000);
        log((force ? "AUTO (suspects confirmes) demarre: " : "AUTO demarre: ") + (live ? "REEL" : "SIMULATION") + ", " + modeName());
        if (from != null && !force) startAfter(from);
        else aGo(A_READ, 100);
    }

    // ---------- Reprendre apres le dernier compteur envoye ----------

    private Meters.Row resumeFrom = null;
    private boolean logRead = false, logBusy = false;

    /** Lit le journal de l'application d'origine avant de partir: le deja cloture n'est plus cherche. */
    private void readLogThenStart() {
        if (logBusy) return;
        logBusy = true;
        toast("Lecture du journal...");
        LogAuto.runCycle(this, why -> {
            logBusy = false;
            if (!why.isEmpty()) {
                log("journal non utilise: " + why);
                toast("Journal non utilise : " + why);
            } else {
                applyLog();
            }
            logRead = true;
            startAuto(false);
            logRead = false;   // meme si le depart a ete refuse
        });
    }

    private void applyLog() {
        if (autoRunning || busy) return;
        try {
            for (Meters.Row r : LogResume.link(Meters.ROWS, Meters.CLOSED, readWitnesses())) {
                log("[" + r.key + "] contrat " + r.contrat + " trouve dans le journal (meme index, meme moment)");
            }
            java.util.List<Meters.Row> done = LogResume.markClosed(Meters.ROWS, Meters.CLOSED, cycleNow());
            for (Meters.Row r : done) log("[" + r.key + "] " + r.note);
            log("journal: " + done.size() + " compteur(s) deja cloture(s), non recherches");
            saveTable(this);
        } catch (Throwable t) {
            log("journal impossible a appliquer: " + t.getClass().getSimpleName());
        }
    }

    private String cycleNow() {
        return Meters.cycleOf(new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date()), CycleArchive.CUT);
    }

    /** Releves envoyes pour des compteurs sans numero de contrat (pour les retrouver dans le journal). */
    private void addWitness(Meters.Row r, String idx) {
        if (r == null || r.extra || !live || !Meters.contractOf(r).isEmpty()) return;
        try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(
                new java.io.File(getFilesDir(), "witness.tsv"), true), "UTF-8")) {
            w.write(r.key + "\t" + idx + "\t" + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()) + "\n");
        } catch (Exception e) {
            log("temoin non enregistre: " + e.getMessage());
        }
    }

    private java.util.List<LogResume.Witness> readWitnesses() {
        java.util.List<LogResume.Witness> out = new java.util.ArrayList<>();
        java.io.File f = new java.io.File(getFilesDir(), "witness.tsv");
        if (!f.exists()) return out;
        try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length >= 3) out.add(new LogResume.Witness(p[0], p[1], p[2]));
            }
        } catch (Exception e) {
            log("temoins illisibles: " + e.getMessage());
        }
        return out;
    }

    /** true: la question est affichee, le depart attend la reponse. false: rien a reprendre. */
    private boolean askNext() {
        if (resumeDialog != null && resumeDialog.isShowing()) return true;
        reconcileSent();
        Meters.Row read = LogResume.lastRead(Meters.ROWS, Meters.CLOSED, cycleNow());
        final Meters.Row last = read != null ? read : AutoPlan.lastDone(Meters.ROWS, mark("autoKey"));
        if (last == null) return false;
        Meters.Row next = AutoPlan.next(Meters.ROWS, last, AutoPlan.deferred(Meters.ROWS), false, Meters::isActive);
        if (next == null) return false;
        int all = 0;
        for (Meters.Row r : Meters.ROWS) if (AutoPlan.needsWork(r, Meters.isActive(r), false)) all++;
        try {
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(this,
                    android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("Compteur suivant : " + next.key)
                    .setMessage("Dernier lu : " + last.key + "\nReste " + all + ".")
                    .setPositiveButton("Reprendre", (x, w) -> nextStart(last))
                    .setNeutralButton("Depuis le d\u00E9but", (x, w) -> nextStart(null))
                    .setNegativeButton("Annuler", null)
                    .create();
            d.getWindow().setType(android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
            d.show();
            resumeDialog = d;
            return true;
        } catch (Throwable t) {
            log("reprise: question impossible a afficher: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void nextStart(Meters.Row last) {
        handler.postDelayed(() -> {   // le temps que la question disparaisse de l'ecran
            resumeChosen = true;
            resumeFrom = last;
            startAuto(false);
        }, 500);
    }

    /** Va au compteur qui suit le dernier envoye; les anciens echecs attendent la fin de la tournee. */
    private void startAfter(Meters.Row last) {
        aRow = last;
        aAnchor = last;
        aTried.addAll(AutoPlan.deferred(Meters.ROWS));
        Meters.Row next = AutoPlan.next(Meters.ROWS, last, aTried, false, Meters::isActive);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String shown = root == null || !APP.equals(String.valueOf(root.getPackageName())) ? "" : readMeterId(root);
        if (next != null && !shown.isEmpty() && lookupRow(root, shown) == next) {
            aGo(A_READ, 100);   // deja a l'ecran
            return;
        }
        hop();
    }

    // ---------- Automatique groupee par heure de lecture ----------

    private final java.util.HashSet<Meters.Row> aAgain = new java.util.HashSet<>();
    private boolean resumeChosen = false;
    private boolean aSecondRound = false;
    /** Compteurs pour lesquels l'application a demande une photo: on ne retourne plus vers l'annotation. */
    private final java.util.HashSet<String> aPhotoAsked = new java.util.HashSet<>();
    private android.app.AlertDialog resumeDialog;
    private String aReadAt = "";

    private boolean timeActive() {
        return byTime && followDb;
    }

    private String mark(String k) {
        return getSharedPreferences("cfg", MODE_PRIVATE).getString(k, "");
    }

    private Meters.Row timeNext() {
        return TimeOrder.next(Meters.ROWS, mark("markTour"), mark("markKey"), mark("markAt"), aTried, aAgain,
                Meters::isActive);
    }

    /** La marque n'avance que sur un envoi reel de l'automatique groupee (jamais sur une saisie a la main). */
    private void markResume(Meters.Row r) {
        if (r == null || r.extra || !live || aSingle || aForce) return;
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("autoKey", r.key).apply();
        if (!timeActive()) return;
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("markTour", Meters.tourneeOf(r))
                .putString("markKey", r.key).putString("markAt", aReadAt).apply();
    }

    /** true: la question est affichee, le depart attend la reponse. false: rien a reprendre. */
    private boolean askResume() {
        if (resumeDialog != null && resumeDialog.isShowing()) return true;
        String at = mark("markAt"), tour = mark("markTour");
        if (mark("markKey").isEmpty()) return false;
        int inTour = 0, all = 0;
        for (Meters.Row r : Meters.ROWS) {
            if (!AutoPlan.needsWork(r, Meters.isActive(r), false)) continue;
            all++;
            if (Meters.tourneeOf(r).equals(tour)) inTour++;
        }
        if (all == 0) return false;
        try {
            android.app.AlertDialog d = new android.app.AlertDialog.Builder(this,
                    android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("Tourn\u00E9e " + tour)
                    .setMessage("Arr\u00EAt \u00E0 " + (at.length() >= 16 ? at.substring(0, 5) + " " + at.substring(11, 16) : "?")
                            + "\nReste " + inTour + " dans cette tourn\u00E9e, " + all + " au total.")
                    .setPositiveButton("Reprendre", (x, w) -> resumeStart(false))
                    .setNeutralButton("Depuis le d\u00E9but", (x, w) -> resumeStart(true))
                    .setNegativeButton("Annuler", null)
                    .create();
            d.getWindow().setType(android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
            d.show();
            resumeDialog = d;
            return true;
        } catch (Throwable t) {
            log("reprise: question impossible a afficher: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void resumeStart(boolean fromStart) {
        if (fromStart) {
            getSharedPreferences("cfg", MODE_PRIVATE).edit().remove("markTour").remove("markKey")
                    .remove("markAt").apply();
        }
        handler.postDelayed(() -> {   // le temps que la question disparaisse de l'ecran
            resumeChosen = true;
            startAuto(false);
        }, 500);
    }

    public void autoStop(String msg) {
        boolean was = autoRunning;
        autoRunning = false;
        aSingle = false;
        if (groupView != 0) FloatCards.refresh();
        aForce = false;
        aOvAnn = null;
        aOvAnom = null;
        aWaitSubmit = false;
        handler.removeCallbacks(autoStep);
        handler.removeCallbacks(watchdog);
        if (aPhase == A_HOP) {
            handler.removeCallbacks(gotoStep);
            handler.removeCallbacks(searchStep);
            handler.removeCallbacks(nearStep);
            gotoKey = null;
            afterGoto = null;
        }
        saveTable(this);
        log(msg);
        if (was) {
            int sus = Meters.count(Meters.SUSPECT);
            log("AUTO termine: envoyes=" + aSent + ", sautes=" + aSkipped + ", suspects=" + sus);
            toast("AUTO termine: " + aSent + " envoyes, " + sus + " suspects a controler"
                    + (aFailed > 0 ? ", " + aFailed + " echecs a reprendre (voir Sautes)" : "")
                    + (aEarly > 0 ? ", " + aEarly + " trop tot (< " + earlyMin + " j), voir Sautes" : "")
                    + (aLate > 0 ? ", " + aLate + " en retard saisis" : ""));
        }
    }

    private void aGo(int phase, long ms) {
        aPhase = phase;
        aT = SystemClock.uptimeMillis();
        aTries = 0;
        aPost(ms);
    }

    private void aPost(long ms) {
        handler.removeCallbacks(autoStep);
        handler.postDelayed(autoStep, ms);
    }

    /** Valeur affichee a droite d'un libelle de l'ecran (ex: Nom, Adresse). */
    private String screenValue(AccessibilityNodeInfo root, String label) {
        try {
            java.util.ArrayList<String> t = new java.util.ArrayList<>();
            collectTexts(root, t, 0);
            for (int i = 0; i + 1 < t.size(); i++) {
                if (Meters.norm(t.get(i)).equals(label)) {
                    for (int j = i + 1; j < t.size() && j <= i + 3; j++) {
                        String v = t.get(j).trim();
                        String k = Meters.norm(v);
                        if (!k.isEmpty() && !k.equals("ADRESSE") && !k.equals("NOM")
                                && !k.equals("ANNOTATION") && !k.equals("CODE RELEVE")) return v;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** Ligne du tableau pour l'ecran courant: par numero, sinon par nom/adresse (compteur remplace). */
    private final java.util.HashSet<String> partialAlias = new java.util.HashSet<>();
    /** Numeros rattaches a une ligne par le seul nom/adresse: l'automatique n'envoie pas sans confirmation. */
    private final java.util.HashSet<String> nameGuess = new java.util.HashSet<>();

    /** Vrai si, en automatique, ce numero n'est connu que par un rapprochement partiel: on ne s'y fie pas. */
    private boolean partialOnly(String id) {
        return autoRunning && partialAlias.contains(id);
    }

    private Meters.Row lookupRow(AccessibilityNodeInfo root, String id) {
        if (id == null || id.isEmpty()) return null;
        if (partialOnly(id)) missId = "";
        Meters.Row r = partialOnly(id) ? null : Meters.find(id);
        if (r != null) {
            if (!Meters.key(r.compteur).equals(Meters.key(id))) {
                if (!id.equals(aliasLogId)) log("ancien numero " + id + " -> ligne " + r.compteur);
                aliasLogId = id;
                r.warn = "ancien compteur " + id + " (remplace par " + r.compteur + ")";
            } else {
                r.warn = "";
            }
            String tn = Meters.tourneeOf(r);
            if (!tn.isEmpty()) Meters.lastTournee = tn;
            return r;
        }
        // La recherche par nom parcourt tout le tableau (6000+ lignes): on garde le resultat
        // pour le meme compteur, sinon le clavier et le service ralentissent.
        long nowT = SystemClock.uptimeMillis();
        if (id.equals(missId) && nowT - missT < 900000 && missTableSize == Meters.ROWS.size()) {
            return missRow;
        }
        // Compteur remplace sur le terrain: meme contrat (et meme adresse), seul le numero a change.
        Meters.Row r2 = Meters.findByContract(screenValue(root, "CONTRAT"));
        if (r2 != null) {
            nameGuess.add(id);   // meme garde que pour le nom: en groupe l'index n'est pas envoye sans confirmation
            r2.warn = "compteur remplace (meme contrat): tableau " + r2.compteur + " / ecran " + id;
            try { Meters.addAlias(Meters.key(id), r2); } catch (Exception ignored) { }
            log("retrouve par contrat: " + id + " -> " + r2.compteur);
        }
        if (r2 == null) r2 = Meters.findByName(screenValue(root, "NOM"), screenValue(root, "ADRESSE"));
        if (r2 != null && !nameGuess.contains(id)) {
            nameGuess.add(id);
            r2.warn = "compteur different: tableau " + r2.compteur + " / ecran " + id;
            try { Meters.addAlias(Meters.key(id), r2); } catch (Exception ignored) { }
            log("retrouve par nom: " + id + " -> " + r2.compteur);
        }
        if (r2 == null && !autoRunning) {
            r2 = Meters.matchIncomplete(id, screenValue(root, "CONTRAT"), null);
            if (r2 != null) {
                partialAlias.add(id);
                r2.warn = "numero partiel " + id + " -> " + r2.compteur;
                try { Meters.addAlias(Meters.key(id), r2); } catch (Exception ignored) { }
                log("retrouve par contrat/numero partiel: " + id + " -> " + r2.compteur);
            }
        }
        if (r2 != null) {
            // deja trouve
        } else {
            log("absent du tableau: " + id + " | nom=" + screenValue(root, "NOM") + " | adresse=" + screenValue(root, "ADRESSE"));
        }
        missId = id;
        missRow = r2;
        missT = nowT;
        missTableSize = Meters.ROWS.size();
        return r2;
    }

    private String aliasLogId = "";
    private String missId = "";
    private Meters.Row missRow = null;
    private long missT = 0;
    private int missTableSize = -1;

    private void aMark(int status, String note) {
        if (aRow != null) {
            String n = status == Meters.SENT ? note : AutoRules.keepMaybeSent(aRow, note);
            if (aSingle && status != Meters.SENT && nameGuess.contains(aId)) n = n + " | " + AutoRules.OTHER_SCREEN;
            aRow.status = status;
            aRow.note = (aRow.warn.isEmpty() ? "" : "\u26A0 " + aRow.warn + " | ") + n;
        }
        saveTable(this);
        log("[" + aId + "] " + note);
    }

    /** Rejette tous les compteurs suspects: on efface leur nouvel index (rien ne sera envoye). */
    public int rejectSuspects() {
        int n = 0;
        for (Meters.Row r : Meters.ROWS) {
            if (r.status == Meters.SUSPECT) {
                r.newIdx = "";
                r.note = "rejete (index suspect)";
                r.status = Meters.NODATA;
                Meters.deletePhotos(this, r);
                n++;
            }
        }
        saveTable(this);
        log("suspects rejetes: " + n);
        return n;
    }

    private String screenSummary() {
        try {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r == null) return "(ecran illisible)";
            java.util.ArrayList<String> t = new java.util.ArrayList<>();
            collectTexts(r, t, 0);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < t.size() && i < 40; i++) {
                String x = t.get(i).replace('\n', ' ');
                if (x.length() > 40) x = x.substring(0, 40);
                sb.append(i > 0 ? " | " : "").append(x);
            }
            return sb.toString();
        } catch (Exception e) {
            return "(erreur lecture ecran)";
        }
    }

    private boolean retryable(String msg) {
        if (msg.contains("arret") || msg.contains("photo") || msg.contains("limite")) return false;
        return msg.contains("refuse") || msg.contains("STOP") || msg.contains("introuvable") || msg.contains("ne s'ouvre pas")
                || msg.contains("pas pret") || msg.contains("non confirme")
                || msg.contains("champ=") || msg.contains("pas vide")
                || msg.contains("illisible");
    }

    private final java.util.HashSet<Meters.Row> aTried = new java.util.HashSet<>();
    private String aAnnDone = "";      // compteur dont l'annotation est deja confirmee a l'ecran
    private String aRetryId = "";
    private int aFailed = 0, aLost = 0, aBacks = 0, aPrevStatus = Meters.NEW;
    private long aRecT = 0;
    private boolean aIrreversible = false;

    /** Tout echec d'un compteur passe ici: on le note d'abord, puis on retrouve l'ecran et on continue. */
    private void aFail(int status, String msg) {
        slowLeft = 8;
        aFailT = SystemClock.uptimeMillis();
        log("ECHEC: " + msg + " | ecran: " + screenSummary());
        // reglage explicite de l'utilisateur ("photo: arreter") ou action sur un seul compteur: comme avant
        if (!autoRunning || aSingle || msg.contains("mode arret")) {
            aMark(status, status == Meters.ERROR ? SKIP_TAG + msg : msg);
            autoStop(msg);
            return;
        }
        aIrreversible = aPhase == A_ZL_NEXT;
        cancelFlows();
        if (aRow != null && aRow.status != Meters.SENT) {
            aPrevStatus = aRow.status;
            aMark(status, SKIP_TAG + msg + (aIrreversible ? " | " + AutoRules.MAYBE_SENT : ""));
        }
        LogAuto.run(this, false);   // le journal de l'application peut dementir l'echec
        startRecover();
    }

    /** Un releve que le journal de l'application montre parti n'est ni en echec ni a renvoyer. */
    private void reconcileSent() {
        try {
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date());
            java.util.List<Meters.Row> done = RemainingRule.confirmedSent(Meters.ROWS, Meters.CLOSED,
                    Meters.cycleOf(today, CycleArchive.CUT));
            for (Meters.Row r : done) {
                if (r.newIdx.isEmpty()) r.newIdx = Meters.indexToSend(r);
                r.status = Meters.SENT;
                r.note = (r.warn.isEmpty() ? "" : "\u26A0 " + r.warn + " | ")
                        + "envoi confirme par le journal de l'application";
                log("[" + r.key + "] " + r.note);
            }
            if (!done.isEmpty()) saveTable(this);
        } catch (Throwable t) {
            log("verification du journal impossible: " + t.getClass().getSimpleName());
        }
    }

    private void cancelFlows() {
        handler.removeCallbacks(submitStep);
        handler.removeCallbacks(photoStep);
        busy = false;
        closureFlow = false;
        photoPhase = 0;
        photoMsgSeen = 0;
        aWaitSubmit = false;
        subRetried = false;
    }

    private void startRecover() {
        aBacks = 0;
        aRecT = SystemClock.uptimeMillis();
        aGo(A_RECOVER, 900);
    }

    private void aRecovery(AccessibilityNodeInfo root, boolean inApp, long now) {
        AutoPlan.Screen sc = new AutoPlan.Screen();
        sc.inApp = inApp;
        sc.camera = root != null && !inApp
                && String.valueOf(root.getPackageName()).toLowerCase().contains("camera");
        AccessibilityNodeInfo alert = null;
        String shown = "";
        if (inApp) {
            alert = findAlert(root);
            sc.alert = alert != null || findText(root, "Photo obligatoire", 0) != null;
            sc.modal = findId(root, "modale-cloture", 0) != null;
            // ecran d'accueil ("Continuer"): "retour" quitterait l'application, goSearch sait en repartir
            sc.searchBox = findId(root, "searchInput", 0) != null || findText(root, "Continuer", 0) != null;
            if (findId(root, "modelInputIdx", 0) != null) shown = readMeterId(root);
            sc.meterReadable = !shown.isEmpty();
        }
        switch (AutoPlan.recover(sc, aBacks, now - aRecT)) {
            case READY:
                afterRecover(shown);
                return;
            case PRESS_OK:
                aSecondTimeout = false;   // un message est apparu: plus de reussite tardive possible
                pressOk(root, alert);
                aPost(900);
                return;
            case CANCEL_MODAL: {
                AccessibilityNodeInfo no = findText(root, "Annuler", 0);
                if (no != null) {
                    if (!tapNode(no)) clickUp(no);
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
                aBacks++;
                aPost(1200);
                return;
            }
            case BACK:
                log("reprise: retour (" + (aBacks + 1) + ")");
                performGlobalAction(GLOBAL_ACTION_BACK);
                aBacks++;
                aPost(1200);
                return;
            case SEARCH:
                hop();
                return;
            case GIVE_UP:
                autoStop("STOP: l'application d'origine n'est plus affichee");
                return;
            default:
                aPost(500);
        }
    }

    private void afterRecover(String shown) {
        boolean same = !aId.isEmpty() && shown.equals(aId);
        if (!aId.equals(aRetryId)) {
            aRetryId = aId;
            aRetries = 0;
        }
        AccessibilityNodeInfo lateRoot = aSecondTimeout ? getRootInActiveWindow() : null;
        if (AutoPlan.lateSuccess(aSecondTimeout, aId, shown, aBacks, subMeter,
                lateRoot == null ? "" : meterLabel(lateRoot))) {
            log("[" + aId + "] reponse tardive de l'application: envoi reussi");
            aSecondFail = false;
            aSecondTimeout = false;
            aSent++;
            recordIndex();
            markResume(aRow);
            if (aRow != null) {
                GpsTrack.markAuto(this, aRow);
                if (!aReview.isEmpty()) aRow.note += " | A VERIFIER: " + aReview;
                saveTable(this);
            }
            aGo(A_READ, 300);
            return;
        }
        switch (AutoPlan.after(same, aSeen.contains(shown), aRetries, aIrreversible, aSecondFail)) {
            case RETRY:
                aRetries++;
                log("[" + aId + "] nouvel essai " + aRetries + "/" + AutoPlan.MAX_RETRIES);
                if (aRow != null && aRow.status != Meters.SENT) aRow.status = aPrevStatus;
                aSeen.remove(aId);
                aHopTarget = aRow;   // nouvel essai du meme compteur: pas de redirection "Suivi base"
                aGo(A_READ, 500);
                return;
            case SWIPE_ON:
                aFailed++;
                log("[" + aId + "] laisse a reprendre, on passe au suivant");
                clearIndexField();
                aSwipe();
                return;
            case READ_SHOWN:
                if (!aId.isEmpty()) aFailed++;
                aGo(A_READ, 300);
                return;
            default:
                if (!aId.isEmpty()) aFailed++;
                hop();
        }
    }

    /** Va chercher le prochain compteur de la liste de travail qui n'a pas encore ete essaye. */
    private void hop() {
        reconcileSent();
        Meters.Row from = followDb && aAnchor != null ? aAnchor : aRow;
        Meters.Row found = timeActive() && !aForce ? timeNext()
                : AutoPlan.next(Meters.ROWS, from, aTried, aForce, Meters::isActive);
        if (found == null && !timeActive() && !aForce && !aSecondRound) {
            aSecondRound = true;
            aTried.removeAll(AutoPlan.failedToRetry(Meters.ROWS, aTried));
            found = AutoPlan.next(Meters.ROWS, from, aTried, aForce, Meters::isActive);
            if (found != null) log("2e passage sur les echecs");
        }
        final Meters.Row next = found;
        if (next == null) {
            autoStop("FIN: tous les compteurs de la liste de travail ont ete essayes");
            return;
        }
        if (!aTried.add(next)) aAgain.add(next);   // second essai en fin de tournee
        aRow = next;
        aHopTarget = next;
        aId = "";
        log("aller au prochain compteur a faire: " + next.key);
        aGo(A_HOP, 0);
        handler.removeCallbacks(autoStep);
        handler.removeCallbacks(gotoStep);
        handler.removeCallbacks(searchStep);
        afterGoto = new Runnable() {
            @Override
            public void run() {
                if (!autoRunning || aPhase != A_HOP) return;
                following = false;
                AccessibilityNodeInfo root = getRootInActiveWindow();
                String id = root == null ? "" : readMeterId(root);
                if (id.isEmpty() || lookupRow(root, id) != next) {
                    hopFailed("un autre compteur s'est ouvert");
                    return;
                }
                aLost = 0;
                aSeen.remove(id);
                aGo(A_READ, 200);
            }
        };
        gotoClosed = false;
        gotoTabText = "";
        fallbackKey = "";
        startGoto(next.key);
    }

    private void hopFailed(String why) {
        afterGoto = null;
        aHopTarget = null;
        // releve "a transmettre a la main" introuvable: c'est attendu, sa marque et son statut restent
        boolean manual = aRow != null && Meters.isOffApp(aRow);
        if (manual) log("[" + aRow.key + "] a transmettre a la main, toujours introuvable: " + why);
        else if (aRow != null && aRow.status != Meters.SENT) aMark(Meters.ERROR, SKIP_TAG + why);
        aFailed++;
        if (!manual && (aLost = AutoPlan.lostAfter(aLost, followDb, why)) >= AutoPlan.MAX_LOST_SEARCHES) {
            autoStop("STOP: " + aLost + " recherches ratees d'affilee (clavier ou application a verifier)");
            return;
        }
        startRecover();
    }

    // Rien ne bouge depuis 60 s (etape bloquee): meme traitement qu'un echec.
    private String watchSig = "";
    private long watchT = 0;
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!autoRunning) return;
            long now = SystemClock.uptimeMillis();
            String sig = aPhase + ":" + aT + ":" + subPhaseT + ":" + photoPhase + ":" + photoT + ":" + gotoPhase
                    + ":" + gotoT;
            if (!sig.equals(watchSig)) {
                watchSig = sig;
                watchT = now;
            } else if (now - watchT > 60000 && !stopFlag) {
                watchT = now;
                if (aPhase == A_HOP) {
                    handler.removeCallbacks(gotoStep);
                    handler.removeCallbacks(searchStep);
                    handler.removeCallbacks(nearStep);
                    gotoKey = null;
                    gotoPhase = 0;
                    hopFailed("recherche bloquee");
                } else if (aPhase != A_RECOVER) {   // la reprise a ses propres delais
                    aFail(Meters.ERROR, "STOP: etape bloquee depuis 60 s");
                }
            }
            handler.postDelayed(this, 5000);
        }
    };

    private void aSwipe() {
        if (aSingle) {
            autoStop("STOP: un seul compteur, pas de passage au suivant");
            return;
        }
        aSkipped++;
        aPrevId = aId;
        aSwipeTries = 0;
        aRecover = 0;
        aRetries = 0;
        boolean ok = swipe(true);
        log("[" + aId + "] swipe vers le compteur suivant (" + ok + ")");
        aGo(A_SW_WAIT, d(700));
    }

    private final Runnable autoStep = new Runnable() {
        @Override
        public void run() {
            if (!autoRunning) return;
            if (stopFlag) {
                autoStop("AUTO arrete");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inApp = root != null && APP.equals(String.valueOf(root.getPackageName()));
            switch (aPhase) {
                case A_READ: aRead(root, inApp, now); break;
                case A_SW_WAIT: aSwWait(root, inApp, now); break;
                case A_CLEAR: aClear(root, inApp); break;
                case A_AN_OPEN: if (!photoInsteadOfAnnotation(root, inApp)) aAnOpen(root, inApp, now); break;
                case A_AN_PICK: if (!photoInsteadOfAnnotation(root, inApp)) aPick(root, inApp, now, true); break;
                case A_AN_CHECK: if (!photoInsteadOfAnnotation(root, inApp)) aCheck(root, inApp, now, true); break;
                case A_AN_BACK: aSwipeAfterBack(); break;
                case A_EN_TAP: aEnTap(root, inApp, now); break;
                case A_EN_TYPE: aEnType(root, inApp, now); break;
                case A_EN_GO: aEnGo(root, inApp, now); break;
                case A_ZL_ARROW: aZlArrow(root, inApp, now); break;
                case A_ZL_BTN: aZlBtn(root, inApp, now); break;
                case A_ZL_CLOSURE: aZlClosure(root, inApp, now); break;
                case A_ZL_OPEN: aZlOpen(root, inApp, now); break;
                case A_ZL_PICK: aPick(root, inApp, now, false); break;
                case A_ZL_CHECK: aCheck(root, inApp, now, false); break;
                case A_ZL_CLOSE: aZlClose(root, inApp, now); break;
                case A_ZL_NEXT: aZlNext(root, inApp, now); break;
                case A_RECOVER: aRecovery(root, inApp, now); break;
                default: break; // A_EN_WAIT / A_ZL_PHOTO: on attend la fin de l'envoi
            }
        }
    };

    // --- Lecture du compteur affiche et decision ---

    private String aReview = "";
    private int aFailRun = 0;

    private void aRead(AccessibilityNodeInfo root, boolean inApp, long now) {
        aReview = "";
        aAnRetry = 0;
        aSecondFail = false;
        aSecondTimeout = false;
        String id = "";
        if (inApp && findId(root, "modelInputIdx", 0) != null) id = readMeterId(root);
        if (id.isEmpty()) {
            if (now - aT > 8000) {
                log("ecran Releve ou numero illisible: reprise");
                aRow = null;
                aId = "";
                aIrreversible = false;
                startRecover();
            } else {
                aPost(POLL);
            }
            return;
        }
        if (aSeen.contains(id)) {
            log("compteur deja traite dans cette passe (" + id + ")");
            hop();
            return;
        }
        if (aFailT > 0) {
            log("DIAG reprise: echec -> compteur " + id + " en " + (now - aFailT) + " ms");
            aFailT = 0;
        }
        Meters.Row r = lookupRow(root, id);
        if (timeActive() && !aSingle && !aForce && r != null) {
            reconcileSent();
            if (r != aHopTarget) {
                Meters.Row due = timeNext();
                if (due == null) {
                    autoStop("FIN: plus rien a faire (ordre des heures de lecture)");
                    return;
                }
                if (due != r) {
                    log("HEURE: ecran " + r.key + ", a faire " + due.key + " (" + due.readAt + ")");
                    aRow = r;
                    hop();
                    return;
                }
                if (aTried.contains(r)) aAgain.add(r);
            }
        } else if (followDb && !aSingle && r != null) {
            // Suivi base: l'ordre de la base decide, pas celui de l'application d'origine
            reconcileSent();
            Meters.Row due = AutoPlan.dbRedirect(Meters.ROWS, aAnchor, r, aHopTarget, aTried, aForce,
                    Meters::isActive);
            if (due == null && !aForce && r != aHopTarget
                    && AutoPlan.next(Meters.ROWS, r, aTried, aForce, Meters::isActive) == null) {
                aRow = r;
                hop();
                return;
            }
            if (due != null) {
                log("SUIVI: ecran " + r.key + ", la base attend " + due.key);
                aRow = r;
                hop();
                return;
            }
        }
        aHopTarget = null;
        aSeen.add(id);
        aId = id;
        aRow = null;
        if (r != null && !r.extra) aAnchor = r;
        if (r != null) aTried.add(r);
        if (r != null && !r.warn.isEmpty()) log("[" + id + "] " + r.warn);
        if (r == null) {
            String label = meterLabel(root);
            int i = label.indexOf(':');
            String shown = i >= 0 ? label.substring(i + 1).trim() : label;
            r = Meters.addExtra(shown.isEmpty() ? id : shown, id);
            aRow = r;
            aMark(Meters.EXTRA, "absent du tableau, saute");
            aSwipe();
            return;
        }
        aRow = r;
        aReadAt = r.readAt;
        // Toutes les regles de saut / arret / traitement sont dans AutoRules (voir AUTOMATION_RULES.md).
        boolean guess = nameGuess.contains(id) && !Meters.key(r.compteur).equals(Meters.key(id));
        AutoRules.Decision ex = AutoRules.nameOnly(r, id, guess, aSingle);
        if (ex != null) {
            saveTable(this);   // la ligne reste "a faire"; deja essayee dans cette passe: pas de boucle
        } else {
            ex = AutoRules.excluded(r, Meters.isActive(r), aForce, aSingle);
        }
        if (ex != null) {
            log("[" + id + "] " + ex.why);
            aSwipe();
            return;
        }
        if (earlyOn && !aForce && !aSingle) {
            // nombre de jours affiche par l'application d'origine (carre a droite de "J'ai fini"); inconnu = on lit comme avant
            int dd = readDays(root);
            if (EarlyRule.isEarly(dd, earlyMin)) {
                r.note = (r.warn.isEmpty() ? "" : "\u26A0 " + r.warn + " | ") + SKIP_TAG
                        + EarlyRule.reason(dd, earlyMin, System.currentTimeMillis());
                saveTable(this);
                aEarly++;
                log("[" + id + "] " + r.note);
                aSwipe();
                return;
            }
            if (r.note != null && r.note.contains(EARLY_TAG)) r.note = "";   // le minimum est atteint: on lit
            if (EarlyRule.isLate(dd)) {
                aLate++;
                log("[" + id + "] en retard: " + dd + " j, saisi quand meme");
            }
        }
        if (AutoRules.normalize(r)) log("[" + id + "] RV2: local inhabite traite comme annotation");
        AutoRules.Settings s = new AutoRules.Settings();
        s.live = live;
        s.force = aForce;
        s.photoMode = photoMode;
        s.skipAnoms = SKIP_ANOMS;
        s.ceiling = ceiling;
        s.maxDrop = maxDrop;
        s.skipHigh = skipHigh;
        s.stopAbnormal = stopAbnormal && !aSingle;   // jamais pour une action sur un seul compteur
        AutoRules.Decision d = AutoRules.decide(r, s, new AutoRules.Range() {
            @Override
            public boolean out(Meters.Row row, long o, long n) {
                return outOfRange(row, o, n);
            }

            @Override
            public String describe(Meters.Row row) {
                return Smart.describe(row);
            }
        });
        if (d.kind == AutoRules.Kind.ANNOTATION && aPhotoAsked.contains(id)) {
            log("[" + id + "] photo deja demandee: index seul, sans rouvrir l'annotation");
            d.kind = AutoRules.Kind.INDEX;
        }
        if (d.mark >= 0) aMark(d.mark, d.note);
        if (d.kind == AutoRules.Kind.STOP) {
            autoStop(d.why + " (" + id + ")");
            return;
        }
        if (d.kind == AutoRules.Kind.SKIP) {
            aSwipe();
            return;
        }
        if (d.kind == AutoRules.Kind.ANOMALY) {
            aArrow = 0;
            log("[" + id + "] " + d.why);
            aGo(A_ZL_ARROW, 100);
            return;
        }
        if (!d.review.isEmpty()) {
            aReview = d.review;
            log("[" + id + "] hors limites mais sous le plafond: envoye, a verifier (" + aReview + ")");
        }
        aValue = d.value;
        aGo(d.kind == AutoRules.Kind.ANNOTATION ? A_AN_OPEN : A_EN_TAP, 100);
    }

    private void aSwWait(AccessibilityNodeInfo root, boolean inApp, long now) {
        if (inApp) {
            String id = readMeterId(root);
            if (!id.isEmpty() && !id.equals(aPrevId)) {
                // l'automatique apprend aussi l'ordre de l'application (glissade simple seulement)
                if (followDb && aRecover == 0 && aSwipeTries == 0) noteTransition(aPrevId, id);
                if (aSeen.contains(id)) {
                    if (followDb) {   // normal quand la passe suit la base: aRead renvoie au bon compteur
                        aGo(A_READ, d(450));
                        return;
                    }
                    // Deja traite: on avance encore (ou on a boucle)
                    if (aRecover >= 2) {
                        log("toujours des compteurs deja traites (" + id + ")");
                        hop();
                        return;
                    }
                    aRecover++;
                    aPrevId = id;
                    swipe(true);
                    aT = now;
                    aPost(POLL);
                    return;
                }
                aRecover = 0;
                aGo(A_READ, d(450));
                return;
            }
        }
        if (now - aT > 2500) {
            if (aSwipeTries < 1) {
                aSwipeTries++;
                // Rien n'a bouge: on refait la meme glissade (jamais en sens inverse)
                swipe(true);
                aT = now;
            } else {
                log("le compteur ne change plus apres le swipe (" + aPrevId + ")");
                hop();
                return;
            }
        }
        aPost(POLL);
    }

    private void aClear(AccessibilityNodeInfo root, boolean inApp) {
        if (inApp) {
            AccessibilityNodeInfo f = findId(root, "modelInputIdx", 0);
            if (f != null && !isEmptyField(f)) clearField(f);
        }
        aSwipe();
    }

    private void aSwipeAfterBack() {
        aSwipe();
    }

    /** Vide le champ d'index de l'application d'origine, quoi que le clavier ait retenu. */
    public void clearIndexField() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
            AccessibilityNodeInfo f = findId(root, "modelInputIdx", 0);
            if (f == null) f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (f != null) clearField(f);
        } catch (Throwable ignored) {
        }
    }

    private void clearField(AccessibilityNodeInfo f) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
        f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    // --- Annotation (ecran Releve) ---

    /** Photo demandee pendant le choix de l'annotation: on abandonne l'annotation, l'index puis la photo suivent. */
    private boolean photoInsteadOfAnnotation(AccessibilityNodeInfo root, boolean inApp) {
        if (!inApp || aSingle || findText(root, "Photo obligatoire", 0) == null) return false;
        log("[" + aId + "] photo demandee: on laisse l'annotation");
        aPhotoAsked.add(aId);
        pressOk(root, null);
        aGo(A_EN_TAP, 900);
        return true;
    }

    private void aAnOpen(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo lab = inApp ? findExact(root, "Annotation", 0) : null;
        if (lab == null) {
            if (now - aT > 3000) aFail(Meters.ERROR, "STOP: ligne Annotation introuvable");
            else aPost(POLL);
            return;
        }
        if (aOvAnn == null && !aId.isEmpty() && aId.equals(aAnnDone) && screenHasKey(root, aOptKey)) {
            log("annotation deja en place: " + aOptKey);
            aGo(A_EN_TAP, 200);
            return;
        }
        if (aTries == 0) kbHides = 0;
        if (aSingle && hideKbForSecond()) {   // a la main: le clavier cache la ligne Annotation
            aPost(150);
            return;
        }
        if (hideKbForButton()) {
            aTries++;
            aPost(350);
            return;
        }
        Rect r = new Rect();
        lab.getBoundsInScreen(r);
        aBefore.clear();
        java.util.ArrayList<String> bg = new java.util.ArrayList<>();
        collectTexts(root, bg, 0);
        for (String x : bg) aBefore.add(Meters.norm(x));
        boolean ok = tapAbs(dm().widthPixels * 0.65f, r.centerY());
        log("annotation: ouverture de la liste (" + ok + ")");
        aScrolls = 0;
        aStuck = 0;
        aScrollDir = -1;
        aLastOpts = "";
        aGo(A_AN_PICK, da(600));
    }

    /** Choix dans une liste ouverte (annotation si ann=true, sinon code releve). */
    private void aPick(AccessibilityNodeInfo root, boolean inApp, long now, boolean ann) {
        String wanted = ann ? (aOvAnn != null ? aOvAnn : aRow.annotation)
                : (aOvAnom != null ? aOvAnom : aRow.anomaly);
        java.util.ArrayList<AccessibilityNodeInfo> nodes = new java.util.ArrayList<>();
        java.util.ArrayList<String> texts = new java.util.ArrayList<>();
        if (inApp) collectOptions(root, nodes, texts);
        int minOpts = 3;
        if (ann && texts.size() < 3 && inApp) {
            // La liste Annotation n'est pas numerotee: on prend les textes apparus apres l'ouverture
            nodes.clear();
            texts.clear();
            collectNew(root, nodes, texts, 0);
            minOpts = 2;
        }
        if (texts.size() >= minOpts) {
            int idx = Meters.bestMatch(texts, wanted);
            if (idx >= 0) {
                aOptKey = Meters.stripCode(Meters.norm(texts.get(idx)));
                boolean ok = tapNode(nodes.get(idx));
                if (!ok) ok = clickUp(nodes.get(idx));
                log((ann ? "annotation" : "anomalie") + ": choix " + texts.get(idx) + " (" + ok + ")");
                aGo(ann ? A_AN_CHECK : A_ZL_CHECK, da(700));
                return;
            }
            // On remonte d'abord vers le haut de la liste (elle peut s'ouvrir au milieu), puis on descend
            String sig = texts.toString();
            if (aScrolls > 0 && sig.equals(aLastOpts)) aStuck++;
            else aStuck = 0;
            if (aStuck >= 2 && aScrollDir < 0) {
                aScrollDir = 1;
                aStuck = 0;
                aLastOpts = "";
            }
            if (aStuck < 2 && aScrolls < 40) {
                aLastOpts = sig;
                if (aScrollDir < 0) scrollBackward(root);
                else scrollForward(root);
                aScrolls++;
                aPost(700);
                return;
            }
            log("options vues: " + texts);
            performGlobalAction(GLOBAL_ACTION_BACK);
            if (ann && aAnRetry < 1) {
                // la liste s'est ouverte mais le choix n'y a pas ete vu (ecran en transition): on referme et on rouvre une fois
                aAnRetry++;
                log("annotation: choix " + wanted + " non vu, 2e essai");
                aGo(A_AN_OPEN, 1000);
                return;
            }
            if (ann) {
                aFail(Meters.UNKNOWN, "STOP: annotation introuvable dans la liste: " + wanted);
            } else {
                aFail(Meters.UNKNOWN, "STOP: anomalie inconnue: " + wanted
                        + " (ecran de cloture ouvert, a terminer a la main)");
            }
            return;
        }
        if (now - aT > 4000) {
            aFail(Meters.ERROR, "STOP: la liste " + (ann ? "Annotation" : "Code releve")
                    + " ne s'ouvre pas (options vues: " + texts + ")");
            return;
        }
        aPost(POLL);
    }

    private void aCheck(AccessibilityNodeInfo root, boolean inApp, long now, boolean ann) {
        boolean closed = inApp && (ann ? findId(root, "modelInputIdx", 0) != null
                : findText(root, "Cl\u00F4turer l", 0) != null);
        if (closed && screenHasKey(root, aOptKey)) {
            if (ann) {
                log("annotation confirmee: " + aOptKey);
                aAnnDone = aId;
                aGo(A_EN_TAP, 200);
            } else {
                log("anomalie confirmee: " + aOptKey);
                startPhotoClosure();
                aPhase = A_ZL_PHOTO;
            }
            return;
        }
        if (now - aT > 3000) {
            aFail(Meters.ERROR, "STOP: choix non confirme (" + aOptKey + ")");
            return;
        }
        aPost(POLL);
    }

    // --- Saisie de l'index (ecran Releve) ---

    /** L'index de aRow ne doit pas etre tape si l'ecran est passe a un autre compteur. */
    private boolean wrongMeterOnScreen(AccessibilityNodeInfo root) {
        String shown = readMeterId(root);
        if (!AutoPlan.otherMeter(aId, shown)) return false;
        aFail(Meters.ERROR, "STOP: l'ecran montre " + shown + ", l'index de " + aId + " n'est pas saisi");
        return true;
    }

    private void aEnTap(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo f = inApp ? findId(root, "modelInputIdx", 0) : null;
        if (f == null) {
            if (now - aT > 4000) aFail(Meters.ERROR, "STOP: champ index introuvable");
            else aPost(POLL);
            return;
        }
        if (!isEmptyField(f)) {
            if (aTries < 3) {
                aTries++;
                clearField(f);
                aPost(300);
            } else {
                aFail(Meters.ERROR, "STOP: le champ index n'est pas vide");
            }
            return;
        }
        boolean t = tapNode(f);
        log("index: champ touche (" + t + ")");
        aGo(A_EN_TYPE, d(300));
    }

    private void aEnType(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo f = inApp ? findId(root, "modelInputIdx", 0) : null;
        KeyboardService k = KeyboardService.instance;
        if (f != null && wrongMeterOnScreen(root)) return;
        if (f != null && isEmptyField(f) && k != null && k.typeText(aValue)) {
            log("index: saisie de " + aValue);
            aGo(A_EN_GO, d(300));
            return;
        }
        // le clavier peut tarder (surtout apres le choix de l'annotation): on le redemande
        if (f != null && aTries < 10 && now - aT > 400L * (aTries + 1)) {
            aTries++;
            if (aTries % 2 == 1) tapNode(f);
            if (k != null) k.showNow();
        }
        if (now - aT > 7000) {
            aFail(Meters.ERROR, "STOP: clavier pas pret pour la saisie");
            return;
        }
        aPost(POLL);
    }

    private void aEnGo(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo f = inApp ? findId(root, "modelInputIdx", 0) : null;
        if (f != null && wrongMeterOnScreen(root)) return;
        if (f != null && aValue.equals(textOf(f))) {
            aPhase = A_EN_WAIT;
            aWaitSubmit = true;
            if (!submit(aValue)) {
                aWaitSubmit = false;
                aFail(Meters.ERROR, "STOP: envoi refuse");
            }
            return;
        }
        if (now - aT > 1500) {
            String c = f == null ? "?" : textOf(f);
            aFail(Meters.ERROR, "STOP: champ=" + c + " au lieu de " + aValue);
            return;
        }
        aPost(POLL);
    }

    /** Appele par finish() quand un envoi (ou la photo d'une cloture) se termine. */
    private void autoSubmitDone(String msg) {
        aWaitSubmit = false;
        if (!autoRunning) return;
        if (aPhase == A_EN_WAIT && msg.startsWith("FIN OK")) {
            aSent++;
            if (aRow != null && aValue != null && !aValue.isEmpty()) aRow.newIdx = aValue;
            aFailRun = 0;
            if (!aSingle) GpsTrack.markAuto(ScanService.this, aRow);
            aMark(Meters.SENT, aReview.isEmpty() ? msg : msg + " | A VERIFIER: " + aReview);
            markResume(aRow);
            aReview = "";
            if (aSingle) {
                autoStop("FIN: compteur suivant atteint");
                return;
            }
            aRetries = 0;
            aGo(A_READ, d(500));
            return;
        }
        if (aPhase == A_EN_WAIT && msg.equals("PHOTO_SKIP")) {
            aMark(Meters.PHOTO, SKIP_TAG + "photo requise");
            aGo(A_CLEAR, 700);
            return;
        }
        if (msg.contains("photo demandee")) {
            aFail(Meters.PHOTO, msg);
            return;
        }
        aFail(Meters.ERROR, msg);
    }

    // --- Anomalie: Localisation, Je ne peux pas localiser, Code releve, photo, cloture ---

    private void aZlArrow(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo loc = inApp ? findText(root, "Localisation", 0) : null;
        if (loc == null) {
            if (now - aT > 4000) aFail(Meters.ERROR, "STOP: barre Localisation introuvable");
            else aPost(POLL);
            return;
        }
        Rect r = new Rect();
        loc.getBoundsInScreen(r);
        float fx = aArrow == 0 ? 0.915f : (aArrow == 1 ? 0.88f : 0.95f);
        aArrow++;
        boolean ok = tapAbs(dm().widthPixels * fx, r.centerY());
        log("anomalie: fleche Localisation (" + ok + ")");
        aPhase = A_ZL_BTN;
        aT = now;
        aPost(da(800));
    }

    private void aZlBtn(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo b = inApp ? findText(root, "ne peux pas localiser", 0) : null;
        if (b != null) {
            boolean ok = tapNode(b);
            if (!ok) ok = clickUp(b);
            log("anomalie: 'Je ne peux pas localiser' (" + ok + ")");
            aGo(A_ZL_CLOSURE, da(800));
            return;
        }
        if (now - aT > 3500) {
            if (aArrow < 3) aGo(A_ZL_ARROW, 100);
            else aFail(Meters.ERROR, "STOP: ecran Localisation non ouvert");
            return;
        }
        aPost(POLL);
    }

    private void aZlClosure(AccessibilityNodeInfo root, boolean inApp, long now) {
        if (inApp && findText(root, "Cl\u00F4ture de l", 0) != null) {
            aGo(A_ZL_OPEN, da(300));
            return;
        }
        if (now - aT > 5000) {
            aFail(Meters.ERROR, "STOP: ecran Cloture de l'intervention non ouvert");
            return;
        }
        aPost(POLL);
    }

    private void aZlOpen(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo lab = inApp ? findText(root, "Code rel", 0) : null;
        if (lab == null) {
            if (now - aT > 3000) aFail(Meters.ERROR, "STOP: ligne Code releve introuvable");
            else aPost(POLL);
            return;
        }
        Rect r = new Rect();
        lab.getBoundsInScreen(r);
        boolean ok = tapAbs(dm().widthPixels * 0.88f, r.centerY());
        log("anomalie: ouverture de la liste Code releve (" + ok + ")");
        aScrolls = 0;
        aStuck = 0;
        aScrollDir = -1;
        aLastOpts = "";
        aGo(A_ZL_PICK, da(600));
    }

    private void startPhotoClosure() {
        busy = true;
        closureFlow = true;
        aWaitSubmit = true;
        photoPhase = 1;
        photoBackT = 0;
        photoTaps = 0;
        photoSnap = 0;
        camShots = 0;
        photoConfirmed = false;
        photoT = SystemClock.uptimeMillis();
        photoStart = photoT;
        log("PHOTO (cloture): ouverture de l'appareil photo");
        handler.postDelayed(photoStep, 400);
    }

    private void autoClosureBack() {
        aWaitSubmit = false;
        busy = false;
        if (autoRunning) aGo(A_ZL_CLOSE, da(500));
    }

    private void aZlClose(AccessibilityNodeInfo root, boolean inApp, long now) {
        AccessibilityNodeInfo b = inApp ? findText(root, "Cl\u00F4turer l", 0) : null;
        if (b != null) {
            boolean ok = tapNode(b);
            if (!ok) ok = clickUp(b);
            log("anomalie: Cloturer l'intervention (" + ok + ")");
            aGo(A_ZL_NEXT, da(900));
            return;
        }
        if (now - aT > 4000) {
            aFail(Meters.ERROR, "STOP: bouton Cloturer l'intervention introuvable");
            return;
        }
        aPost(POLL);
    }

    private void aZlNext(AccessibilityNodeInfo root, boolean inApp, long now) {
        if (inApp && findId(root, "modelInputIdx", 0) != null) {
            String id = readMeterId(root);
            if (!id.isEmpty() && !id.equals(aId)) {
                aSent++;
                String anDone = aOvAnom != null ? aOvAnom : aRow.anomaly;
                if (aRow != null && Meters.norm(anDone).contains("BLOQUE") && aRow.newIdx.isEmpty()
                        && aRow.oldIdx.matches("\\d{1,9}")) {
                    // compteur bloque: l'index du mois precedent est repris dans le tableau
                    aRow.newIdx = aRow.oldIdx;
                    aRow.note = "bloque: = ancien index" + (aRow.note.isEmpty() ? "" : " | " + aRow.note);
                }
                aMark(Meters.SENT, "FIN OK: anomalie " + anDone);
                markResume(aRow);
                if (aSingle) {
                    autoStop("FIN: compteur suivant atteint");
                    return;
                }
                aRetries = 0;
            aGo(A_READ, 500);
                return;
            }
        }
        if (now - aT > 6000) {
            aFail(Meters.ERROR, "STOP: pas de compteur suivant apres la cloture");
            return;
        }
        aPost(POLL);
    }

    // --- Outils de lecture et de geste ---

    private DisplayMetrics dm() {
        DisplayMetrics d = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        wm.getDefaultDisplay().getRealMetrics(d);
        return d;
    }

    /**
     * Nombre de jours depuis la derniere lecture: nombre seul dans le carre colore situe a droite de "J'ai fini",
     * sur la meme ligne. Renvoie -1 si on ne le trouve pas (rien n'est alors saute).
     */
    private int readDays(AccessibilityNodeInfo root) {
        try {
            AccessibilityNodeInfo fini = findText(root, "fini", 0);
            if (fini == null) return -1;
            Rect fb = new Rect();
            fini.getBoundsInScreen(fb);
            if (fb.width() <= 0) return -1;
            int[] best = {-1, Integer.MAX_VALUE};
            scanDays(root, fb, best, 0);
            return best[0] >= 0 && best[0] <= 400 ? best[0] : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private void scanDays(AccessibilityNodeInfo n, Rect fb, int[] best, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && n.isVisibleToUser()) {
            String s = t.toString().trim();
            if (s.matches("\\d{1,3}")) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.left >= fb.right - 4 && r.centerY() >= fb.top && r.centerY() <= fb.bottom && r.left < best[1]) {
                    best[0] = Integer.parseInt(s);
                    best[1] = r.left;
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) scanDays(n.getChild(i), fb, best, depth + 1);
    }

    private String readMeterId(AccessibilityNodeInfo root) {
        if (root == null) return "";
        String label = meterLabel(root);
        if (label.length() > 0) {
            int i = label.indexOf(':');
            String k = Meters.key(i >= 0 ? label.substring(i + 1) : label);
            if (!k.isEmpty()) return k;
        }
        java.util.ArrayList<String> texts = new java.util.ArrayList<>();
        collectTexts(root, texts, 0);
        for (String t : texts) {
            String k = Meters.key(t);
            if (Meters.norm(t).replace(" ", "").length() >= 6 && Meters.find(k) != null) return k;
        }
        return "";
    }

    /** Textes visibles apparus depuis l'ouverture de la liste (absents de l'ecran de fond). */
    private void collectNew(AccessibilityNodeInfo n, java.util.ArrayList<AccessibilityNodeInfo> nodes,
                            java.util.ArrayList<String> texts, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && n.isVisibleToUser()) {
            String s = t.toString().trim();
            String k = Meters.norm(s);
            if (!s.isEmpty() && s.length() < 60 && !k.isEmpty() && !aBefore.contains(k)) {
                nodes.add(n);
                texts.add(s);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) collectNew(n.getChild(i), nodes, texts, depth + 1);
    }

    /** Diagnostic: noeuds de l'arbre avec classe, texte, description et visibilite (60 maximum). */
    private void dumpTree(AccessibilityNodeInfo n, StringBuilder sb, int depth, int[] cnt) {
        if (n == null || depth > 30 || cnt[0] >= 60) return;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        if ((t != null && t.length() > 0) || (d != null && d.length() > 0)) {
            cnt[0]++;
            String cn = String.valueOf(n.getClassName());
            int dot = cn.lastIndexOf('.');
            if (dot >= 0) cn = cn.substring(dot + 1);
            String ts = t == null ? "" : t.toString();
            String ds = d == null ? "" : d.toString();
            sb.append("[").append(depth).append(" ").append(cn).append(n.isVisibleToUser() ? " V" : " h")
                    .append(" t=").append(ts.length() > 24 ? ts.substring(0, 24) : ts)
                    .append(ds.isEmpty() ? "" : " d=" + (ds.length() > 24 ? ds.substring(0, 24) : ds)).append("] ");
        }
        for (int i = 0; i < n.getChildCount(); i++) dumpTree(n.getChild(i), sb, depth + 1, cnt);
    }

    private void collectTexts(AccessibilityNodeInfo n, java.util.ArrayList<String> out, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && t.length() > 0 && n.isVisibleToUser()) out.add(t.toString());
        for (int i = 0; i < n.getChildCount(); i++) collectTexts(n.getChild(i), out, depth + 1);
    }

    private void collectOptions(AccessibilityNodeInfo n,
                                java.util.ArrayList<AccessibilityNodeInfo> nodes,
                                java.util.ArrayList<String> texts) {
        collectOptions(n, nodes, texts, 0);
    }

    private void collectOptions(AccessibilityNodeInfo n,
                                java.util.ArrayList<AccessibilityNodeInfo> nodes,
                                java.util.ArrayList<String> texts, int depth) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null && n.isVisibleToUser()) {
            String s = t.toString().trim();
            if (OPTION_PAT.matcher(s).matches()) {
                nodes.add(n);
                texts.add(s);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            collectOptions(n.getChild(i), nodes, texts, depth + 1);
        }
    }

    private boolean screenHasKey(AccessibilityNodeInfo root, String key) {
        if (key == null || key.isEmpty()) return false;
        java.util.ArrayList<String> texts = new java.util.ArrayList<>();
        collectTexts(root, texts, 0);
        for (String t : texts) if (Meters.norm(t).contains(key)) return true;
        return false;
    }

    private boolean scrollBackward(AccessibilityNodeInfo n) {
        return scrollBackward(n, 0);
    }
    private boolean scrollBackward(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return false;
        if (n.isScrollable()) {
            return n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            if (scrollBackward(n.getChild(i), depth + 1)) return true;
        }
        return false;
    }

    private boolean scrollForward(AccessibilityNodeInfo n) {
        return scrollForward(n, 0);
    }

    private boolean scrollForward(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return false;
        if (n.isScrollable()) {
            return n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            if (scrollForward(n.getChild(i), depth + 1)) return true;
        }
        return false;
    }

    /** Glisse horizontalement sur la banniere du compteur (suivant = de droite a gauche). */
    private boolean swipe(boolean next) {
        return swipe(next, 300);
    }

    private boolean swipe(boolean next, long durationMs) {
        DisplayMetrics d = dm();
        float y = d.heightPixels * 0.22f;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            AccessibilityNodeInfo m = findText(root, "compteur :", 0);
            if (m != null) {
                Rect r = new Rect();
                m.getBoundsInScreen(r);
                if (r.height() > 0) y = r.centerY();
            }
        }
        boolean ltr = SwipePlan.leftToRight(next);
        float x1 = d.widthPixels * (ltr ? 0.2f : 0.8f);
        float x2 = d.widthPixels * (ltr ? 0.8f : 0.2f);
        Path p = new Path();
        p.moveTo(x1, y);
        p.lineTo(x2, y);
        GestureDescription.StrokeDescription st = new GestureDescription.StrokeDescription(p, 0, durationMs);
        return dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    // ---------- Apprentissage de l'ordre de l'application (glissades seulement, aucune saisie) ----------

    /**
     * Analyse (lecture seule): pour la tournee active, dans l'ordre de la base, combien de passages d'un
     * compteur au suivant sont proches dans l'ordre appris de l'application. Ne modifie rien.
     */
    public String analyzeRoute() {
        ensureLoaded(this);
        java.util.ArrayList<Meters.Row> route = new java.util.ArrayList<>();
        for (Meters.Row r : Meters.ROWS) {
            if (r.extra || r.status == Meters.UNLISTED || !Meters.isActive(r)) continue;
            route.add(r);
        }
        if (route.size() < 2) return "Aucune tournee active: choisissez-la d'abord dans Options.";
        int n1 = 0, n24 = 0, n530 = 0, nFar = 0, nUnk = 0;
        double sec = 0;
        for (int i = 0; i + 1 < route.size(); i++) {
            String a = route.get(i).key, b = route.get(i + 1).key;
            if (!APP_NEXT.containsKey(a)) {
                nUnk++;
                sec += 4.4;
                continue;
            }
            int h = 0;
            String x = a;
            for (int k = 1; k <= 30; k++) {
                x = APP_NEXT.get(x);
                if (x == null) break;
                if (x.equals(b)) {
                    h = k;
                    break;
                }
            }
            if (h == 1) {
                n1++;
                sec += 0.75;
            } else if (h >= 2 && h <= 4) {
                n24++;
                sec += 0.75 * h;
            } else if (h >= 5) {
                n530++;
                sec += 4.4;
            } else {
                nFar++;
                sec += 4.4;
            }
        }
        int pairs = route.size() - 1;
        String m = "Tournee: " + route.size() + " compteurs, " + pairs + " passages\n"
                + "1 glissade: " + n1 + " (" + (100 * n1 / pairs) + "%)\n"
                + "2 a 4 glissades: " + n24 + " (" + (100 * n24 / pairs) + "%)\n"
                + "5 a 30 (recherche): " + n530 + " (" + (100 * n530 / pairs) + "%)\n"
                + "plus loin ou autre sens: " + nFar + " (" + (100 * nFar / pairs) + "%)\n"
                + "ordre non appris: " + nUnk + " (" + (100 * nUnk / pairs) + "%)\n"
                + "Temps d'attente estime: " + Math.round(sec / 60) + " min (tout par recherche: "
                + Math.round(pairs * 4.4 / 60) + " min)";
        log("ANALYSE " + m.replace("\n", " | "));
        return m;
    }

    private boolean learning = false;
    private int learnPhase = 0, learnHops = 0, learnNoChange = 0;
    private long learnT = 0;
    private String learnLast = "";
    private int learnOut = 0;
    private final java.util.HashSet<String> learnSeen = new java.util.HashSet<>();

    /** Parcourt la tournee en glissant de compteur en compteur et memorise l'ordre reel de l'application. */
    public void learnOrder() {
        ensureLoaded(this);
        if (autoRunning || busy || gotoKey != null || syncPhase != 0 || learning) {
            toast("Occupe: reessayez dans un instant");
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !APP.equals(String.valueOf(root.getPackageName()))
                || findId(root, "modelInputIdx", 0) == null) {
            toast("Ouvrez d'abord un compteur (ecran Releve), puis relancez");
            return;
        }
        String id = readMeterId(root);
        if (id.isEmpty()) {
            toast("Compteur illisible: reessayez");
            return;
        }
        learning = true;
        learnPhase = 0;
        learnHops = 0;
        learnNoChange = 0;
        learnOut = 0;
        learnT = SystemClock.uptimeMillis();
        learnLast = id;
        learnSeen.clear();
        learnSeen.add(id);
        stopFlag = false;
        skipTrans = true;
        toast("Apprentissage de l'ordre: demarrage (STOP pour arreter)");
        log("ORDRE: debut au compteur " + id);
        handler.removeCallbacks(learnStep);
        handler.post(learnStep);
    }

    private void flushOrder() {
        orderDirty = 0;
        final java.io.File f = new java.io.File(getFilesDir(), "order.tsv");
        final java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, String> e : APP_NEXT.entrySet()) {
            lines.add(e.getKey() + "\t" + e.getValue());
        }
        SAVER.execute(() -> {
            try (java.io.Writer w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(f), "UTF-8"))) {
                for (String l : lines) w.write(l + "\n");
            } catch (Exception ignored) {
            }
        });
    }

    private void learnEnd(String why) {
        learning = false;
        handler.removeCallbacks(learnStep);
        flushOrder();
        String m = "ORDRE appris: " + learnHops + " compteurs parcourus (" + why + "), dernier "
                + learnLast + ", total memorise " + APP_NEXT.size();
        log(m);
        toast(m);
    }

    private final Runnable learnStep = new Runnable() {
        @Override
        public void run() {
            try {
                step();
            } catch (Throwable e) {
                log("ORDRE ERREUR interne: " + e);
                if (learning) learnEnd("erreur interne");
            }
        }

        private void step() {
            if (!learning) return;
            if (stopFlag) {
                learnEnd("arrete");
                return;
            }
            long now = SystemClock.uptimeMillis();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean ok = root != null && APP.equals(String.valueOf(root.getPackageName()))
                    && findId(root, "modelInputIdx", 0) != null;
            if (learnPhase == 0) {
                if (!ok) {
                    if (now - learnT > 8000) learnEnd("ecran du releve perdu");
                    else handler.postDelayed(this, 300);
                    return;
                }
                swipe(true);
                skipTrans = true;
                learnPhase = 1;
                learnT = now;
                handler.postDelayed(this, 250);
                return;
            }
            String id = ok ? readMeterId(root) : "";
            if (!id.isEmpty() && !id.equals(learnLast)) {
                noteTransition(learnLast, id);
                learnHops++;
                learnNoChange = 0;
                if (!learnSeen.add(id)) {
                    learnEnd("retour a un compteur deja vu: " + id);
                    return;
                }
                // fin de la tournee choisie: plusieurs compteurs de suite hors des tournees actives
                if (!Meters.ACTIVE_T.isEmpty()) {
                    Meters.Row lr = Meters.find(id);
                    if (lr != null && !lr.extra && Meters.isActive(lr)) learnOut = 0;
                    else learnOut++;
                    if (learnOut >= 6) {
                        learnLast = id;
                        learnEnd("fin de la tournee choisie");
                        return;
                    }
                }
                learnLast = id;
                learnPhase = 0;
                learnT = now;
                if (learnHops % 25 == 0) toast("Ordre: " + learnHops + " compteurs...");
                if (learnHops >= 5000) {
                    learnEnd("limite atteinte");
                    return;
                }
                handler.postDelayed(this, 30);
                return;
            }
            if (now - learnT > 2500) {
                learnNoChange++;
                if (learnNoChange >= 3) {
                    learnEnd("fin de liste");
                    return;
                }
                learnPhase = 0;
                handler.postDelayed(this, 120);
                return;
            }
            handler.postDelayed(this, 80);
        }
    };

    /** Glissade faite sur le bandeau du clavier: meme sens du doigt dans l'application (gauche/droite). */
    public void swipeFinger(final boolean leftToRight) {
        handler.post(() -> {
            if (busy || autoRunning) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
            DisplayMetrics d = dm();
            float y = d.heightPixels * 0.22f;
            AccessibilityNodeInfo m = findText(root, "compteur :", 0);
            if (m != null) {
                Rect r = new Rect();
                m.getBoundsInScreen(r);
                if (r.height() > 0) y = r.centerY();
            }
            float x1 = d.widthPixels * (leftToRight ? 0.2f : 0.8f);
            float x2 = d.widthPixels * (leftToRight ? 0.8f : 0.2f);
            Path p = new Path();
            p.moveTo(x1, y);
            p.lineTo(x2, y);
            GestureDescription.StrokeDescription st = new GestureDescription.StrokeDescription(p, 0, 300);
            boolean ok = dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
            log("bandeau: glissade " + (leftToRight ? "gauche>droite" : "droite>gauche") + " (" + ok + ")");
            skipTrans = true;
            refreshStrip();
        });
    }

    /** Test: une seule glissade, avec le compteur affiche avant et apres. */
    public void testSwipe(final boolean next) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String before = root == null ? "?" : meterLabel(root);
        t0 = SystemClock.uptimeMillis();
        boolean ok = swipe(next);
        log("TEST swipe " + (next ? "suivant" : "precedent") + " (" + ok + "), avant: " + before);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo r2 = getRootInActiveWindow();
                log("TEST swipe, apres: " + (r2 == null ? "?" : meterLabel(r2)));
            }
        }, 1500);
    }

    private boolean tapCameraClosure() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo lab = findText(root, "Prise de photo", 0);
        AccessibilityNodeInfo cam = null;
        if (lab != null) {
            Rect f = new Rect();
            lab.getBoundsInScreen(f);
            cam = findRightOf(root, f, 0);
        }
        if (cam != null) {
            boolean t = tapNode(cam);
            log("cloture: bouton appareil photo touche (" + t + ")");
            return t;
        }
        boolean t = tap(0.9f, 0.135f);
        log("cloture: appareil photo, position fixe (" + t + ")");
        return t;
    }

    // ---------- Outils ----------

    private boolean tap(float fx, float fy) {
        DisplayMetrics dm = new DisplayMetrics();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        wm.getDefaultDisplay().getRealMetrics(dm);
        return tapAbs(dm.widthPixels * fx, dm.heightPixels * fy);
    }

    private boolean tapAbs(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, 80);
        final GestureDescription g = new GestureDescription.Builder().addStroke(st).build();
        if (stopButton != null && stopButton.makeWay(x, y)) {   // le temps que le bouton STOP s'ecarte
            handler.postDelayed(() -> {
                if (!stopFlag) dispatchGesture(g, null, null);
            }, 120);
            return true;
        }
        return dispatchGesture(g, null, null);
    }

    private AccessibilityNodeInfo findId(AccessibilityNodeInfo n, String id, int depth) {
        if (n == null || depth > 30) return null;
        String vid = n.getViewIdResourceName();
        if (vid != null && vid.endsWith(id) && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findId(n.getChild(i), id, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    /** Bouton de fermeture d'un message (Ok / OK. / D'accord...): texte, description ou identifiant. */
    private AccessibilityNodeInfo findOkButton(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return null;
        String t = n.getText() == null ? "" : n.getText().toString().trim();
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim();
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase();
        String[] a = {t, d};
        for (String x : a) {
            String k = x.toLowerCase().replace(".", "").replace("!", "").trim();
            if (k.equals("ok") || k.equals("oui") || k.equals("d'accord") || k.equals("d\u2019accord")
                    || k.equals("fermer") || k.equals("compris") || k.equals("\u0645\u0648\u0627\u0641\u0642")
                    || k.equals("\u062D\u0633\u0646\u0627")) return n;
        }
        if (id.contains("confirm") || id.endsWith("btn_ok") || id.contains("positive")
                || id.contains("swal") && id.contains("ok")) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findOkButton(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    /** Touche le bouton Ok du message: geste, puis clic accessibilite, puis parent cliquable. */
    private int okAttempt = 0;
    private long okT = 0;

    private int kbHides = 0;

    /** Automatique groupee seulement: ferme le clavier. true = attendre avant de toucher le bouton. */
    private boolean hideKbForButton() {
        KeyboardService k = KeyboardService.instance;
        if (k == null || !AutoPlan.hideBeforeButton(autoRunning && !aSingle, keyboardShown(), kbHides)) return false;
        kbHides++;
        k.requestHideSelf(0);
        log("clavier ferme avant J'ai fini");
        return true;
    }

    private boolean kbBack = false;

    /** 2e "J'ai fini", a la main comme en groupe: ferme le clavier. true = attendre avant de toucher. */
    private boolean hideKbForSecond() {
        KeyboardService k = KeyboardService.instance;
        if (k == null || !AutoPlan.hideBeforeSecond(keyboardShown(), kbHides)) return false;
        kbHides++;
        k.requestHideSelf(0);
        if (!(autoRunning && !aSingle)) kbBack = true;
        log("clavier ferme avant J'ai fini 2");
        return true;
    }

    private boolean keyboardShown() {
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean pressOk(AccessibilityNodeInfo root, AccessibilityNodeInfo alert) {
        long nowOk = SystemClock.uptimeMillis();
        if (nowOk - okT > 3000) okAttempt = 0;   // nouveau message
        okT = nowOk;
        boolean okByHand = !(autoRunning && !aSingle);
        AutoPlan.Ok how = okByHand ? AutoPlan.okActionByHand(keyboardShown(), okAttempt++)
                : AutoPlan.okAction(keyboardShown(), okAttempt++);
        KeyboardService kb = KeyboardService.instance;
        if (how == AutoPlan.Ok.HIDE_KEYBOARD && kb != null) {
            kb.requestHideSelf(0);
            // a la main: le clic "accessibilite" ne peut pas tomber sur le clavier, inutile d'attendre sa fermeture
            AccessibilityNodeInfo now0 = autoRunning && !aSingle ? null : findOkButton(root, 0);
            if (now0 != null) log("message: Ok clic immediat (" + clickUp(now0) + ")");
            else log("message: clavier ferme avant de toucher Ok");
            return true;
        }
        AccessibilityNodeInfo ok = findOkButton(root, 0);
        if (ok == null) {
            if (alert != null) {
                // dernier recours: le bouton est sous le texte du message, centre horizontalement
                Rect r = new Rect();
                alert.getBoundsInScreen(r);
                DisplayMetrics dm = dm();
                boolean g = tapAbs(Math.min(dm.widthPixels * 0.5f, Math.max(r.centerX(), dm.widthPixels * 0.35f)),
                        Math.min(dm.heightPixels * 0.95f, r.bottom + dm.heightPixels * 0.09f));
                log("message: bouton Ok introuvable, toucher sous le texte (" + g + ")");
                return g;
            }
            return false;
        }
        if (okByHand) {
            Rect rb = new Rect();
            ok.getBoundsInScreen(rb);
            log("Ok: essai " + okAttempt + " actif=" + ok.isEnabled() + " visible=" + ok.isVisibleToUser() + " cliquable=" + ok.isClickable()
                    + " zone=" + rb.toShortString());
        }
        boolean t = how == AutoPlan.Ok.CLICK ? clickUp(ok) : tapNode(ok);
        if (!t) t = how == AutoPlan.Ok.CLICK ? tapNode(ok) : clickUp(ok);
        log("message: Ok " + (how == AutoPlan.Ok.CLICK ? "clic" : "touche") + " (" + t + ")");
        return t;
    }

    private AccessibilityNodeInfo findText(AccessibilityNodeInfo n, String s, int depth) {
        if (n == null || depth > 30) return null;
        CharSequence t = n.getText();
        if (t != null && t.toString().contains(s)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findText(n.getChild(i), s, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private AccessibilityNodeInfo findExact(AccessibilityNodeInfo n, String s, int depth) {
        if (n == null || depth > 30) return null;
        CharSequence t = n.getText();
        if (t != null && t.toString().trim().equalsIgnoreCase(s)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findExact(n.getChild(i), s, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private boolean clickUp(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo c = n;
        for (int i = 0; i < 5 && c != null; i++) {
            if (c.isClickable()) {
                return c.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            c = c.getParent();
        }
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private final Runnable capture = new Runnable() {
        @Override
        public void run() {
            pending = false;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            if (!APP.equals(String.valueOf(root.getPackageName()))) return;
            StringBuilder sb = new StringBuilder();
            dump(root, 0, sb);
            String s = sb.toString();
            if (s.equals(last)) return;
            last = s;
            add("=== ecran ===\n" + s, false);
        }
    };

    // ---------- Bandeau au-dessus du clavier (compteur + ancien index) ----------

    private boolean stripPending = false;
    // Sur un telephone lent, on espace les mises a jour du bandeau (mesure de la duree reelle)
    private long stripDelay = 300;
    private final Runnable stripUpdateTimed = new Runnable() {
        @Override
        public void run() {
            {
                long idleK = SystemClock.uptimeMillis() - KeyboardService.lastKeyT;
                if (KeyboardService.quickOpen) {   // panneau de saisie rapide ouvert: pas de lecture de l'ecran
                    handler.postDelayed(this, 1200);
                    return;
                }
                if (idleK < 450) {   // frappe en cours: on ne lit pas l'ecran maintenant (evite le ralentissement)
                    handler.postDelayed(this, 480 - idleK);
                    return;
                }
            }
            long st = SystemClock.uptimeMillis();
            stripUpdate.run();
            long d = SystemClock.uptimeMillis() - st;
            slowLog("bandeau", d);
            stripDelay = Math.max(400, Math.min(2000, d * 6));
        }
    };
    private String curKey = "";
    private String prevKey = "";
    private final Runnable stripUpdate = new Runnable() {
        @Override
        public void run() {
            stripPending = false;
            if (todoPhase != 0) return;   // pendant la lecture de A realiser le bandeau ralentit tout
            if (learning) return;   // pendant l'apprentissage on ne partage pas la lecture de l'ecran avec le bandeau
            KeyboardService k = KeyboardService.instance;
            if (k == null || !KeyboardService.stripOn) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
            if (findId(root, "modelInputIdx", 0) == null) return;
            ensureLoaded(ScanService.this);
            String label = meterLabel(root);
            int i = label.indexOf(':');
            String shown = i >= 0 ? label.substring(i + 1).trim() : label;
            String id = readMeterId(root);
            Meters.Row r = id.isEmpty() ? null : lookupRow(root, id);
            // alerte: un compteur du tableau, place juste apres le precedent, n'a pas ete propose
            if (!id.isEmpty()) lastView = false;
            if (!id.isEmpty() && !autoRunning) GpsTrack.arm(ScanService.this);
            if (!id.isEmpty() && !id.equals(curKey)) {
                if (skipTrans) skipTrans = false;
                else if (!busy && !autoRunning && gotoKey == null) noteTransition(curKey, id);
                prevKey = curKey;
                curKey = id;
            }
            String alertTxt = "", alertNum = "";
            try {
                if (r != null && !r.extra && !prevKey.isEmpty()) {
                    Meters.Row p = Meters.find(prevKey);
                    if (p != null && !p.extra) {
                        int ip = Meters.ROWS.indexOf(p), ic = Meters.ROWS.indexOf(r);
                        if (ip >= 0 && ic > ip + 1 && ic - ip <= 6) {
                            int n = 0;
                            Meters.Row first = null;
                            for (int j = ip + 1; j < ic; j++) {
                                Meters.Row x = Meters.ROWS.get(j);
                                if (x.extra || x.status != Meters.NEW || !Meters.isActive(x)) continue;
                                n++;
                                if (first == null) first = x;
                            }
                            if (first != null) {
                                alertNum = first.key;
                                alertTxt = first.key + (n > 1 ? "  +" + (n - 1) : "");
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            k.setStripAlert(alertTxt, alertNum);
            boolean holdNow = holdT != 0 && SystemClock.uptimeMillis() - holdT < 30000;
            k.setCamHint(holdNow);
            if (r != null) {
                String name = shown.isEmpty() ? r.compteur : shown;
                String note = "";
                if (!r.warn.isEmpty()) note = "\u26A0 compteur different (tableau " + r.compteur + ") : toucher = confirmer";
                if (holdNow) note = note.isEmpty() ? "! valider a la main" : note + " | ! valider a la main";
                int oflag = 0;
                try {
                    String ds = r.oldIdx.replaceAll("\\D", ""), dn = newShown(r).replaceAll("\\D", "");
                    if (!ds.isEmpty() && !dn.isEmpty() && ds.length() < 12 && dn.length() < 12) {
                        long ov = Long.parseLong(ds), nv = Long.parseLong(dn);
                        if (nv < ov) {
                            oflag = 2;
                            note = note.isEmpty() ? "\u26A0 ancien > nouveau : ancien douteux ?"
                                    : note + " | ancien > nouveau";
                        } else if (manualOut(r, ov, nv)) {
                            oflag = 1;
                            note = note.isEmpty() ? "\u26A0 " + Smart.describe(r) : note + " | " + Smart.describe(r);
                        }
                    }
                } catch (Throwable ignored) {
                }
                k.setOldFlag(oflag);
                try {
                    boolean typed = newShown(r) != null && !newShown(r).trim().isEmpty();
                    long ex = (!typed && r.status != Meters.SENT) ? Smart.expectedLoose(r) : -1;
                    FloatCards.updateExpected(ex >= 0 ? (Smart.expectedWeak(r) ? "~" : "") + ex
                            : (typed || r.status == Meters.SENT ? "" : "?"));
                } catch (Throwable ignored) {
                }
                k.setStripData(name, r.oldIdx, newShown(r), r.status == Meters.SUSPECT, note);
            } else if (!shown.isEmpty()) {
                FloatCards.updateExpected("");
                k.setOldFlag(0);
                String z = shown.trim();
                int zi = 0;
                while (zi < z.length() - 1 && z.charAt(zi) == '0') zi++;
                String txt = z.substring(zi) + "   |   (absent du tableau)";
                if (holdNow) txt = txt + "   |   ! valider a la main";
                k.setStrip(txt);
            } else {
                k.setStrip("");
            }
        }
    };

    public void refreshStrip() {
        if (stripPending) return;
        stripPending = true;
        handler.postDelayed(stripUpdate, 120);
    }

    private boolean awayFromApp = false;
    private final Runnable refocus = new Runnable() {
        @Override
        public void run() {
            if (busy || autoRunning || camPhase != 0) return;   // photo en cours: rien ne doit recouvrir la fenetre
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
            AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
            if (field == null) return;
            if (findText(root, "Photo obligatoire", 0) != null || findAlert(root) != null) return;
            KeyboardService k = KeyboardService.instance;
            if (!field.isFocused()) {
                boolean t = tapNode(field);
                log("retour dans l'application: champ index touche (" + t + ")");
            }
            if (k != null) k.showNow();
        }
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        CharSequence p = event.getPackageName();
        if (p != null && !APP.equals(p.toString())) {
            String ps = p.toString();
            if (!ps.equals(getPackageName()) && !ps.equals("com.android.systemui")
                    && !ps.contains("inputmethod")) {
                awayFromApp = true;
            }
            if (ps.toLowerCase().contains("camera") && camKey.isEmpty() && !curKey.isEmpty()) {
                camKey = curKey;
                camOpenT = SystemClock.uptimeMillis();
            }
            // photo prise a la main avec l'appareil photo: copie des que l'ecran de validation apparait
            if (photoProof && photoPhase == 0 && !busy && !manualCheckPending
                    && ps.toLowerCase().contains("camera") && !lastMeterId.isEmpty()
                    && SystemClock.uptimeMillis() - lastMeterT < 180000) {
                manualCheckPending = true;
                handler.postDelayed(manualCheck, 250);
            }
            return;
        }
        if (p == null) return;
        if (!camKey.isEmpty()) {
            if (SystemClock.uptimeMillis() - camOpenT > 2500) markPhoto(camKey);
            camKey = "";
        }
        manualSnapped = false;
        if (photoProof && !trackPending) {
            trackPending = true;
            // au plus une lecture de l'ecran toutes les 1,5 s (evite de saccader le clavier pendant la saisie)
            long wait = Math.max(400, 1500 - (SystemClock.uptimeMillis() - trackLast));
            handler.postDelayed(trackMeter, wait);
        }
        if (awayFromApp) {
            awayFromApp = false;
            handler.removeCallbacks(refocus);
            handler.postDelayed(refocus, 900);
        }
        if (KeyboardService.stripOn && !stripPending) {
            stripPending = true;
            handler.postDelayed(stripUpdateTimed, stripDelay);
        }
        if (!shPending) {
            shPending = true;
            handler.postDelayed(shadowRec, shDelay);
        }
    }

    // ---------- Enregistreur de saisie: aucun index tape ne doit se perdre ----------

    private boolean shPending = false;
    private long shDelay = 150;
    private String shKey = "";
    private String shBase = "";
    private String shLast = "";
    /** Index tape mais pas encore envoye: sert au bandeau, jamais ecrit dans le tableau. */
    private Meters.Row shPendRow = null;
    private String shPendVal = "";

    private String newShown(Meters.Row r) {
        return r == shPendRow && shPendRow != null && !shPendVal.isEmpty() && (r.newIdx == null || r.newIdx.isEmpty()) ? shPendVal : r.newIdx;
    }

    /**
     * Surveille le champ "nouvel index" de l'application d'origine. Chaque valeur tapee (a la main,
     * avec ou sans notre bouton VALIDER) est copiee tout de suite dans le tableau; si l'utilisateur
     * efface et retape, la derniere valeur remplace la precedente.
     */
    private final Runnable shadowRec = new Runnable() {
        @Override
        public void run() {
            {
                long idleK = SystemClock.uptimeMillis() - KeyboardService.lastKeyT;
                if (KeyboardService.quickOpen) {   // panneau de saisie rapide ouvert: pas de lecture de l'ecran
                    handler.postDelayed(this, 1200);
                    return;
                }
                if (idleK < 450) {   // frappe en cours: on ne lit pas l'ecran maintenant (evite le ralentissement)
                    handler.postDelayed(this, 480 - idleK);
                    return;
                }
            }
            shPending = false;
            long st = SystemClock.uptimeMillis();
            try {
                if (busy || autoRunning || photoPhase != 0 || gotoKey != null || syncPhase != 0) return;
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
                AccessibilityNodeInfo field = findId(root, "modelInputIdx", 0);
                if (field == null) return;
                String txt = textOf(field).replace(" ", "");
                String id = readMeterId(root);
                if (id.isEmpty()) return;
                if (!id.equals(shKey)) {
                    shPendRow = null;
                    shPendVal = "";
                    shKey = id;
                    shBase = txt;
                    shLast = "";
                }
                if (txt.isEmpty()) {
                    shPendRow = null;
                    shPendVal = "";
                }
                if (txt.isEmpty() || !txt.matches("\\d{1,9}")) return;
                if (txt.equals(shLast)) return;
                if (shLast.isEmpty() && txt.equals(shBase)) return; // valeur deja la a l'arrivee
                shLast = txt;
                ensureLoaded(ScanService.this);
                Meters.Row r = lookupRow(root, id);
                if (r == null || txt.equals(r.newIdx)) return;
                // la valeur est seulement retenue en memoire (alerte et bandeau): elle entre dans le tableau a la fin de l'envoi
                shPendRow = r;
                shPendVal = txt;
                log("SAISIE vue (pas encore enregistree): " + id + " = " + txt);
            } catch (Throwable ignored) {
            } finally {
                long d = SystemClock.uptimeMillis() - st;
                shDelay = Math.max(150, Math.min(800, d * 3));
            }
        }
    };

    // ---------- Photos prises a la main ----------

    private String lastMeterId = "";

    /** Numero du compteur affiche dans l'application d'origine (dernier lu). */
    public String currentMeterId() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && APP.equals(String.valueOf(root.getPackageName()))) {
                String live = readMeterId(root);
                if (live != null && !live.isEmpty()) return live;
            }
        } catch (Throwable ignored) {
        }
        return lastMeterId == null ? "" : lastMeterId;
    }
    private long lastMeterT = 0;
    private boolean trackPending = false;
    private long trackLast = 0;
    private boolean manualCheckPending = false;
    private boolean manualSnapped = false;

    /** Memorise le compteur affiche dans l'application d'origine (pour les photos prises a la main). */
    private final Runnable trackMeter = new Runnable() {
        @Override
        public void run() {
            {
                long idleK = SystemClock.uptimeMillis() - KeyboardService.lastKeyT;
                if (KeyboardService.quickOpen) {   // panneau de saisie rapide ouvert: pas de lecture de l'ecran
                    handler.postDelayed(this, 1200);
                    return;
                }
                if (idleK < 450) {   // frappe en cours: on ne lit pas l'ecran maintenant (evite le ralentissement)
                    handler.postDelayed(this, 480 - idleK);
                    return;
                }
            }
            trackPending = false;
            trackLast = SystemClock.uptimeMillis();
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null || !APP.equals(String.valueOf(root.getPackageName()))) return;
                AccessibilityNodeInfo idxField = findId(root, "modelInputIdx", 0);
                if (idxField == null) return;
                if (infoBusy) return;
                String id = readMeterId(root);
                if (!id.isEmpty()) {
                    lastMeterId = id;
                    lastMeterT = SystemClock.uptimeMillis();
                    // infos du compteur lues a l'ecran: pour completer le rapport Excel
                    String[] inf = scrapeInfo(root);
                    Meters.Row row = Meters.find(id);
                    if (row != null) {
                        Meters.fillGaps(row, inf);
                    } else {
                        if (Meters.SEEN.size() > 3000) Meters.SEEN.clear();
                        Meters.SEEN.put(id, inf);
                        if (!infoLogged && Meters.SEEN.size() <= 3) {
                            infoLogged = true;
                            log("INFO ecran (compteur hors tableau): " + screenSummary());
                        }
                    }
                    // compteur nouveau (hors tableau) dont le contrat manque: lecture de l'ecran Localisation
                    try {
                        Meters.Row rw = Meters.find(id);
                        boolean unknown = rw == null || (rw.extra && rw.contrat.isEmpty());
                        CharSequence ft = idxField.getText();
                        String fs = ft == null ? "" : ft.toString().trim();
                        boolean fieldEmpty = fs.isEmpty() || fs.equalsIgnoreCase("index");
                        if (unknown && inf[2].isEmpty() && fieldEmpty && !infoTried.contains(id)
                                && !autoRunning && !busy && gotoKey == null && !KeyboardService.quickOpen) {
                            startInfoScan(id);
                        }
                    } catch (Throwable ignored2) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    };

    private boolean infoLogged = false;

    // ---- Lecture des informations completes d'un compteur nouveau (ecran Localisation de l'application d'origine) ----
    private boolean infoBusy = false;
    private int infoPhase = 0, infoArrow = 0;
    private long infoT = 0;
    private String infoKey = "";
    private final java.util.HashSet<String> infoTried = new java.util.HashSet<>();

    private void startInfoScan(String id) {
        infoBusy = true;
        infoKey = id;
        infoPhase = 0;
        infoArrow = 0;
        infoT = SystemClock.uptimeMillis();
        infoTried.add(id);
        log("INFO CONTRAT: lecture de l'ecran Localisation pour " + id);
        handler.post(infoStep);
    }

    private void infoEnd(String why) {
        infoBusy = false;
        log("INFO CONTRAT: " + why);
    }

    private final Runnable infoStep = new Runnable() {
        @Override
        public void run() {
            if (!infoBusy) return;
            try {
                long now = SystemClock.uptimeMillis();
                AccessibilityNodeInfo root = getRootInActiveWindow();
                boolean inApp = root != null && APP.equals(String.valueOf(root.getPackageName()));
                if (!inApp) {
                    if (now - infoT > 4000) infoEnd("abandon (application d'origine non affichee)");
                    else handler.postDelayed(this, 300);
                    return;
                }
                if (infoPhase == 0) {
                    AccessibilityNodeInfo loc = findText(root, "Localisation", 0);
                    if (loc == null) {
                        if (now - infoT > 4000) infoEnd("barre Localisation introuvable");
                        else handler.postDelayed(this, 300);
                        return;
                    }
                    Rect r = new Rect();
                    loc.getBoundsInScreen(r);
                    float fx = infoArrow == 0 ? 0.915f : (infoArrow == 1 ? 0.88f : 0.95f);
                    infoArrow++;
                    tapAbs(dm().widthPixels * fx, r.centerY());
                    infoPhase = 1;
                    infoT = now;
                    handler.postDelayed(this, 800);
                } else if (infoPhase == 1) {
                    if (findText(root, "Informations contrat", 0) != null) {
                        java.util.ArrayList<String> t = new java.util.ArrayList<>();
                        collectTexts(root, t, 0);
                        applyContractInfo(infoKey, t);
                        infoPhase = 2;
                        infoT = now;
                        handler.postDelayed(this, 200);
                    } else if (now - infoT > 3500) {
                        if (infoArrow < 3) {
                            infoPhase = 0;
                            handler.postDelayed(this, 100);
                        } else infoEnd("ecran Localisation non ouvert");
                    } else handler.postDelayed(this, 300);
                } else if (infoPhase == 2) {
                    AccessibilityNodeInfo b = findText(root, "peux relever", 0);
                    if (b != null) {
                        boolean ok = tapNode(b);
                        if (!ok) ok = clickUp(b);
                        infoPhase = 3;
                        infoT = now;
                        handler.postDelayed(this, 800);
                    } else if (now - infoT > 4000) {
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        infoEnd("bouton 'Je peux relever le compteur' introuvable (retour arriere)");
                    } else handler.postDelayed(this, 300);
                } else {
                    if (findId(root, "modelInputIdx", 0) != null) {
                        infoEnd("termine, retour a l'ecran de saisie");
                    } else if (now - infoT > 5000) {
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        infoEnd("retour a la saisie non confirme (retour arriere)");
                    } else handler.postDelayed(this, 300);
                }
            } catch (Throwable t) {
                infoEnd("erreur " + t.getMessage());
            }
        }
    };

    /** Lit "Informations contrat n° X", l'etat, le nom, l'adresse, le telephone et les infos equipement. */
    private void applyContractInfo(String id, java.util.ArrayList<String> t) {
        String contrat = "", name = "", addr = "", phone = "";
        int iC = -1, iE = -1, iEq = t.size();
        for (int i = 0; i < t.size(); i++) {
            String s = t.get(i).trim();
            String n = Meters.norm(s);
            if (iC < 0 && n.contains("INFORMATIONS CONTRAT")) {
                iC = i;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4,})").matcher(s);
                if (m.find()) contrat = m.group(1);
            } else if (iC >= 0 && iE < 0 && n.startsWith("ETAT")) {
                iE = i;
            } else if (iC >= 0 && n.contains("INFORMATIONS EQUIPEMENT")) {
                iEq = i;
                break;
            }
        }
        if (iE >= 0) {
            java.util.ArrayList<String> L = new java.util.ArrayList<>();
            for (int i = iE + 1; i < iEq; i++) {
                String s = t.get(i).trim();
                if (!s.isEmpty()) L.add(s);
            }
            int slash = -1;
            for (int i = 0; i < L.size(); i++) if (L.get(i).equals("/")) {
                slash = i;
                break;
            }
            StringBuilder nb = new StringBuilder(), ab = new StringBuilder();
            for (int i = 0; i < L.size(); i++) {
                String s = L.get(i);
                if (s.equals("/")) continue;
                String digits = s.replaceAll("[^0-9]", "");
                if (s.matches("(?:\\+?212|0)[\\s.-]?[5-7][\\d\\s.-]{7,}") && digits.length() >= 9) {
                    phone = s;
                    continue;
                }
                boolean last = i == L.size() - 1;
                if (last && s.length() <= 3) continue;   // code type ("EA", "EP"...)
                if (slash >= 0 ? i < slash : i == 0) {
                    if (nb.length() > 0) nb.append(' ');
                    nb.append(s);
                } else {
                    if (ab.length() > 0) ab.append(" - ");
                    ab.append(s);
                }
            }
            name = nb.toString().trim();
            addr = ab.toString().trim();
        }
        StringBuilder det = new StringBuilder();
        String[][] labs = {{"REPERAGE", "Reperage"}, {"ORDRE", "Ordre"}, {"ACCESSIBILITE", "Acces"},
                {"DIAMETRE COMPTEUR", "Diametre"}};
        for (int i = iEq; i + 1 < t.size(); i++) {
            String n = Meters.norm(t.get(i));
            for (String[] lb : labs) {
                if (n.equals(lb[0])) {
                    String v = t.get(i + 1).trim();
                    if (!v.isEmpty() && v.length() < 60) det.append(det.length() > 0 ? ", " : "").append(lb[1]).append(' ').append(v);
                }
            }
        }
        if (!phone.isEmpty()) det.insert(0, "Tel " + phone + (det.length() > 0 ? ", " : ""));
        String[] old = Meters.SEEN.get(id);
        String oldIdx = old != null && old.length > 3 ? old[3] : "";
        String[] inf = new String[]{name.isEmpty() && old != null ? old[0] : name,
                addr.isEmpty() && old != null ? old[1] : addr, contrat, oldIdx};
        Meters.SEEN.put(id, inf);
        if (det.length() > 0) Meters.DETAIL.put(id, det.toString());
        Meters.Row row = Meters.find(id);
        if (row != null) {
            Meters.fillGaps(row, inf);
            if (det.length() > 0 && !row.note.contains(det.toString())) row.note += (row.note.isEmpty() ? "" : " | ") + det;
            saveTable(this);
        }
        log("INFO CONTRAT: contrat=" + contrat + " nom=" + name + " adresse=" + addr
                + (det.length() > 0 ? " | " + det : ""));
    }

    private static final String[] L_NAME = {"NOM", "CLIENT", "NOM CLIENT", "NOM DU CLIENT", "TITULAIRE"};
    private static final String[] L_ADDR = {"ADRESSE", "ADR", "RUE"};
    private static final String[] L_CONTRAT = {"CONTRAT", "N CONTRAT", "NUM CONTRAT", "N CLIENT",
            "POLICE", "ABONNEMENT", "N ABONNEMENT"};
    private static final String[] L_OLD = {"ANCIEN INDEX", "INDEX PRECEDENT", "DERNIER INDEX",
            "ANCIEN", "INDEX ANTERIEUR"};

    private static boolean inList(String[] a, String x) {
        for (String s : a) if (s.equals(x)) return true;
        return false;
    }

    private static boolean isLabel(String k) {
        return inList(L_NAME, k) || inList(L_ADDR, k) || inList(L_CONTRAT, k) || inList(L_OLD, k)
                || k.equals("ANNOTATION") || k.equals("CODE RELEVE") || k.equals("LOCALISATION")
                || k.equals("INDEX") || k.equals("NOUVEL INDEX") || k.equals("COMPTEUR")
                || k.equals("GPS") || k.equals("ADRESSE");
    }

    /** Valeur affichee juste apres un des libelles (ex: NOM, ADRESSE), parmi les 2 textes suivants. */
    private String valueAfter(java.util.ArrayList<String> t, String[] labels) {
        for (int i = 0; i + 1 < t.size(); i++) {
            if (!inList(labels, Meters.norm(t.get(i)))) continue;
            for (int j = i + 1; j < t.size() && j <= i + 2; j++) {
                String v = t.get(j).trim();
                String k = Meters.norm(v);
                if (k.isEmpty() || isLabel(k)) continue;
                return v;
            }
        }
        return "";
    }

    /** {nom, adresse, contrat, ancien index} lus sur l'ecran du compteur (vide si introuvable). */
    private String[] scrapeInfo(AccessibilityNodeInfo root) {
        java.util.ArrayList<String> t = new java.util.ArrayList<>();
        collectTexts(root, t, 0);
        String old = Meters.cleanNumber(valueAfter(t, L_OLD));
        return new String[]{valueAfter(t, L_NAME), valueAfter(t, L_ADDR), valueAfter(t, L_CONTRAT),
                old.matches("\\d{1,9}") ? old : ""};
    }

    private final Runnable manualCheck = new Runnable() {
        @Override
        public void run() {
            manualCheckPending = false;
            try {
                if (!photoProof || photoPhase != 0 || busy) return;
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return;
                String pkg = String.valueOf(root.getPackageName());
                if (APP.equals(pkg) || !pkg.toLowerCase().contains("camera")) return;
                AccessibilityNodeInfo cf = findConfirm(root, 0);
                if (cf == null) {
                    manualSnapped = false; // reprise de la photo: on pourra recopier
                    return;
                }
                if (manualSnapped) return;
                manualSnapped = true;
                ensureLoaded(ScanService.this);
                snapProofFor(Meters.find(lastMeterId), lastMeterId);
            } catch (Throwable t) {
                log("PHOTO: copie manuelle echouee (" + t.getMessage() + ")");
            }
        }
    };

    @Override
    public void onInterrupt() {
    }

    private void dump(AccessibilityNodeInfo n, int depth, StringBuilder sb) {
        if (n == null || depth > 25 || sb.length() > 6000) return;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String id = n.getViewIdResourceName();
        boolean shown = t != null && t.length() > 0;
        if (shown || d != null || id != null || n.isEditable()) {
            sb.append(depth).append(" ").append(n.getClassName());
            if (shown) sb.append(" text=[").append(t).append("]");
            if (d != null) sb.append(" desc=[").append(d).append("]");
            if (id != null) sb.append(" id=").append(id);
            if (n.isClickable()) sb.append(" CLICK");
            if (n.isEditable()) sb.append(" EDIT");
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            sb.append(" ").append(r.toShortString()).append("\n");
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            dump(n.getChild(i), depth + 1, sb);
        }
    }
                    }
