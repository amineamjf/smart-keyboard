package com.smartkeyboard.releve;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * Saisie rapide: recherche d'un compteur du tableau (chiffres), saisie de son nouvel index et enregistrement
 * dans le tableau. N'ecrit jamais dans l'application d'origine et n'utilise pas la connexion de saisie.
 */
final class QuickPanel extends LinearLayout {

    interface Host {
        void close();

        /** Apres enregistrement: message a afficher puis retour au clavier. */
        void saved(String msg, Meters.Row r, boolean placeAfterLast);

        void photo(Meters.Row r);

        void rv2(Meters.Row r, String typed);

        void openInApp(String key);
    }

    private final Host host;
    private final float d;
    private final int cBg, cCard, cText, cDim, cAccent, cGreen, cRed, cKey, cAmber;
    private final StringBuilder q = new StringBuilder();
    private final StringBuilder nb = new StringBuilder();
    private Meters.Row sel = null;
    private boolean placeAfter = true;
    private Meters.Row created = null;   // compteur cree depuis la saisie rapide (retire si rien n'est enregistre)

    private void dropCreated() {
        try {
            if (created != null && created.status == Meters.UNLISTED && created.newIdx.isEmpty()) Meters.remove(created);
        } catch (Throwable ignored) {
        }
        created = null;
    }
    private boolean confirmLower = false;

    QuickPanel(Context c, Host host, boolean light, Meters.Row preselect) {
        super(c);
        this.host = host;
        d = c.getResources().getDisplayMetrics().density;
        if (light) {
            cBg = 0xFFE3E6EB;
            cCard = 0xFFFFFFFF;
            cText = 0xFF14161B;
            cDim = 0xFF6B7385;
            cAccent = 0xFF2F6BFF;
            cGreen = 0xFF17803F;
            cRed = 0xFFC62828;
            cKey = 0xFFFFFFFF;
            cAmber = 0xFFC77000;
        } else {
            cBg = 0xFF1B1C1F;
            cCard = 0xFF2B2C30;
            cText = 0xFFF1F2F5;
            cDim = 0xFF9097A8;
            cAccent = 0xFF4C8DFF;
            cGreen = 0xFF2FA866;
            cRed = 0xFFE5565A;
            cKey = 0xFF3A3C42;
            cAmber = 0xFFE59A1F;
        }
        setOrientation(VERTICAL);
        setBackgroundColor(cBg);
        sel = preselect;
        rebuild();
    }

    int heightPx() {
        return Math.round(300 * d);
    }

    // ---------------------------------------------------------------- petits outils
    private int dp(float v) {
        return Math.round(v * d);
    }

