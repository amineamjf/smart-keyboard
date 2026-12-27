package com.smartkeyboard.releve;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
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

        /** Carte d'analyse de consommation; typed = index tape non encore enregistre. */
        void analyse(Meters.Row r, String typed);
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
    private boolean confirmAnom = false;   // consommation inhabituelle: carte montree, attend la confirmation

    private ConsoStats.Result stats(Meters.Row r, String typed) {
        try {
            return ConsoStats.compute(r, typed, null);
        } catch (Throwable t) {
            return null;
        }
    }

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
        return Math.round(304 * d);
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

    /** Texte sur une seule ligne dont la taille diminue pour tenir dans la largeur (jamais de "..."). */
    static final class FitTv extends TextView {
        private float maxPx, minPx;

        FitTv(Context c, float maxSp, float minSp) {
            super(c);
            float sd = c.getResources().getDisplayMetrics().scaledDensity;
            maxPx = maxSp * sd;
            minPx = minSp * sd;
            setSingleLine(true);
            setMaxLines(1);
            setIncludeFontPadding(false);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, maxPx);
        }

        private void fitNow(int avail) {
            if (avail <= 0) return;
            CharSequence tx = getText();
            if (tx == null || tx.length() == 0) return;
            android.graphics.Paint p = new android.graphics.Paint(getPaint());
            float sz = maxPx;
            p.setTextSize(sz);
            while (sz > minPx && p.measureText(tx.toString()) > avail) {
                sz -= 1f;
                p.setTextSize(sz);
            }
            if (Math.abs(getTextSize() - sz) > 0.5f) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sz);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int ws = MeasureSpec.getSize(wSpec);
            if (MeasureSpec.getMode(wSpec) != MeasureSpec.UNSPECIFIED) fitNow(ws - getPaddingLeft() - getPaddingRight());
            super.onMeasure(wSpec, hSpec);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fitNow(w - getPaddingLeft() - getPaddingRight());
        }
    }

    private TextView fitTv(String s, float maxSp, float minSp, int color, boolean bold) {
        FitTv t = new FitTv(getContext(), maxSp, minSp);
        t.setText(s);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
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
        in.addView(new OptUi.Icon(getContext(), icon, fg), new LinearLayout.LayoutParams(dp(17), dp(17)));
        TextView t = tv(label, 8.5f, fg, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.setMargins(0, dp(1), 0, 0);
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
        setBackgroundColor(cBg);
        setPadding(dp(3), dp(3), dp(3), dp(3));
        // barre du haut (30 dp)
        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), 0, dp(2), 0);
        top.addView(new OptUi.Icon(getContext(), OptUi.SEARCH, cText), new LinearLayout.LayoutParams(dp(14), dp(14)));
        TextView ttl = tv("SAISIE RAPIDE", 11, cText, true);
        ttl.setLetterSpacing(0.09f);
        LinearLayout.LayoutParams tl0 = w(0, -2, 1f);
        tl0.setMargins(dp(6), 0, 0, 0);
        top.addView(ttl, tl0);
        top.addView(pill(sel != null ? "\u2039 Chercher" : "\u2039 Clavier", new Runnable() {
            @Override
            public void run() {
                if (sel != null) {
                    dropCreated();
                    sel = null;
                    nb.setLength(0);
                    confirmLower = false;
                    confirmAnom = false;
                    rebuild();
                } else {
                    dropCreated();
                    host.close();
                }
            }
        }), w(-2, dp(26), 0f));
        LinearLayout.LayoutParams xl = w(dp(26), dp(26), 0f);
        xl.setMargins(dp(4), 0, 0, 0);
        top.addView(pill("\u2715", new Runnable() {
            @Override
            public void run() {
                dropCreated();
                host.close();
            }
        }), xl);
        addView(top, w(-1, dp(30), 0f));

        if (sel != null) {
            LinearLayout nr = new LinearLayout(getContext());
            nr.setOrientation(HORIZONTAL);
            nr.setGravity(Gravity.CENTER_VERTICAL);
            nr.setPadding(dp(10), 0, dp(6), 0);
            GradientDrawable ng = shape(cCard, 12);
            ng.setStroke(dp(1.5f), cEdge());
            nr.setBackground(ng);
            TextView num = fitTv(sel.compteur, 30, 14, cText, true);
            num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            nr.addView(num, w(0, -2, 1f));
            String tr = Meters.tourneeOf(sel);
            if (tr != null && !tr.isEmpty()) {
                TextView chip = tv(tr, 10, 0xFFFFFFFF, true);
                chip.setPadding(dp(7), dp(3), dp(7), dp(3));
                chip.setBackground(shape(cAccent, 7));
                LinearLayout.LayoutParams cp = w(-2, -2, 0f);
                cp.setMargins(dp(6), 0, 0, 0);
                nr.addView(chip, cp);
            }
            LinearLayout.LayoutParams nrp = w(-1, dp(36), 0f);
            nrp.setMargins(0, 0, 0, dp(3));
            addView(nr, nrp);
        }
        LinearLayout body = new LinearLayout(getContext());
        body.setOrientation(HORIZONTAL);
        LinearLayout.LayoutParams lw = w(0, -1, 1.38f);
        lw.setMargins(0, 0, dp(3), 0);
        body.addView(sel == null ? searchSide() : enterSide(), lw);
        body.addView(pad(), w(0, -1, 1f));
        addView(body, w(-1, 0, 1f));
    }

    private TextView pill(String label, final Runnable a) {
        TextView t = tv(label, 11, cText, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable g = shape(cCard, 13);
        g.setStroke(dp(1.5f), cEdge());
        t.setBackground(g);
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

    private int cEdge() {
        return cBg == 0xFFE4E8F0 || (cBg & 0xFF) > 0x80 ? 0xFFB9C3D6 : 0xFF343B4B;
    }

    private View searchSide() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        TextView disp = fitTv(q.length() == 0 ? "N\u00B0, contrat ou nom" : q.toString(), q.length() == 0 ? 15 : 26, 11,
                q.length() == 0 ? cDim : cText, q.length() != 0);
        disp.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout field = new LinearLayout(getContext());
        field.setOrientation(HORIZONTAL);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPadding(dp(10), 0, dp(6), 0);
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
        col.addView(field, w(-1, dp(40), 0f));
        ArrayList<Meters.Row> rs = QuickLogic.search(Meters.ROWS, q.toString(), 60);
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
                            Meters.Row known = Meters.find(Meters.key(typed));
                            Meters.Row nr = known != null ? known : Meters.addUnlisted(typed, "", Meters.lastTournee);
                            created = known != null ? null : nr;
                            sel = nr;
                            nb.setLength(0);
                            confirmLower = false;
                            confirmAnom = false;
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
                            Meters.Row known = Meters.find(Meters.key(typed));
                            Meters.Row nr = known != null ? known : Meters.addUnlisted(typed, "", Meters.lastTournee);
                            created = known != null ? null : nr;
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
        if (!rs.isEmpty()) {
            final ScrollView sv = new ScrollView(getContext());
            sv.setVerticalScrollBarEnabled(true);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.setFillViewport(false);
            LinearLayout lst = new LinearLayout(getContext());
            lst.setOrientation(VERTICAL);
            for (final Meters.Row r : rs) {
                LinearLayout row = new LinearLayout(getContext());
                row.setOrientation(HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(9), 0, dp(12), 0);
                GradientDrawable cg = shape(cCard, 12);
                cg.setStroke(dp(1.5f), cEdge());
                row.setBackground(cg);
                int stc = QuickLogic.state(r);
                View dot = new View(getContext());
                int dc = stc == QuickLogic.S_CLOSED ? cGreen : (stc == QuickLogic.S_ENTERED ? cAmber : 0xFF9AA6BF);
                dot.setBackground(shape(dc, 5));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(9), dp(9));
                dl.setMargins(0, 0, dp(8), 0);
                row.addView(dot, dl);
                LinearLayout mid = new LinearLayout(getContext());
                mid.setOrientation(VERTICAL);
                TextView nm1 = fitTv(r.compteur + (Meters.isOffApp(r) ? "  \u2709" : ""), 20, 9, cText, true);
                nm1.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
                mid.addView(nm1, new LinearLayout.LayoutParams(-1, -2));
                String sub = Meters.nameOf(r);
                String tr = Meters.tourneeOf(r);
                if (tr != null && !tr.isEmpty()) sub = (sub.isEmpty() ? "" : sub + " \u00B7 ") + tr;
                TextView st1 = tv(sub, 10, cDim, false);
                st1.setSingleLine(true);
                st1.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mid.addView(st1);
                row.addView(mid, w(0, -2, 1f));
                TextView old = tv(r.newIdx.isEmpty() ? (r.oldIdx.isEmpty() ? "-" : r.oldIdx) : r.newIdx, 15, r.newIdx.isEmpty() ? cAccent : cGreen, true);
                old.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
                row.addView(old, w(-2, -2, 0f));
                row.setClickable(true);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        sel = r;
                        nb.setLength(0);
                        confirmLower = false;
                        confirmAnom = false;
                        rebuild();
                        ConsoStats.Result cs = stats(r, null);
                        if (cs != null && cs.isAnomaly()) host.analyse(r, null);
                    }
                });
                LinearLayout.LayoutParams rl = w(-1, dp(48), 0f);
                rl.setMargins(0, dp(3), dp(6), 0);
                lst.addView(row, rl);
            }
            sv.addView(lst, new ScrollView.LayoutParams(-1, -2));
            FrameLayout fl = new FrameLayout(getContext());
            fl.addView(sv, new FrameLayout.LayoutParams(-1, -1));
            if (rs.size() > 3) {
                TextView cnt = tv(rs.size() + " r\u00E9sultats \u2195", 9, 0xFFFFFFFF, true);
                cnt.setGravity(Gravity.CENTER);
                cnt.setPadding(dp(8), dp(2), dp(8), dp(2));
                cnt.setBackground(shape(cAccent, 9));
                FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                cl.setMargins(0, 0, dp(12), dp(3));
                fl.addView(cnt, cl);
            }
            col.addView(fl, w(-1, 0, 1f));
        }
        return col;
    }

    private View enterSide() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        final int st = QuickLogic.state(sel);
        final Meters.Closed cz = QuickLogic.closedOf(sel);
        final boolean inApp = st == QuickLogic.S_ENTERED || (st != QuickLogic.S_CLOSED && !Meters.isOffApp(sel) && sel.status != Meters.NODATA);
        // fiche compteur
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(VERTICAL);
        card.setPadding(dp(9), dp(6), dp(9), dp(6));
        GradientDrawable cgd = shape(cCard, 12);
        cgd.setStroke(dp(1.5f), cEdge());
        card.setBackground(cgd);
        String nm = Meters.nameOf(sel);
        if (!nm.isEmpty()) {
            TextView t = tv(nm, 12, cText, true);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(t);
        }
        String ad = Meters.addressOf(sel);
        if (!ad.isEmpty()) {
            TextView t = tv(ad, 10, cDim, false);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(t);
        }
        LinearLayout l3 = new LinearLayout(getContext());
        l3.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout oldT = new LinearLayout(getContext());
        oldT.setOrientation(VERTICAL);
        oldT.setGravity(Gravity.CENTER);
        GradientDrawable og = shape(cBg, 10);
        og.setStroke(dp(2), cAccent);
        oldT.setBackground(og);
        TextView ov = tv(sel.oldIdx.isEmpty() ? "-" : sel.oldIdx, 17, cAccent, true);
        ov.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        oldT.addView(ov);
        l3.addView(oldT, w(dp(74), dp(30), 0f));
        final TextView chk = tv((placeAfter ? "\u2713  " : "") + "Apr\u00E8s le dernier lu", 10,
                placeAfter ? 0xFFFFFFFF : cText, true);
        chk.setGravity(Gravity.CENTER);
        chk.setBackground(shape(placeAfter ? cGreen : cBg, 9));
        chk.setClickable(true);
        chk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                placeAfter = !placeAfter;
                rebuild();
            }
        });
        LinearLayout.LayoutParams chl = w(0, dp(26), 1f);
        chl.setMargins(dp(6), 0, 0, 0);
        if (st != QuickLogic.S_CLOSED && st != QuickLogic.S_ENTERED && !inApp) l3.addView(chk, chl);
        else l3.addView(new View(getContext()), chl);
        ConsoStats.Result cs = stats(sel, nb.toString());
        boolean bad = cs != null && cs.isAnomaly();
        TextView an = button(bad ? "\u26A0 Analyse" : "\u25A5 Analyse", bad ? cAmber : cBg, bad ? 0xFFFFFFFF : cText, 11,
                new Runnable() {
                    @Override
                    public void run() {
                        host.analyse(sel, nb.toString());
                    }
                });
        LinearLayout.LayoutParams anl = w(dp(82), dp(30), 0f);
        anl.setMargins(dp(4), 0, 0, 0);
        l3.addView(an, anl);
        LinearLayout.LayoutParams l3p = w(-1, -2, 0f);
        l3p.setMargins(0, dp(4), 0, 0);
        card.addView(l3, l3p);
        col.addView(card, w(-1, 0, 1f));

        // messages d'etat (uniquement quand il y en a un)
        String hintTxt = null;
        int hintCol = cGreen;
        if (st == QuickLogic.S_CLOSED) {
            hintTxt = "\u2714 D\u00E9j\u00E0 cl\u00F4tur\u00E9 : " + cz.idx + (cz.date.isEmpty() ? "" : " (" + cz.date + ")");
        } else if (st == QuickLogic.S_ENTERED) {
            hintTxt = "\u270E Saisi : " + sel.newIdx + ", pas encore cl\u00F4tur\u00E9. V\u00E9rifiez avec App.";
            hintCol = cAmber;
        } else if (inApp) {
            hintTxt = "\u2714 Dans l'application : ouvrez-le avec App.";
        }
        if (confirmLower) {
            hintTxt = "\u26A0 Inf\u00E9rieur \u00E0 l'ancien. Appuyez encore sur Confirmer.";
            hintCol = cRed;
        }
        if (confirmAnom && !confirmLower) {
            hintTxt = "\u26A0 Consommation inhabituelle. Appuyez sur Confirmer.";
            hintCol = cAmber;
        }
        if (hintTxt != null) {
            TextView hint = tv(hintTxt, 10, hintCol, true);
            hint.setPadding(dp(4), dp(3), dp(4), dp(1));
            col.addView(hint, w(-1, -2, 0f));
        }

        // nouvel index (grand, a fort contraste)
        LinearLayout hero = new LinearLayout(getContext());
        hero.setOrientation(VERTICAL);
        hero.setGravity(Gravity.CENTER);
        boolean light = (cBg & 0xFF) > 0x80;
        GradientDrawable hg = shape(light ? 0xFFFFFFFF : 0xFF26304D, 12);
        hg.setStroke(dp(2.5f), light ? 0xFF0B1226 : 0xFF4A5A86);
        hero.setBackground(hg);
        TextView hv = fitTv(nb.length() == 0 ? "NOUVEL INDEX" : nb.toString(), nb.length() == 0 ? 13 : 32,
                nb.length() == 0 ? 9 : 14, nb.length() == 0 ? cDim : (light ? 0xFF0B1226 : 0xFFFFFFFF), true);
        hv.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        hv.setGravity(Gravity.CENTER);
        hero.addView(hv, new LinearLayout.LayoutParams(-1, -2));
        hero.setPadding(dp(6), 0, dp(6), 0);
        LinearLayout.LayoutParams hp = w(-1, dp(50), 0f);
        hp.setMargins(0, dp(3), 0, 0);
        col.addView(hero, hp);
        // boutons: Enregistrer / Photo / RV2 / App (dans la colonne de gauche, toujours visibles)
        try {
            View ab = actionBar();
            if (ab != null) {
                LinearLayout.LayoutParams al = w(-1, dp(42), 0f);
                al.setMargins(0, dp(3), 0, 0);
                col.addView(ab, al);
            }
        } catch (Throwable ignored) {
        }
        return col;
    }

    /** Barre du bas: Enregistrer (large) + Photo / RV2 / App (carres de 48 dp). */
    private View actionBar() {
        final int st = QuickLogic.state(sel);
        final boolean inApp = st == QuickLogic.S_ENTERED || (!Meters.isOffApp(sel) && sel.status != Meters.NODATA);
        LinearLayout acts = new LinearLayout(getContext());
        acts.setOrientation(HORIZONTAL);
        final boolean ask = confirmLower || confirmAnom;
        TextView save = button(ask ? "Confirmer" : "Enregistrer",
                ask ? cAmber : (inApp ? cCard : cGreen),
                ask ? 0xFFFFFFFF : (inApp ? cText : 0xFFFFFFFF), 12,
                new Runnable() {
                    @Override
                    public void run() {
                        save();
                    }
                });
        if ((inApp || st == QuickLogic.S_ENTERED) && !ask) {
            GradientDrawable sg = shape(cCard, 12);
            sg.setStroke(dp(1.5f), cEdge());
            save.setBackground(sg);
        }
        if (st != QuickLogic.S_CLOSED) acts.addView(save, w(0, -1, 1f));
        else acts.addView(new View(getContext()), w(0, -1, 1f));
        final String key = sel.key;
        final boolean glowApp = inApp || st == QuickLogic.S_ENTERED;
        final Meters.Row rr = sel;
        int np = 0;
        for (String ph : rr.photos.split(";")) if (ph.trim().toLowerCase().endsWith(".jpg")) np++;
        LinearLayout.LayoutParams cl = w(dp(40), -1, 0f);
        cl.setMargins(dp(3), 0, 0, 0);
        acts.addView(iconBtn(OptUi.CAMERA, "Photo", cCard, cText, np, new Runnable() {
            @Override
            public void run() {
                host.photo(rr);
            }
        }), cl);
        LinearLayout.LayoutParams rl = w(dp(40), -1, 0f);
        rl.setMargins(dp(3), 0, 0, 0);
        acts.addView(iconBtn(OptUi.ARROWUR, "RV2", VIOLET, 0xFFFFFFFF, 0, new Runnable() {
            @Override
            public void run() {
                host.rv2(rr, null);
            }
        }), rl);
        LinearLayout.LayoutParams ol = w(dp(40), -1, 0f);
        ol.setMargins(dp(3), 0, 0, 0);
        View open = iconBtn(OptUi.EXT, "App", glowApp ? 0xFF1DB954 : cCard, glowApp ? 0xFFFFFFFF : cText, 0,
                new Runnable() {
                    @Override
                    public void run() {
                        host.openInApp(key);
                    }
                });
        acts.addView(open, ol);
        if (glowApp) glow(open, true);
        return acts;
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
        if (c == QuickLogic.OK && !confirmAnom) {
            ConsoStats.Result cs = stats(sel, nb.toString());
            if (cs != null && cs.valueAnomaly()) {
                confirmAnom = true;   // montrer l'analyse avant d'enregistrer
                rebuild();
                host.analyse(sel, nb.toString());
                return;
            }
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
                TextView t = button(k.equals("_") ? "\u2423" : k, bg, cText, letters ? 16 : 24, new Runnable() {
                    @Override
                    public void run() {
                        press(k);
                    }
                });
                LinearLayout.LayoutParams lp = w(0, -1, 1f);
                lp.setMargins(dp(1), dp(1), dp(1), dp(1));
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
        confirmAnom = false;
        rebuild();
    }
}
