package com.smartkeyboard.releve;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.util.List;

public class MainActivity extends Activity {

    private static final String VERSION = "Version 178 (A la main: clavier ferme, message plus rapide)";
    private static final int REQ_IMPORT = 11;
    private TextView out;
    private TextView summary;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1500);
        }
    };

    // ---------- interface ----------
    private static final int BLUE = 0xFF1F5FD0, GREEN = 0xFF17803F, RED = 0xFFC62828, AMBER = 0xFFC77000,
            INK = 0xFF0B0C0E, GRAY = 0xFF5B6573, PALE = 0xFFEAF0FF, CHIP = 0xFFEEF0F3, PAGE = 0xFFF4F6FB;
    private static final int REQ_LOGDIR = 12;

    private TextView chipService, chipMode, chipRows, heroNum, svcTitle, pctPill, tLus, tAlire, tAnom;
    private LinearLayout svcCard;
    private android.widget.ProgressBar heroBar;
    private TextView accVal, kbVal, tabVal, autoLine, logSub, logVal;
    private TextView modeVal, photoVal, jumpVal, dropVal, ceilVal, numVal, gpsVal;
    private LinearLayout advBox;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private android.graphics.drawable.GradientDrawable shape(int color, int radiusDp) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private TextView chip(String s) {
        TextView t = tv(s, 12, 0xFFFFFFFF, false);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        t.setBackground(shape(0x33FFFFFF, 20));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = dp(8);
        t.setLayoutParams(p);
        return t;
    }

    private TextView valueChip(String s, Runnable r) {
        TextView t = tv(s, 14, INK, true);
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        t.setBackground(shape(CHIP, 10));
        if (r != null) t.setOnClickListener(v -> r.run());
        return t;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(10));
        android.graphics.drawable.GradientDrawable cg = shape(0xFFFFFFFF, 22);
        cg.setStroke(dp(1), 0xFFE6EAF2);
        c.setBackground(cg);
        TextView h = tv(title.toUpperCase(), 12, GRAY, true);
        h.setLetterSpacing(0.08f);
        h.setPadding(0, 0, 0, dp(6));
        c.addView(h);
        return c;
    }

    private LinearLayout row(String icon, String title, TextView sub, View right, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        android.widget.FrameLayout ic = new android.widget.FrameLayout(this);
        ic.setBackground(shape(PALE, 14));
        ic.addView(new IconView(this, iconFor(icon), BLUE),
                new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER));
        row.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(12), 0, dp(8), 0);
        mid.addView(tv(title, 15, INK, true));
        if (sub != null) mid.addView(sub);
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        if (right != null) row.addView(right);
        if (r != null) {
            android.util.TypedValue ta = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ta, true);
            row.setBackgroundResource(ta.resourceId);
            row.setOnClickListener(v -> r.run());
        }
        return row;
    }

    private static int iconFor(String e) {
        switch (e) {
            case "\u267F": return IconView.GEAR;
            case "\u2328": return IconView.KB;
            case "\uD83D\uDCCB": return IconView.TABLE;
            case "\u26A1": return IconView.BOLT;
            case "\uD83D\uDCC2": return IconView.FOLDER;
            case "\u2197": return IconView.UP;
            case "\u2198": return IconView.DN;
            case "\uD83D\uDCF7": return IconView.CAMERA;
            default: return IconView.GEAR;
        }
    }

    /** Bouton d'action rapide: icone lineaire dans une pastille (la premiere est pleine couleur). */
    private View tile(int icon, String label, boolean primary, Runnable r) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(4), dp(14), dp(4), dp(12));
        android.graphics.drawable.GradientDrawable tg = shape(0xFFFFFFFF, 20);
        tg.setStroke(dp(1), 0xFFE6EAF2);
        t.setBackground(tg);
        android.widget.FrameLayout chip = new android.widget.FrameLayout(this);
        android.graphics.drawable.GradientDrawable cg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                primary ? new int[]{0xFF2563EB, 0xFF7C3AED} : new int[]{PALE, PALE});
        cg.setCornerRadius(dp(15));
        chip.setBackground(cg);
        chip.addView(new IconView(this, icon, primary ? 0xFFFFFFFF : BLUE),
                new android.widget.FrameLayout.LayoutParams(dp(26), dp(26), android.view.Gravity.CENTER));
        t.addView(chip, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView l = tv(label, 12, INK, true);
        l.setGravity(android.view.Gravity.CENTER);
        l.setPadding(0, dp(8), 0, 0);
        t.addView(l, new LinearLayout.LayoutParams(-2, -2));
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private TextView outlineBtn(String label, int fg, int stroke, Runnable r) {
        TextView t = tv(label, 14, fg, true);
        t.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = shape(0xFFFFFFFF, 16);
        g.setStroke(dp(2), stroke);
        t.setBackground(g);
        t.setOnClickListener(v -> r.run());
        return t;
    }

    private TextView subText(String s) {
        return tv(s, 12, GRAY, false);
    }

    private TextView pill(String label, int bg, int fg, Runnable r) {
        TextView t = tv(label, 15, fg, true);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(dp(14), dp(14), dp(14), dp(14));
        t.setBackground(shape(bg, 14));
        t.setOnClickListener(v -> r.run());
        t.setLayoutParams(lp(-1, -2, 8));
        return t;
    }

    private TextView resumeTxt;

    private String lastEnteredKey() {
        try {
            return getSharedPreferences("cfg", MODE_PRIVATE).getString("lastEnteredKey", "");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String shortName(Meters.Row r) {
        String n = r.client == null ? "" : r.client.trim();
        return (n.isEmpty() ? "" : n + " ") + "(" + r.key + ")";
    }

    private int[] remainingCounts() {
        return RemainingRule.counts(Meters.ROWS, Meters.CLOSED, CycleArchive.currentCycle(this));
    }

    /** Texte de la carte "O\u00F9 j'en suis": restants, dernier compteur saisi, prochain \u00E0 faire. */
    private void updateResume() {
        if (resumeTxt == null) return;
        try {
            int[] c = remainingCounts();
            String k = lastEnteredKey();
            Meters.Row last = k.isEmpty() ? null : Meters.find(k);
            Meters.Row nxt = ResumePoint.next(Meters.ROWS, last);
            StringBuilder sb = new StringBuilder();
            sb.append("Reste ").append(c[1]).append(" sur ").append(c[0]).append(" compteurs");
            if (c[2] > 0) sb.append(" (dont ").append(c[2]).append(" trop t\u00F4t)");
            if (last != null) {
                sb.append("\nDernier saisi: ").append(shortName(last));
                String t = last.readAt == null ? "" : last.readAt;
                if (t.length() >= 16 && t.charAt(2) == '/') sb.append(" \u00E0 ").append(t, 11, 16);
            }
            sb.append(nxt != null ? "\nProchain: " + shortName(nxt)
                    : c[1] > 0 ? "\nPlus rien \u00E0 saisir en automatique: voir les restants" : "\nTout est trait\u00E9");
            resumeTxt.setText(sb.toString());
        } catch (Throwable t) {
            resumeTxt.setText("");
        }
    }

    /** Bouton "Continuer au prochain": confirmation, ouvre l'application d'origine sur le prochain compteur. */
    private void askContinue() {
        final Meters.Row nxt = ResumePoint.next(Meters.ROWS,
                lastEnteredKey().isEmpty() ? null : Meters.find(lastEnteredKey()));
        if (nxt == null) {
            Toast.makeText(this, "Rien \u00E0 reprendre: tous les compteurs sont trait\u00E9s", Toast.LENGTH_SHORT).show();
            return;
        }
        int[] c = remainingCounts();
        new AlertDialog.Builder(this)
                .setTitle("Continuer au prochain compteur ?")
                .setMessage("Il reste " + c[1] + " compteurs. Premier: " + shortName(nxt)
                        + ". L'application d'origine s'ouvre sur ce compteur.")
                .setPositiveButton("Aller et automatiser", (d, w) -> runContinue(true))
                .setNeutralButton("Aller seulement", (d, w) -> runContinue(false))
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void runContinue(final boolean auto) {
        needService(() -> {
            try {
                Intent li = getPackageManager().getLaunchIntentForPackage("com.somei.smartmobility.srmrsk");
                if (li == null) {
                    Toast.makeText(this, "Application d'origine introuvable", Toast.LENGTH_LONG).show();
                    return;
                }
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(li);
            } catch (Throwable t) {
                Toast.makeText(this, "Impossible d'ouvrir l'application d'origine", Toast.LENGTH_LONG).show();
                return;
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                ScanService sv = ScanService.instance;
                if (sv == null) return;
                String msg = sv.continueFromHere(auto);
                if (!msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }, 1800);
        });
    }

    /** Bouton "Archiver et commencer un nouveau relev\u00E9": confirmation puis archivage du cycle en cours. */
    private void askArchiveCycle() {
        if (Meters.ROWS.isEmpty()) {
            Toast.makeText(this, "Le tableau est vide: rien \u00E0 archiver.", Toast.LENGTH_SHORT).show();
            return;
        }
        String cur = CycleArchive.currentCycle(this), nxt = CycleArchive.next(cur);
        new AlertDialog.Builder(this)
                .setTitle("Archiver le relev\u00E9 " + cur + " ?")
                .setMessage(Meters.ROWS.size() + " compteurs (index, anomalies, notes et noms des photos) sont archiv\u00E9s. "
                        + "Une copie compl\u00E8te du t\u00E9l\u00E9phone est faite avant. "
                        + "Le tableau repart vide pour le cycle " + nxt + ". Les photos ne sont pas touch\u00E9es.")
                .setPositiveButton("Archiver", (d, w) -> runArchiveCycle())
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void runArchiveCycle() {
        Toast.makeText(this, "Archivage en cours\u2026", Toast.LENGTH_SHORT).show();
        final Context app = getApplicationContext();
        new Thread(() -> {
            final String err = CycleArchive.archive(app);
            runOnUiThread(() -> {
                Toast.makeText(this, err == null ? "Relev\u00E9 archiv\u00E9. Nouveau cycle commenc\u00E9." : err,
                        Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    private void needService(Runnable r) {
        if (ScanService.instance == null) {
            Toast.makeText(this, "Service inactif: activez l'accessibilite", Toast.LENGTH_SHORT).show();
            return;
        }
        r.run();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScanService.ensureLoaded(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAGE);
        pg = new LinearLayout[5];
        for (int i = 0; i < pg.length; i++) {
            pg[i] = new LinearLayout(this);
            pg[i].setOrientation(LinearLayout.VERTICAL);
            pg[i].setPadding(0, 0, 0, dp(24));
        }

        // carte "service" (verte si actif, orange sinon)
        svcCard = new LinearLayout(this);
        svcCard.setOrientation(LinearLayout.VERTICAL);
        svcCard.setPadding(dp(18), dp(16), dp(18), dp(14));
        LinearLayout svcRow = new LinearLayout(this);
        svcRow.setOrientation(LinearLayout.HORIZONTAL);
        svcRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.FrameLayout ok = new android.widget.FrameLayout(this);
        ok.setBackground(shape(0xFFFFFFFF, 26));
        ok.addView(new IconView(this, IconView.CHECK, 0xFF12803F),
                new android.widget.FrameLayout.LayoutParams(dp(26), dp(26), android.view.Gravity.CENTER));
        svcRow.addView(ok, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout svcTxt = new LinearLayout(this);
        svcTxt.setOrientation(LinearLayout.VERTICAL);
        svcTxt.setPadding(dp(14), 0, 0, 0);
        svcTitle = tv("Service actif", 20, 0xFFFFFFFF, true);
        svcTxt.addView(svcTitle);
        TextView vers = tv(VERSION, 12, 0xDDFFFFFF, false);
        svcTxt.addView(vers);
        svcRow.addView(svcTxt, new LinearLayout.LayoutParams(0, -2, 1f));
        svcCard.addView(svcRow);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(12), 0, 0);
        chipService = chip("");
        chipMode = chip("");
        chipRows = chip("");
        chips.addView(chipService);
        chips.addView(chipMode);
        chips.addView(chipRows);
        svcCard.addView(chips);
        LinearLayout.LayoutParams topLp = lp(-1, -2, 0);
        topLp.setMargins(dp(14), dp(16), dp(14), 0);
        pg[0].addView(svcCard, topLp);

        // progression du jour
        LinearLayout prog = new LinearLayout(this);
        prog.setOrientation(LinearLayout.VERTICAL);
        prog.setPadding(dp(18), dp(16), dp(18), dp(18));
        android.graphics.drawable.GradientDrawable pgBg = shape(0xFFFFFFFF, 22);
        pgBg.setStroke(dp(1), 0xFFE3E8F2);
        prog.setBackground(pgBg);
        LinearLayout pr = new LinearLayout(this);
        pr.setOrientation(LinearLayout.HORIZONTAL);
        pr.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView pl = tv("Progression du jour", 14, 0xFF5B6784, true);
        pr.addView(pl, new LinearLayout.LayoutParams(0, -2, 1f));
        pctPill = tv("0 %", 13, 0xFF1E4FD8, true);
        pctPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pctPill.setBackground(shape(0xFFE6EDFF, 12));
        pr.addView(pctPill);
        prog.addView(pr);
        heroNum = tv("", 30, 0xFF0B1B3F, true);
        heroNum.setPadding(0, dp(8), 0, dp(8));
        prog.addView(heroNum);
        heroBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        heroBar.setMax(1000);
        heroBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF2457E6));
        heroBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE6EBF5));
        prog.addView(heroBar, new LinearLayout.LayoutParams(-1, dp(8)));
        pg[0].addView(prog, lp(-1, -2, 14));
        ((LinearLayout.LayoutParams) prog.getLayoutParams()).setMargins(dp(14), dp(14), dp(14), 0);

        // trois pastilles d'etat
        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        tLus = tv("0", 26, 0xFF0F2F8A, true);
        tAlire = tv("0", 26, 0xFF6B3D00, true);
        tAnom = tv("0", 26, 0xFF7A1510, true);
        String[] tn = {"Lus", "\u00C0 lire", "Anomalies"};
        int[] tbg = {0xFFE6EDFF, 0xFFFFF1D6, 0xFFFDE3E3};
        int[] tfg = {0xFF1E4FD8, 0xFFA15C00, 0xFFB3261E};
        TextView[] tvv = {tLus, tAlire, tAnom};
        for (int i = 0; i < 3; i++) {
            LinearLayout t = new LinearLayout(this);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPadding(dp(14), dp(12), dp(10), dp(12));
            t.setBackground(shape(tbg[i], 18));
            t.addView(tv(tn[i], 12, tfg[i], true));
            tvv[i].setPadding(0, dp(4), 0, 0);
            t.addView(tvv[i]);
            LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) q.leftMargin = dp(10);
            tiles.addView(t, q);
        }
        LinearLayout.LayoutParams tlp = lp(-1, -2, 0);
        tlp.setMargins(dp(14), dp(14), dp(14), 0);
        pg[0].addView(tiles, tlp);

        // ou j'en suis: restants, dernier saisi, prochain, et bouton pour continuer
        LinearLayout where = new LinearLayout(this);
        where.setOrientation(LinearLayout.VERTICAL);
        where.setPadding(dp(16), dp(14), dp(16), dp(14));
        android.graphics.drawable.GradientDrawable whBg = shape(0xFFFFFFFF, 22);
        whBg.setStroke(dp(1), 0xFFE3E8F2);
        where.setBackground(whBg);
        where.addView(tv("O\u00F9 j'en suis", 14, 0xFF5B6784, true));
        resumeTxt = tv("", 14, 0xFF0B1B3F, false);
        resumeTxt.setPadding(0, dp(8), 0, dp(10));
        where.addView(resumeTxt);
        LinearLayout whRow = new LinearLayout(this);
        whRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView whGo = outlineBtn("Continuer au prochain", 0xFF1E4FD8, 0xFFC9D4EE, this::askContinue);
        TextView whList = outlineBtn("Voir les restants", 0xFF12286B, 0xFFC9D4EE, () -> {
            Intent ti = new Intent(this, TableActivity.class);
            ti.putExtra("filter", 11);   // F_REST: tout ce qui n'est pas termine
            startActivity(ti);
        });
        whRow.addView(whGo, new LinearLayout.LayoutParams(0, dp(52), 1f));
        LinearLayout.LayoutParams whl = new LinearLayout.LayoutParams(0, dp(52), 1f);
        whl.leftMargin = dp(10);
        whRow.addView(whList, whl);
        where.addView(whRow);
        LinearLayout.LayoutParams whLp = lp(-1, -2, 0);
        whLp.setMargins(dp(14), dp(14), dp(14), 0);
        pg[0].addView(where, whLp);

        // actions
        TextView go = tv("\u25B6  Reprendre la lecture", 16, 0xFFFFFFFF, true);
        go.setGravity(android.view.Gravity.CENTER);
        go.setBackground(shape(0xFF2457E6, 18));
        go.setOnClickListener(v -> needService(() -> {
            ScanService.instance.startAuto();
            refresh();
        }));
        LinearLayout.LayoutParams glp = lp(-1, dp(56), 0);
        glp.setMargins(dp(14), dp(14), dp(14), 0);
        pg[0].addView(go, glp);

        LinearLayout two = new LinearLayout(this);
        two.setOrientation(LinearLayout.HORIZONTAL);
        TextView search = outlineBtn("Rechercher", 0xFF12286B, 0xFFC9D4EE,
                () -> startActivity(new Intent(this, TableActivity.class)));
        TextView imp = outlineBtn("Importer", 0xFF12803F, 0xFFBFE3CD, this::pickFile);
        two.addView(search, new LinearLayout.LayoutParams(0, dp(52), 1f));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        ilp.leftMargin = dp(10);
        two.addView(imp, ilp);
        LinearLayout.LayoutParams twoLp = lp(-1, -2, 0);
        twoLp.setMargins(dp(14), dp(10), dp(14), 0);
        pg[0].addView(two, twoLp);

        // demarrage
        LinearLayout c1 = card("D\u00E9marrage");
        accVal = tv("", 13, GREEN, true);
        kbVal = tv("", 13, GREEN, true);
        tabVal = tv("", 13, GREEN, true);
        c1.addView(row("\u267F", "Service d'accessibilit\u00E9", subText("N\u00E9cessaire pour lire l'\u00E9cran"), accVal,
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        c1.addView(row("\u2328", "Clavier", subText("Choisir \u00AB Relev\u00E9 Clavier \u00BB"), kbVal,
                () -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
        final TextView sqVal = tv(PhotoIngest.squareOn(this) ? "Oui" : "Non", 13,
                PhotoIngest.squareOn(this) ? GREEN : GRAY, true);
        c1.addView(row("\u25A3", "Photos en carr\u00E9 (1:1)",
                subText("Recadre au centre les photos venues de Smart RV2"), sqVal, () -> {
                    boolean on = !PhotoIngest.squareOn(this);
                    PhotoIngest.setSquare(this, on);
                    sqVal.setText(on ? "Oui" : "Non");
                    sqVal.setTextColor(on ? GREEN : GRAY);
                }));
        c1.addView(row("\uD83D\uDCE5", "Photos de Smart RV2",
                subText("Importer le ZIP export\u00E9 par Smart RV2 (dossier Photos)"), null, () ->
                        startActivity(new Intent(this, PhotoImportActivity.class))));
        c1.addView(row("\uD83D\uDDBC", "Galerie photos",
                subText("Parcourir, chercher (compteur / contrat), s\u00E9lectionner et envoyer"), null, () ->
                        startActivity(new Intent(this, PhotoGalleryActivity.class))));
        c1.addView(row("\uD83D\uDCCB", "Tableau", subText("Excel / CSV de la tourn\u00E9e"), tabVal, this::pickFile));
        c1.addView(pill("Importer un nouveau tableau", PALE, BLUE, this::pickFile));
        c1.addView(pill("Voir le tableau", PALE, BLUE, () ->
                startActivity(new Intent(this, TableActivity.class))));
        c1.addView(pill("Archiver et commencer un nouveau relev\u00E9", PALE, BLUE, this::askArchiveCycle));
        pg[4].addView(c1, lp(-1, -2, 12));
        setSide(c1);

        // automatisation
        LinearLayout c2 = card("Automatisation");
        modeVal = valueChip("", () -> needService(() -> {
            ScanService.live = !ScanService.live;
            refresh();
        }));
        c2.addView(row("\u26A1", "Mode", subText("Simulation = aucun envoi r\u00E9el"), modeVal, null));
        autoLine = subText("");
        autoLine.setPadding(0, dp(4), 0, dp(2));
        c2.addView(autoLine);
        c2.addView(pill("D\u00E9marrer l'automatisation", GREEN, 0xFFFFFFFF, () -> needService(() -> {
            ScanService.instance.startAuto();
            refresh();
        })));
        c2.addView(pill("Arr\u00EAter", 0xFFFBE4E4, RED, () -> {
            if (ScanService.instance != null) {
                ScanService.instance.stopAll();
                ScanService.instance.autoStop("AUTO arrete (bouton)");
            }
            refresh();
        }));
        pg[1].addView(c2, lp(-1, -2, 12));
        setSide(c2);

        // lectures de l'application
        LinearLayout c3 = card("Lectures de l'application");
        logSub = subText("");
        logVal = tv("", 13, GREEN, true);
        c3.addView(row("\uD83D\uDCC2", "Dossier du journal", logSub, logVal, this::pickLogDir));
        c3.addView(pill("Lire le journal maintenant", BLUE, 0xFFFFFFFF, () -> LogAuto.run(this, true)));
        c3.addView(pill("Choisir le dossier logs", PALE, BLUE, this::pickLogDir));
        c3.addView(pill("Choisir des fichiers .txt / exporter", PALE, BLUE, () ->
                startActivity(new Intent(this, TableActivity.class))));
        pg[2].addView(c3, lp(-1, -2, 12));
        setSide(c3);

        // reglages
        LinearLayout c4 = card("R\u00E9glages");
        jumpVal = valueChip("", () -> askLimit(true));
        dropVal = valueChip("", () -> askLimit(false));
        photoVal = valueChip("", () -> {
            ScanService.photoMode = (ScanService.photoMode + 1) % 3;
            ScanService.saveCfg(this);
            refresh();
        });
        c4.addView(row("\u2728", "Alertes intelligentes", subText("Seuil propre \u00E0 chaque compteur, d'apr\u00E8s son historique"),
                tv("\u203A", 22, GRAY, false), this::askSmart));
        c4.addView(row("\u2197", "Seuil fixe (facultatif)", subText("auto = seuil propre \u00E0 chaque compteur"), jumpVal, () -> askLimit(true)));
        ceilVal = valueChip("", this::askCeiling);
        c4.addView(row("\u26D4", "Plafond d'arr\u00EAt", subText("Au-del\u00E0 l'automatisation s'arr\u00EAte; en dessous, tout est envoy\u00E9 et signal\u00E9 dans le tableau"), ceilVal, this::askCeiling));
        gpsVal = valueChip("", this::toggleGps);
        c4.addView(row("\u25CE", "GPS automatique", subText("Point pris dans le journal GPS de l'application d'origine, \u00E0 l'heure de la cl\u00F4ture (jamais en automatisation group\u00E9e). Un point correct est conserv\u00E9, corrig\u00E9 s'il est faux"), gpsVal, this::toggleGps));
        numVal = valueChip("", () -> {
            FloatCards.setNumOn(this, !FloatCards.numOn(this));
            refresh();
        });
        c4.addView(row("#", "Num\u00E9ro de compteur flottant", subText("Fen\u00EAtre d\u00E9pla\u00E7able, comme Ancien/Nouveau (fen\u00EAtres \u00E0 activer dans le clavier)"), numVal, () -> {
            FloatCards.setNumOn(this, !FloatCards.numOn(this));
            refresh();
        }));
        c4.addView(row("\u2198", "Baisse maximale", subText("Au-del\u00E0: \u00E0 valider \u00E0 la main"), dropVal, () -> askLimit(false)));
        c4.addView(row("\uD83D\uDCF7", "Si photo demand\u00E9e", subText("Toucher pour changer"), photoVal, () -> {
            ScanService.photoMode = (ScanService.photoMode + 1) % 3;
            ScanService.saveCfg(this);
            refresh();
        }));
        pg[3].addView(c4, lp(-1, -2, 12));
        setSide(c4);

        // avance
        LinearLayout c5 = card("Avanc\u00E9");
        advBox = new LinearLayout(this);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setVisibility(View.GONE);
        TextView advArrow = tv("\u203A", 22, GRAY, false);
        c5.addView(row("\u2699", "Journal technique",
                subText("Copier \u00B7 Vider \u00B7 Remettre les statuts \u00E0 z\u00E9ro"), advArrow, () -> {
                    boolean open = advBox.getVisibility() != View.VISIBLE;
                    advBox.setVisibility(open ? View.VISIBLE : View.GONE);
                    advArrow.setText(open ? "\u25BE" : "\u203A");
                }));
        advBox.addView(pill("Remettre les statuts \u00E0 z\u00E9ro", PALE, BLUE, () -> {
            Meters.resetStatuses();
            ScanService.saveTable(this);
            refresh();
        }));
        advBox.addView(pill("Copier le journal", PALE, BLUE, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("scan", out.getText()));
            Toast.makeText(this, "Journal copi\u00E9", Toast.LENGTH_SHORT).show();
        }));
        advBox.addView(pill("Vider le journal", 0xFFFBE4E4, RED, () -> {
            synchronized (ScanService.DUMPS) {
                ScanService.DUMPS.clear();
            }
            refresh();
        }));
        summary = new TextView(this);
        summary.setTextSize(13);
        summary.setPadding(0, dp(12), 0, dp(6));
        advBox.addView(summary);
        out = new TextView(this);
        out.setTextSize(11);
        out.setTextIsSelectable(true);
        advBox.addView(out);
        c5.addView(advBox);
        pg[4].addView(c5, lp(-1, -2, 12));
        setSide(c5);

        buildShell(root);
        if (getIntent() != null && getIntent().getBooleanExtra("pickTable", false)) {
            root.post(this::pickFile);
        }
    }

    // ---------- navigation: barre du haut, poignee, menu lateral, menu a trois points ----------
    private LinearLayout[] pg;
    private ScrollView contentScroll;
    private TextView barTitle;
    private android.widget.FrameLayout shell;
    private View scrim, drawer;
    private boolean drawerOpen;
    private int section;
    private final String[] SECTION_NAMES = {"Accueil", "Lecture", "Historique et rapports", "Automatisation", "Param\u00E8tres"};

    private void buildShell(LinearLayout unused) {
        shell = new android.widget.FrameLayout(this);
        shell.setBackgroundColor(PAGE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // barre fine
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF12286B);
        bar.setPadding(dp(6), dp(30), dp(6), dp(6));
        View burger = barBtn(IconView.GRID, v -> setDrawer(true));
        barTitle = tv("Smart Keyboard", 18, 0xFFFFFFFF, true);
        barTitle.setPadding(dp(8), 0, 0, 0);
        View more = barBtn(IconView.MORE, v -> showMore(v));
        bar.addView(burger, new LinearLayout.LayoutParams(dp(44), dp(44)));
        bar.addView(barTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));
        col.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        contentScroll = new ScrollView(this);
        contentScroll.setBackgroundColor(PAGE);
        col.addView(contentScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        col.addView(buildNav(), new LinearLayout.LayoutParams(-1, dp(68)));
        shell.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));

        // poignee tres discrete sur le bord gauche
        android.widget.FrameLayout handle = new android.widget.FrameLayout(this);
        View pill = new View(this);
        pill.setBackground(shape(0x881E3A8A, 3));
        handle.addView(pill, new android.widget.FrameLayout.LayoutParams(dp(4), dp(56), android.view.Gravity.CENTER_VERTICAL));
        handle.setOnClickListener(v -> setDrawer(true));
        android.widget.FrameLayout.LayoutParams hp = new android.widget.FrameLayout.LayoutParams(dp(22), dp(120),
                android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        shell.addView(handle, hp);

        // voile + menu lateral
        scrim = new View(this);
        scrim.setBackgroundColor(0x66000000);
        scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(v -> setDrawer(false));
        shell.addView(scrim, new android.widget.FrameLayout.LayoutParams(-1, -1));
        drawer = buildDrawer();
        drawer.setVisibility(View.GONE);
        shell.addView(drawer, new android.widget.FrameLayout.LayoutParams(dp(290), -1, android.view.Gravity.START));
        setContentView(shell);
        showSection(0);
    }

    private TextView[] navLbl = new TextView[4];
    private IconView[] navIc = new IconView[4];

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFFFFFFFF);
        View line = null;
        String[] names = {"Accueil", "Lecture", "Tableau", "Historique"};
        int[] icons = {IconView.HOME, IconView.KB, IconView.TABLE, IconView.CHART};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout it = new LinearLayout(this);
            it.setOrientation(LinearLayout.VERTICAL);
            it.setGravity(android.view.Gravity.CENTER);
            navIc[i] = new IconView(this, icons[i], 0xFF5B6784);
            it.addView(navIc[i], new LinearLayout.LayoutParams(dp(24), dp(24)));
            navLbl[i] = tv(names[i], 11, 0xFF5B6784, true);
            navLbl[i].setPadding(0, dp(3), 0, 0);
            it.addView(navLbl[i]);
            it.setOnClickListener(v -> {
                if (k == 0) showSection(0);
                else if (k == 1) showSection(1);
                else if (k == 2) startActivity(new Intent(this, TableActivity.class));
                else showSection(2);
            });
            nav.addView(it, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        return nav;
    }

    private void paintNav() {
        int act = section == 0 ? 0 : section == 1 ? 1 : section == 2 ? 3 : -1;
        for (int i = 0; i < 4; i++) {
            int c = i == act ? 0xFF2457E6 : 0xFF5B6784;
            navLbl[i].setTextColor(c);
            navIc[i].setColor(c);
        }
    }

    private View barBtn(int icon, View.OnClickListener l) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        f.addView(new IconView(this, icon, 0xFFFFFFFF),
                new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER));
        f.setOnClickListener(l);
        return f;
    }

    private View buildDrawer() {
        LinearLayout d = new LinearLayout(this);
        d.setOrientation(LinearLayout.VERTICAL);
        d.setBackgroundColor(0xFFFFFFFF);
        d.setClickable(true);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(0xFF1E3A8A);
        head.setPadding(dp(20), dp(40), dp(20), dp(18));
        head.addView(tv("Smart Keyboard", 22, 0xFFFFFFFF, true));
        head.addView(tv("Lecture intelligente des compteurs", 13, 0xCCFFFFFF, false));
        d.addView(head, new LinearLayout.LayoutParams(-1, -2));
        ScrollView sc = new ScrollView(this);
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(dp(8), dp(8), dp(8), dp(8));
        items.addView(drawerItem(IconView.HOME, "Accueil", () -> showSection(0)));
        items.addView(drawerItem(IconView.KB, "Lecture des compteurs", () -> showSection(1)));
        items.addView(drawerItem(IconView.LIST, "Recherche", () -> startActivity(new Intent(this, TableActivity.class))));
        items.addView(drawerItem(IconView.TABLE, "Tableau des compteurs", () -> startActivity(new Intent(this, TableActivity.class))));
        items.addView(drawerItem(IconView.DOWN, "Importer / Exporter", this::importExportMenu));
        items.addView(drawerItem(IconView.CHART, "Historique et rapports", () -> showSection(2)));
        items.addView(drawerItem(IconView.BOLT, "Automatisation", () -> showSection(3)));
        items.addView(drawerItem(IconView.GEAR, "Param\u00E8tres", () -> showSection(4)));
        items.addView(drawerItem(IconView.FILE, "Aide / version", () -> new AlertDialog.Builder(this)
                .setTitle("Smart Keyboard").setMessage(VERSION + "\nClavier de relev\u00E9 + lecture automatique.\n"
                        + "Menu: touchez la petite barre au bord gauche ou l'ic\u00F4ne en haut.")
                .setPositiveButton("OK", null).show()));
        sc.addView(items);
        d.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        return d;
    }

    private View drawerItem(int icon, String label, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(13), dp(14), dp(13));
        row.addView(new IconView(this, icon, BLUE), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = tv(label, 15, INK, false);
        t.setPadding(dp(16), 0, 0, 0);
        row.addView(t);
        android.util.TypedValue ta = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ta, true);
        row.setBackgroundResource(ta.resourceId);
        row.setOnClickListener(v -> {
            setDrawer(false);
            r.run();
        });
        return row;
    }

    private void setDrawer(boolean open) {
        drawerOpen = open;
        drawer.setVisibility(open ? View.VISIBLE : View.GONE);
        scrim.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) {
            drawer.setTranslationX(-dp(290));
            drawer.animate().translationX(0).setDuration(180).start();
        }
    }

    private void showSection(int i) {
        section = i;
        contentScroll.removeAllViews();
        for (LinearLayout p : pg) {
            if (p.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) p.getParent()).removeView(p);
        }
        contentScroll.addView(pg[i]);
        contentScroll.scrollTo(0, 0);
        barTitle.setText(i == 0 ? "Smart Keyboard" : SECTION_NAMES[i]);
        paintNav();
    }

    private void importExportMenu() {
        new AlertDialog.Builder(this).setTitle("Importer / Exporter")
                .setItems(new String[]{"Importer un fichier (Excel / CSV / JSON)", "Exporter (ouvrir le tableau)"}, (dlg, w) -> {
                    if (w == 0) pickFile();
                    else startActivity(new Intent(this, TableActivity.class));
                }).show();
    }

    private void showMore(View anchor) {
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Importer un fichier");
        m.getMenu().add(0, 2, 1, "Voir le tableau");
        m.getMenu().add(0, 3, 2, "Lire le journal maintenant");
        m.getMenu().add(0, 4, 3, "Lancer l'automatisation");
        m.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1: pickFile(); break;
                case 2: startActivity(new Intent(this, TableActivity.class)); break;
                case 3: LogAuto.run(this, true); break;
                case 4: needService(() -> {
                    ScanService.instance.startAuto();
                    refresh();
                }); break;
                default: break;
            }
            return true;
        });
        m.show();
    }

    @Override
    public void onBackPressed() {
        if (drawerOpen) setDrawer(false);
        else if (section != 0) showSection(0);
        else super.onBackPressed();
    }

    /** Marges laterales d'une carte (14 dp). */
    private void setSide(View c) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) c.getLayoutParams();
        p.leftMargin = dp(14);
        p.rightMargin = dp(14);
        c.setLayoutParams(p);
    }

    private void pickLogDir() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_LOGDIR);
    }

    private void askJump() {
        askLimit(true);
    }

    /** up=true: hausse maximale acceptee; false: baisse maximale acceptee. */
    /** Reglages des alertes intelligentes, comme dans SmartRV (valeurs saisies a la main). */
    private void askSmart() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 24, 48, 0);
        final android.widget.CheckBox on = new android.widget.CheckBox(this);
        on.setText("Alertes intelligentes activ\u00E9es");
        on.setChecked(Smart.on);
        box.addView(on);
        final EditText fx = field(box, "Facteur (\u00D7 la consommation habituelle)",
                String.valueOf(Smart.factorX10 / 10.0).replace(".0", ""), true);
        final EditText mn = field(box, "Minimum en m\u00B3 (jamais sous ce seuil)", String.valueOf(Smart.minRise), false);
        final EditText wn = field(box, "Derniers mois pris en compte (2 \u00E0 12)", String.valueOf(Smart.win), false);
        final EditText mh = field(box, "Mois d'historique minimum", String.valueOf(Smart.minHist), false);
        final EditText fixed = field(box, "Seuil fixe en m\u00B3 (0 = aucun)", String.valueOf(ScanService.maxJump), false);
        TextView help = new TextView(this);
        help.setText("Seuil du compteur = max(minimum, facteur \u00D7 m\u00E9diane de ses derniers mois). "
                + "Sans assez d'historique: alerte d\u00E8s le minimum (saisie \u00E0 la main).");
        help.setTextSize(12);
        help.setPadding(0, 16, 0, 0);
        box.addView(help);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Alertes intelligentes")
                .setView(sv)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        Smart.on = on.isChecked();
                        double f = Double.parseDouble(fx.getText().toString().trim().replace(',', '.'));
                        Smart.factorX10 = (int) Math.max(11, Math.min(100, Math.round(f * 10)));
                        Smart.minRise = Math.max(0, Long.parseLong(mn.getText().toString().trim()));
                        Smart.win = Math.max(2, Math.min(12, Integer.parseInt(wn.getText().toString().trim())));
                        Smart.minHist = Math.max(2, Math.min(Smart.win, Integer.parseInt(mh.getText().toString().trim())));
                        ScanService.maxJump = Math.max(0, Long.parseLong(fixed.getText().toString().trim()));
                        ScanService.saveCfg(this);
                    } catch (Exception e) {
                        Toast.makeText(this, "Valeur invalide", Toast.LENGTH_SHORT).show();
                    }
                    refresh();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private EditText field(LinearLayout box, String label, String value, boolean decimal) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(13);
        t.setPadding(0, 20, 0, 0);
        box.addView(t);
        EditText e = new EditText(this);
        e.setInputType(decimal ? (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL)
                : InputType.TYPE_CLASS_NUMBER);
        e.setText(value);
        e.setSelectAllOnFocus(true);
        box.addView(e);
        return e;
    }

    private void toggleGps() {
        GpsTrack.setEnabled(this, !GpsTrack.enabled(this));
        refresh();
    }

    private void askBackgroundGps() {
        if (GpsTrack.hasBackground(this)) return;
        new AlertDialog.Builder(this)
                .setTitle("GPS pendant la saisie")
                .setMessage("Pour relever le GPS quand l'application d'origine est au premier plan, ouvrez les "
                        + "autorisations de l'application, puis Position, puis \u00AB Toujours autoriser \u00BB.")
                .setPositiveButton("Ouvrir", (d, w) -> {
                    try {
                        startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + getPackageName())));
                    } catch (Throwable ignored) {
                    }
                })
                .setNegativeButton("Plus tard", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 78) {
            boolean ok = false;
            for (int r : res) if (r == android.content.pm.PackageManager.PERMISSION_GRANTED) ok = true;
            if (ok) {
                askBackgroundGps();
            } else {
                GpsTrack.setEnabled(this, false);
                refresh();
            }
        }
    }

    private void askCeiling() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(ScanService.ceiling));
        new AlertDialog.Builder(this)
                .setTitle("Plafond d'arr\u00EAt (hausse en m3, 0 = ancien comportement)")
                .setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        ScanService.ceiling = Math.max(0, Long.parseLong(et.getText().toString().trim()));
                        ScanService.saveCfg(this);
                    } catch (Exception ignored) {
                    }
                    refresh();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void askLimit(final boolean up) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(up ? ScanService.maxJump : ScanService.maxDrop));
        new AlertDialog.Builder(this)
                .setTitle(up ? "Hausse maximale (nouvel - ancien), en m3"
                        : "Baisse maximale (ancien - nouvel), en m3")
                .setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        long v = Long.parseLong(et.getText().toString().trim());
                        if (up) ScanService.maxJump = v;
                        else ScanService.maxDrop = v;
                        ScanService.saveCfg(this);
                    } catch (Exception ignored) {
                    }
                    refresh();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void pickFile() {
        Runnable go = () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT);
        };
        if (Meters.ROWS.isEmpty()) {
            go.run();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Remplacer le tableau actuel ?")
                    .setMessage(Meters.ROWS.size() + " lignes seront remplacees. Les releves deja saisis des memes compteurs (meme contrat, meme ancien index) sont conserves.")
                    .setPositiveButton("Remplacer", (d, w) -> go.run())
                    .setNegativeButton("Annuler", null)
                    .show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LOGDIR) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                LogAuto.saveTree(this, data.getData());
                LogAuto.run(this, true);
                refresh();
            }
            return;
        }
        if (req != REQ_IMPORT || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            String msg;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                java.io.BufferedInputStream pin = new java.io.BufferedInputStream(in);
                pin.mark(16);
                int b0 = pin.read();
                int guard = 0;
                while ((b0 == ' ' || b0 == '\n' || b0 == '\r' || b0 == '\t' || b0 == 0xEF || b0 == 0xBB || b0 == 0xBF)
                        && guard++ < 10) b0 = pin.read();
                pin.reset();
                if (b0 == '{') {
                    // BOM eventuel: on le saute pour le lecteur JSON
                    pin.mark(4);
                    if (pin.read() != 0xEF) pin.reset();
                    else {
                        pin.read();
                        pin.read();
                    }
                }
                List<List<String[]>> sheets = b0 == '{' ? SmartRvImport.read(pin) : TableReader.read(pin);
                final int n = Meters.importSheets(sheets);
                if (Meters.lastWasClosed) {
                    Meters.saveClosed(new java.io.File(getFilesDir(), "closed.tsv"));
                    Meters.saveTodo(new java.io.File(getFilesDir(), "todo.tsv"));
                    if (Meters.fillFromTodo() > 0) ScanService.saveTable(this);
                } else {
                    ScanService.saveTable(this);
                }
                msg = n + (Meters.lastWasClosed ? " lectures restaurees" : " compteurs importes")
                        + (Meters.lastDup > 0 ? " (" + Meters.lastDup + " doublons ignores)" : "")
                        + "\n" + Meters.lastReport;
            } catch (Throwable e) {
                msg = "Echec de l'import: " + e;
                try {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    String st = "IMPORT ERREUR\n" + sw;
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(App.crashFile(this));
                    fo.write(st.substring(0, Math.min(6000, st.length())).getBytes("UTF-8"));
                    fo.close();
                } catch (Throwable ignored) {
                }
            }
            final String m = msg;
            ui.post(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refresh();
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(ticker);
    }

    private String lastOut = "";

    private void refresh() {
        StringBuilder logs = new StringBuilder();
        StringBuilder screens = new StringBuilder();
        synchronized (ScanService.DUMPS) {
            for (String d : ScanService.DUMPS) {
                if (d.startsWith("LOG")) logs.append(d);
                else screens.append(d).append("\n");
            }
        }
        boolean live = ScanService.live;
        boolean svc = ScanService.instance != null;
        chipService.setText(svc ? "\u25CF Accessibilit\u00E9 active" : "\u25CB Accessibilit\u00E9 inactive");
        chipMode.setText(live ? "\u25CF Mode r\u00E9el" : "Simulation");
        chipRows.setText(Meters.ROWS.size() + " compteurs");
        int tot = Meters.ROWS.size(), sentN = Meters.count(Meters.SENT);
        heroNum.setText(sentN + " / " + tot + " envoy\u00E9s");
        updateResume();
        heroBar.setProgress(tot == 0 ? 0 : (int) (1000L * sentN / tot));
        pctPill.setText((tot == 0 ? 0 : (int) (100L * sentN / tot)) + " %");
        tLus.setText(String.valueOf(sentN));
        tAlire.setText(String.valueOf(Math.max(0, tot - sentN)));
        tAnom.setText(String.valueOf(Meters.count(Meters.SUSPECT) + Meters.count(Meters.ERROR) + Meters.count(Meters.UNKNOWN)));
        svcTitle.setText(svc ? "Service actif" : "Service inactif");
        svcCard.setBackground(shape(svc ? 0xFF12803F : 0xFFC77000, 22));
        accVal.setText(svc ? "\u2713 Actif" : "\u00C0 activer");
        accVal.setTextColor(svc ? GREEN : AMBER);
        String defIme = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean kbOn = defIme != null && defIme.startsWith(getPackageName() + "/");
        kbVal.setText(kbOn ? "\u2713 Actif" : "\u00C0 choisir");
        kbVal.setTextColor(kbOn ? GREEN : AMBER);
        boolean hasTab = !Meters.ROWS.isEmpty();
        tabVal.setText(hasTab ? "\u2713 " + Meters.ROWS.size() + " lignes" : "\u00C0 importer");
        tabVal.setTextColor(hasTab ? GREEN : AMBER);
        modeVal.setText(live ? "R\u00C9EL" : "SIMULATION");
        modeVal.setTextColor(live ? GREEN : AMBER);
        autoLine.setText("Automatisation : " + (ScanService.autoRunning ? "EN COURS" : "arr\u00EAt\u00E9e"));
        boolean hasDir = LogAuto.tree(this) != null;
        long lr = LogAuto.lastRunMs();
        logSub.setText(hasDir
                ? "Lu automatiquement \u00B7 " + (lr > 0 ? "derni\u00E8re lecture il y a "
                + Math.max(0, (System.currentTimeMillis() - lr) / 60000) + " min" : "pas encore lu")
                : "\u00C0 choisir une seule fois");
        logVal.setText(hasDir ? "\u2713" : "\u00C0 choisir");
        logVal.setTextColor(hasDir ? GREEN : AMBER);
        String[] pm = {"Auto", "Sauter", "Arr\u00EAter"};
        photoVal.setText(pm[ScanService.photoMode]);
        jumpVal.setText(ScanService.maxJump > 0 ? "+" + ScanService.maxJump + " m\u00B3" : "auto");
        dropVal.setText("\u2212" + ScanService.maxDrop + " m\u00B3");
        numVal.setText(FloatCards.numOn(this) ? "Oui" : "Non");
        gpsVal.setText(GpsTrack.enabled(this) ? "Oui" : "Non");
        ceilVal.setText(ScanService.ceiling > 0 ? "+" + ScanService.ceiling + " m\u00B3" : "aucun");

        int[] c = Meters.counts();
        int orange = c[Meters.EXTRA] + c[Meters.NODATA] + c[Meters.PHOTO]
                + c[Meters.SUSPECT] + c[Meters.UNKNOWN];
        StringBuilder t = new StringBuilder();
        t.append(VERSION).append("\n");
        t.append("Service: ").append(ScanService.instance == null ? "INACTIF" : "actif").append("\n");
        t.append(live ? "MODE: REEL (les envois sont actifs)\n"
                : "MODE: SIMULATION (aucun envoi)\n");
        t.append("Automatisation: ").append(ScanService.autoRunning ? "EN COURS" : "arretee")
                .append("\n");
        if (!Meters.lastReport.isEmpty()) t.append("Import: ").append(Meters.lastReport).append("\n");
        summary.setText(t.toString() + "Tableau: " + Meters.ROWS.size() + " lignes | envoyes "
                + c[Meters.SENT] + " | simules " + c[Meters.SIM] + " | orange " + orange
                + " | erreurs " + c[Meters.ERROR] + " | non vus " + c[Meters.NEW]);

        StringBuilder o = new StringBuilder();
        try {
            java.io.File cf = App.crashFile(this);
            if (cf.exists() && cf.length() > 0) {
                java.io.FileInputStream fi = new java.io.FileInputStream(cf);
                byte[] bb = new byte[(int) Math.min(cf.length(), 6000)];
                int rd = fi.read(bb);
                fi.close();
                o.append("=== DERNIER PLANTAGE ===\n").append(new String(bb, 0, Math.max(rd, 0), "UTF-8"))
                        .append("\n=== FIN ===\n\n");
            }
        } catch (Throwable ignored) {
        }
        // le journal peut etre tres long (arbres d'ecran): on n'affiche que la fin, et seulement s'il a change
        String lg = logs.length() > 14000 ? "...\n" + logs.substring(logs.length() - 14000) : logs.toString();
        String sc = screens.length() > 5000 ? "...\n" + screens.substring(screens.length() - 5000) : screens.toString();
        o.append(lg.isEmpty() ? "Aucun LOG.\n" : lg);
        o.append("\n");
        o.append(sc.isEmpty() ? "Aucun ecran capture." : sc);
        String shownOut = o.toString();
        if (!shownOut.equals(lastOut)) {
            lastOut = shownOut;
            out.setText(shownOut);
        }
    }
}