    private GradientDrawable shape(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView button(String label, int bg, int fg, float sp, final Runnable a) {
        TextView t = tv(label, sp, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(bg, 12));
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                a.run();
            }
        });
        return t;
    }

    /** Bouton carre: icone vectorielle + libelle (+ pastille de comptage). */
    private View iconBtn(int icon, String label, int bg, int fg, int badge, final Runnable a) {
        FrameLayout f = new FrameLayout(getContext());
        f.setBackground(shape(bg, 12));
        LinearLayout in = new LinearLayout(getContext());
        in.setOrientation(VERTICAL);
        in.setGravity(Gravity.CENTER);
        in.addView(new OptUi.Icon(getContext(), icon, fg), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = tv(label, 10, fg, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.setMargins(0, dp(2), 0, 0);
        in.addView(t, tl);
        f.addView(in, new FrameLayout.LayoutParams(-1, -1));
        if (badge > 0) {
            TextView b = tv(String.valueOf(badge), 10, 0xFFFFFFFF, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(shape(cGreen, 9));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP | Gravity.END);
            bl.setMargins(0, dp(3), dp(3), 0);
            f.addView(b, bl);
        }
        f.setClickable(true);
        f.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                a.run();
            }
        });
        return f;
    }

    /** Bouton large avec icone a gauche et libelle. */
    private View wideBtn(int icon, String label, int bg, int fg, float sp, final Runnable a) {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(HORIZONTAL);
        l.setGravity(Gravity.CENTER);
        l.setBackground(shape(bg, 12));
        l.addView(new OptUi.Icon(getContext(), icon, fg), new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = tv(label, sp, fg, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.setMargins(dp(8), 0, 0, 0);
        l.addView(t, tl);
        l.setClickable(true);
        l.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                a.run();
            }
        });
        return l;
    }

    private static final int VIOLET = 0xFF7C5CF0;

    private LinearLayout.LayoutParams w(int wd, int ht, float weight) {
        return new LinearLayout.LayoutParams(wd, ht, weight);
    }

    // ---------------------------------------------------------------- interface
    private void rebuild() {
        removeAllViews();
        // barre du haut
        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), 0, dp(6), 0);
        String title = sel == null ? "Saisie rapide" : sel.compteur;
        top.addView(tv(title, 16, cText, true), w(0, -2, 1f));
        if (sel != null) {
            top.addView(button("\u2039 Chercher", cCard, cText, 13, new Runnable() {
                @Override
                public void run() {
                    dropCreated();
                    sel = null;
                    nb.setLength(0);
                    confirmLower = false;
                    rebuild();
                }
            }), w(dp(92), dp(30), 0f));
        }
        TextView x = button("\u2715", cCard, cText, 15, new Runnable() {
            @Override
            public void run() {
                dropCreated();
                host.close();
            }
        });
        LinearLayout.LayoutParams xl = w(dp(40), dp(30), 0f);
        xl.setMargins(dp(8), 0, 0, 0);
        top.addView(x, xl);
        addView(top, w(-1, dp(40), 0f));

        LinearLayout body = new LinearLayout(getContext());
        body.setOrientation(HORIZONTAL);
        body.setPadding(dp(8), 0, dp(8), dp(6));
        body.addView(sel == null ? searchSide() : enterSide(), w(0, -1, 1.25f));
        body.addView(pad(), w(0, -1, 1f));
        addView(body, w(-1, 0, 1f));
    }

    private View searchSide() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.setPadding(0, 0, dp(8), 0);
        TextView disp = tv(q.length() == 0 ? "N\u00B0, contrat ou nom" : q.toString(), q.length() == 0 ? 16 : (q.length() > 9 ? 19 : 26),
                q.length() == 0 ? cDim : cText, q.length() != 0);
        disp.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout field = new LinearLayout(getContext());
        field.setOrientation(HORIZONTAL);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable fg = shape(cCard, 12);
        fg.setStroke(dp(2), cAccent);
        field.setBackground(fg);
        field.addView(new OptUi.Icon(getContext(), OptUi.SEARCH, cDim), new LinearLayout.LayoutParams(dp(18), dp(18)));
        LinearLayout.LayoutParams dlp = w(0, -2, 1f);
        dlp.setMargins(dp(8), 0, 0, 0);
        field.addView(disp, dlp);
        TextView mode = tv(letters ? "ABC" : "123", 11, 0xFFFFFFFF, true);
        mode.setGravity(Gravity.CENTER);
        mode.setBackground(shape(cAccent, 8));
        mode.setClickable(true);
        mode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                letters = !letters;
                rebuild();
            }
        });
        field.addView(mode, w(dp(40), dp(24), 0f));
        col.addView(field, w(-1, dp(46), 0f));
        ArrayList<Meters.Row> rs = QuickLogic.search(Meters.ROWS, q.toString(), 3);
        if (q.length() > 0 && rs.isEmpty()) {
            LinearLayout msg = new LinearLayout(getContext());
            msg.setOrientation(HORIZONTAL);
            msg.setGravity(Gravity.CENTER_VERTICAL);
            msg.setPadding(dp(10), dp(6), dp(10), dp(6));
            msg.setBackground(shape(cCard, 12));
            msg.addView(new OptUi.Icon(getContext(), OptUi.WARN, cAmber), new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView none = tv("Compteur introuvable dans le tableau", 12, cText, true);
            LinearLayout.LayoutParams nl = w(0, -2, 1f);
            nl.setMargins(dp(8), 0, 0, 0);
            msg.addView(none, nl);
            LinearLayout.LayoutParams ml0 = w(-1, -2, 0f);
            ml0.setMargins(0, dp(6), 0, 0);
            col.addView(msg, ml0);
            final String typed = q.toString().trim();
            if (typed.replaceAll("[^0-9A-Za-z]", "").length() >= 4) {
                View mk = wideBtn(OptUi.HASH, "Ajouter \u00AB " + typed + " \u00BB et saisir l'index", cGreen, 0xFFFFFFFF, 14, new Runnable() {
                    @Override
                    public void run() {
                        try {
                            dropCreated();
                            Meters.Row nr = Meters.addUnlisted(typed, "", Meters.lastTournee);
                            created = nr;
                            sel = nr;
                            nb.setLength(0);
                            confirmLower = false;
                            placeAfter = true;
                            rebuild();
                        } catch (Throwable ignored) {
                        }
                    }
                });
                LinearLayout.LayoutParams ml = w(-1, 0, 1.4f);
                ml.setMargins(0, dp(6), 0, 0);
                col.addView(mk, ml);
                View ph = wideBtn(OptUi.CAMERA, "Prendre la photo d'abord", cCard, cText, 12, new Runnable() {
                    @Override
                    public void run() {
                        try {
                            dropCreated();
                            Meters.Row nr = Meters.addUnlisted(typed, "", Meters.lastTournee);
                            created = nr;
                            host.photo(nr);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                LinearLayout.LayoutParams pl = w(-1, 0, 1f);
                pl.setMargins(0, dp(6), 0, 0);
                col.addView(ph, pl);
                View rvn = wideBtn(OptUi.ARROWUR, "Ouvrir \u00AB " + typed + " \u00BB dans Smart RV2", VIOLET, 0xFFFFFFFF, 12, new Runnable() {
                    @Override
                    public void run() {
                        host.rv2(null, typed);
                    }
                });
                LinearLayout.LayoutParams rn = w(-1, 0, 1f);
                rn.setMargins(0, dp(6), 0, 0);
                col.addView(rvn, rn);
            }
        }
        for (final Meters.Row r : rs) {
            LinearLayout card = new LinearLayout(getContext());
            card.setOrientation(VERTICAL);
            card.setPadding(dp(12), dp(7), dp(12), dp(7));
            GradientDrawable cg = shape(cCard, 12);
            if (rs.size() == 1) cg.setStroke(dp(2), cAccent);
            card.setBackground(cg);
            int stc = QuickLogic.state(r);
            String line1 = r.compteur + (Meters.isOffApp(r) ? "   \u2709" : "")
                    + (stc == QuickLogic.S_CLOSED ? "   \u2714 cl\u00F4tur\u00E9" : stc == QuickLogic.S_ENTERED ? "   \u270E saisi" : "");
            card.addView(tv(line1, 16, cText, true));
            String nm = Meters.nameOf(r);
            if (!nm.isEmpty()) card.addView(tv(nm, 12, cDim, false));
            card.addView(tv("Ancien : " + (r.oldIdx.isEmpty() ? "-" : r.oldIdx)
                    + (r.newIdx.isEmpty() ? "" : "   Nouveau : " + r.newIdx), 12, cDim, false));
            card.setClickable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    sel = r;
                    nb.setLength(0);
                    confirmLower = false;
                    rebuild();
                }
            });
            LinearLayout.LayoutParams lp = w(-1, -2, 0f);
            lp.setMargins(0, dp(6), 0, 0);
            col.addView(card, lp);
        }
        return col;
    }

    private View enterSide() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        col.setPadding(0, 0, dp(8), 0);
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        card.setBackground(shape(cCard, 12));
        String nm = Meters.nameOf(sel);
        if (!nm.isEmpty()) card.addView(tv(nm, 13, cText, true));
        String ad = Meters.addressOf(sel);
        if (!ad.isEmpty()) card.addView(tv(ad, 11, cDim, false));
        card.addView(tv("Ancien index : " + (sel.oldIdx.isEmpty() ? "-" : sel.oldIdx), 13, cDim, false));
        col.addView(card, w(-1, -2, 0f));

        TextView disp = tv(nb.length() == 0 ? "Nouvel index" : nb.toString(), nb.length() == 0 ? 16 : 28,
                nb.length() == 0 ? cDim : cGreen, nb.length() != 0);
        disp.setGravity(Gravity.CENTER_VERTICAL);
        disp.setPadding(dp(12), 0, dp(12), 0);
        disp.setBackground(shape(cCard, 12));
        LinearLayout.LayoutParams dl = w(-1, dp(46), 0f);
        dl.setMargins(0, dp(6), 0, 0);
        col.addView(disp, dl);

        final int st = QuickLogic.state(sel);
        final Meters.Closed cz = QuickLogic.closedOf(sel);
        final boolean inApp = st == QuickLogic.S_ENTERED || (st != QuickLogic.S_CLOSED && !Meters.isOffApp(sel) && sel.status != Meters.NODATA);
        final TextView chk = tv((placeAfter ? "\u2713  " : "") + "Apr\u00E8s le dernier compteur lu", 12,
                placeAfter ? 0xFFFFFFFF : cText, true);
        chk.setPadding(dp(12), dp(5), dp(12), dp(5));
        chk.setBackground(shape(placeAfter ? cGreen : cCard, 14));
        chk.setClickable(true);
        chk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                placeAfter = !placeAfter;
                rebuild();
            }
        });
        if (st == QuickLogic.S_CLOSED) {
            TextView hint = tv("\u2714 D\u00E9j\u00E0 cl\u00F4tur\u00E9 dans l'application : " + cz.idx
                    + (cz.date.isEmpty() ? "" : " (" + cz.date + ")") + ". Rien \u00E0 faire.", 13, cGreen, true);
            hint.setPadding(dp(4), dp(6), 0, dp(4));
            col.addView(hint, w(-1, -2, 0f));
        } else if (st == QuickLogic.S_ENTERED) {
            TextView hint = tv("\u270E Index saisi : " + sel.newIdx + ", pas encore cl\u00F4tur\u00E9 dans le journal. V\u00E9rifiez avec App \u2197.",
                    12, cAmber, true);
            hint.setPadding(dp(4), dp(6), 0, dp(4));
            col.addView(hint, w(-1, -2, 0f));
        } else if (inApp) {
            TextView hint = tv("\u2714 Ce compteur est dans l'application : ouvrez-le avec App \u2197 et saisissez l'index l\u00E0-bas.",
                    12, cGreen, true);
            hint.setPadding(dp(4), dp(6), 0, dp(4));
            col.addView(hint, w(-1, -2, 0f));
        } else {
            LinearLayout.LayoutParams chl = w(-2, -2, 0f);
            chl.setMargins(0, dp(6), 0, dp(4));
            col.addView(chk, chl);
        }

        if (confirmLower) {
            TextView warn = tv("\u26A0 Inf\u00E9rieur \u00E0 l'ancien index. Appuyez encore sur Enregistrer pour confirmer.",
                    11, cRed, true);
            warn.setPadding(dp(4), 0, 0, dp(2));
            col.addView(warn, w(-1, -2, 0f));
        }
        LinearLayout acts = new LinearLayout(getContext());
        acts.setOrientation(HORIZONTAL);
        TextView save = button(confirmLower ? "Confirmer" : "Enregistrer",
                confirmLower ? cAmber : (inApp ? 0xFFF4F5F7 : cGreen),
                confirmLower ? 0xFFFFFFFF : (inApp ? 0xFF14161B : 0xFFFFFFFF), inApp ? 13 : 15,
                new Runnable() {
                    @Override
                    public void run() {
                        save();
                    }
                });
        if ((inApp || st == QuickLogic.S_ENTERED) && !confirmLower) {
            GradientDrawable sg = shape(0xFFF4F5F7, 12);
            sg.setStroke(dp(1), 0xFFB9BEC9);
            save.setBackground(sg);
        }
        if (st != QuickLogic.S_CLOSED) acts.addView(save, w(0, -1, 1f));
        final String key = sel.key;
        final boolean glowApp = inApp || st == QuickLogic.S_ENTERED;
        final Meters.Row rr = sel;
        int np = rr.photos.isEmpty() ? 0 : rr.photos.split(";").length;
        if (st != QuickLogic.S_CLOSED) {
            LinearLayout.LayoutParams cl = w(dp(52), -1, 0f);
            cl.setMargins(dp(6), 0, 0, 0);
            acts.addView(iconBtn(OptUi.CAMERA, "Photo", cCard, cText, np, new Runnable() {
                @Override
                public void run() {
                    host.photo(rr);
                }
            }), cl);
            LinearLayout.LayoutParams rl = w(dp(52), -1, 0f);
            rl.setMargins(dp(6), 0, 0, 0);
            acts.addView(iconBtn(OptUi.ARROWUR, "RV2", VIOLET, 0xFFFFFFFF, 0, new Runnable() {
                @Override
                public void run() {
                    host.rv2(rr, null);
                }
            }), rl);
            LinearLayout.LayoutParams ol = w(dp(52), -1, 0f);
            ol.setMargins(dp(6), 0, 0, 0);
            View open = iconBtn(OptUi.EXT, "App", glowApp ? 0xFF1DB954 : cCard, glowApp ? 0xFFFFFFFF : cText, 0,
                    new Runnable() {
                        @Override
                        public void run() {
                            host.openInApp(key);
                        }
                    });
            acts.addView(open, ol);
            if (glowApp) glow(open, true);
        }
        col.addView(acts, w(-1, 0, 1f));
        return col;
    }

    /** Pulsation lumineuse douce du bouton App (le compteur existe dans l'application d'origine). */
    private void glow(final View v, final boolean down) {
        v.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!v.isAttachedToWindow()) return;
                v.animate().alpha(down ? 0.55f : 1f).setDuration(600).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        glow(v, !down);
                    }
                }).start();
            }
        }, 30);
    }

    private void save() {
        if (sel == null) return;
        int c = QuickLogic.check(sel, nb.toString());
        if (c == QuickLogic.EMPTY) return;
        if (c == QuickLogic.LOWER && !confirmLower) {
            confirmLower = true;
            rebuild();
            return;
        }
        String stamp = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.FRANCE)
                .format(new java.util.Date());
        QuickLogic.apply(sel, nb.toString(), stamp);
        created = null;
        host.saved("\u2713 " + sel.compteur + " : " + sel.newIdx + " enregistr\u00E9", sel, placeAfter);
    }

    private View padCache = null;

    private boolean letters = false;
    private int padFor = -1;

    private View pad() {
        if (sel != null) letters = false;
        int want = (sel == null ? 1 : 0) + (letters ? 2 : 0);
        if (want != padFor) {
            padCache = null;
            padFor = want;
        }
        if (padCache != null) {
            if (padCache.getParent() instanceof ViewGroup) ((ViewGroup) padCache.getParent()).removeView(padCache);
            return padCache;
        }
        padCache = buildPad();
        return padCache;
    }

    private View buildPad() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        String[][] keys = letters
                ? new String[][]{{"A", "B", "C", "D", "E"}, {"F", "G", "H", "I", "J"}, {"K", "L", "M", "N", "O"},
                {"P", "Q", "R", "S", "T"}, {"U", "V", "W", "X", "Y"}, {"Z", "_", "\u232B", "CLR", "123"}}
                : (sel == null
                ? new String[][]{{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"\u232B", "0", "C"}, {"ABC", "-", "_"}}
                : new String[][]{{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"\u232B", "0", "C"}});
        for (String[] row : keys) {
            LinearLayout r = new LinearLayout(getContext());
            r.setOrientation(HORIZONTAL);
            for (final String k : row) {
                boolean ctl = k.equals("\u232B") || (k.equals("C") && !letters) || k.equals("CLR") || k.equals("ABC") || k.equals("123");
                int bg = ctl ? cCard : cKey;
                TextView t = button(k.equals("_") ? "\u2423" : k, bg, cText, letters ? 17 : 22, new Runnable() {
                    @Override
                    public void run() {
                        press(k);
                    }
                });
                LinearLayout.LayoutParams lp = w(0, -1, 1f);
                lp.setMargins(dp(2), dp(2), dp(2), dp(2));
                r.addView(t, lp);
            }
            col.addView(r, w(-1, 0, 1f));
        }
        return col;
    }

    private void press(String k) {
        StringBuilder b = sel == null ? q : nb;
        if (k.equals("ABC") || k.equals("123")) {
            letters = k.equals("ABC");
            rebuild();
            return;
        }
        if (k.equals("_")) k = " ";
        if (k.equals("\u232B")) {
            if (b.length() > 0) b.setLength(b.length() - 1);
        } else if (k.equals("CLR") || (k.equals("C") && !letters)) {
            b.setLength(0);
        } else if (b.length() < (sel == null ? 18 : 12)) {
            b.append(k);
        }
        confirmLower = false;
        rebuild();
    }
}
