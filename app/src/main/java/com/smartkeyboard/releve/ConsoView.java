package com.smartkeyboard.releve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

/** Carte d'analyse de consommation d'un compteur (utilisee dans le clavier et dans le tableau). Lecture seule. */
final class ConsoView extends LinearLayout {
    private final float d;
    private final Meters.Row r;
    private final String typed;
    private final int bg, card, ink, dim, line, bar, barCur, high, low, neg;
    private final boolean light;
    private final LinearLayout body;

    ConsoView(Context c, Meters.Row row, String typedIdx, boolean lightTheme, final Runnable close) {
        super(c);
        r = row;
        typed = typedIdx;
        light = lightTheme;
        d = c.getResources().getDisplayMetrics().density;
        bg = light ? 0xFFEEF1F6 : 0xFF141519;
        card = light ? 0xFFFFFFFF : 0xFF22242A;
        ink = light ? 0xFF12141A : 0xFFF2F3F6;
        dim = light ? 0xFF5F6779 : 0xFF9BA2B4;
        line = light ? 0xFFE0E4EC : 0xFF343842;
        bar = light ? 0xFF2A78D6 : 0xFF3987E5;
        barCur = light ? 0xFF0B1F4D : 0xFFDCE7FF;
        high = light ? 0xFFC2620A : 0xFFF0A040;
        low = light ? 0xFF6D4AD1 : 0xFFA58BF5;
        neg = light ? 0xFFC62828 : 0xFFF0666B;
        setOrientation(VERTICAL);
        setBackgroundColor(bg);

        LinearLayout head = row();
        head.setPadding(dp(14), dp(8), dp(8), dp(8));
        head.setBackgroundColor(card);
        LinearLayout id = column();
        TextView num = tv(r.compteur, 24, ink, true);
        num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        id.addView(num);
        String sub = join(Meters.nameOf(r), r.contrat.isEmpty() ? "" : "Contrat " + r.contrat, Meters.tourneeOf(r));
        if (!sub.isEmpty()) id.addView(tv(sub, 11, dim, false));
        String ad = Meters.addressOf(r);
        if (!ad.isEmpty()) id.addView(tv(ad, 11, dim, false));
        head.addView(id, new LayoutParams(0, -2, 1f));
        TextView x = tv("\u2715", 18, ink, true);
        x.setGravity(Gravity.CENTER);
        x.setBackground(shape(bg, 20));
        x.setContentDescription("Fermer l'analyse");
        x.setOnClickListener(v -> close.run());
        head.addView(x, new LayoutParams(dp(40), dp(40)));
        addView(head, new LayoutParams(-1, -2));

        ScrollView sv = new ScrollView(c);
        body = column();
        body.setPadding(dp(10), dp(8), dp(10), dp(20));
        sv.addView(body, new ScrollView.LayoutParams(-1, -2));
        addView(sv, new LayoutParams(-1, 0, 1f));

        fill(ConsoStats.compute(r, typed, null));
        // les cycles archives sont lus en arriere-plan: la carte s'affiche tout de suite
        final File dir = new File(c.getApplicationContext().getFilesDir(), "archive");
        final String key = r.key;
        new Thread(() -> {
            try {
                final ArrayList<ConsoStats.Arch> a = ConsoStats.readArchive(dir, key);
                if (!a.isEmpty()) post(() -> fill(ConsoStats.compute(r, typed, a)));
            } catch (Throwable ignored) {
            }
        }).start();
    }

    // ---------------------------------------------------------------- contenu

    private void fill(ConsoStats.Result s) {
        body.removeAllViews();
        verdict(s);
        tiles(s);
        if (s.periods.isEmpty()) {
            note("Aucun historique mensuel pour ce compteur dans les donn\u00E9es enregistr\u00E9es. "
                    + "Ni moyenne ni graphique ne sont calcul\u00E9s.");
            footnotes(s);
            return;
        }
        chart(s);
        history(s);
        footnotes(s);
    }

    private void verdict(ConsoStats.Result s) {
        String title;
        String why = "";
        int col;
        if (s.currentFlag == ConsoStats.NEGATIVE) {
            title = "\u26A0 Index inf\u00E9rieur \u00E0 l'ancien";
            why = "Nouveau " + num(s.newIndex) + " < ancien " + num(s.oldIndex);
            col = neg;
        } else if (s.currentFlag == ConsoStats.HIGH || s.appAlert) {
            title = "\u25B2 Consommation anormalement \u00E9lev\u00E9e";
            col = high;
        } else if (s.currentFlag == ConsoStats.LOW) {
            title = "\u25BC Consommation anormalement basse";
            col = low;
        } else if (!s.fieldAnomaly.isEmpty()) {
            title = "\u26A0 Anomalie signal\u00E9e";
            col = high;
        } else if (Double.isNaN(s.current)) {
            title = "Pas encore de nouvel index";
            col = dim;
        } else if (!s.hasAverage) {
            title = "Historique insuffisant pour juger";
            col = dim;
        } else {
            title = "\u2713 Dans les habitudes du compteur";
            col = light ? 0xFF17803F : 0xFF3FBF7A;
        }
        LinearLayout b = card();
        GradientDrawable g = shape(card, 14);
        g.setStroke(dp(2), col);
        b.setBackground(g);
        b.addView(tv(title, 15, col, true));
        if (!why.isEmpty()) b.addView(tv(why, 12, ink, false));
        if (!s.fieldAnomaly.isEmpty()) b.addView(tv("Anomalie : " + s.fieldAnomaly, 12, ink, false));
    }

    private void tiles(ConsoStats.Result s) {
        LinearLayout t = row();
        String curSub = !Double.isNaN(s.current) ? "index " + num(s.oldIndex) + " \u2192 " + num(s.newIndex)
                : (Double.isNaN(s.oldIndex) ? "ancien index inconnu" : "ancien index " + num(s.oldIndex));
        tile(t, "ACTUEL", Double.isNaN(s.current) ? "\u2014" : num(s.current), curSub, ink);
        tile(t, "MOYENNE / MOIS", s.hasAverage ? num(s.average) : "\u2014",
                s.hasAverage ? s.coveredMonths + " mois" : "donn\u00E9es insuffisantes", ink);
        boolean dev = !Double.isNaN(s.deviation);
        int dc = s.currentFlag == ConsoStats.HIGH ? high : s.currentFlag == ConsoStats.LOW ? low : ink;
        tile(t, "\u00C9CART", dev ? signed(s.deviation) : "\u2014",
                !dev ? "non calculable" : (Double.isNaN(s.percent) ? "moyenne nulle" : signed(s.percent) + " %"), dc);
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        body.addView(t, lp);
        if (s.hasAverage) {
            note("Moyenne = " + num(s.totalCons) + " consomm\u00E9s sur " + s.coveredMonths + " mois ("
                    + s.validPeriods + " p\u00E9riodes, " + s.points.size() + " relev\u00E9s). M\u00E9diane : "
                    + num(s.median) + ". L'\u00E9cart compare le relev\u00E9 actuel \u00E0 un mois moyen.");
        } else if (!s.periods.isEmpty()) {
            note("Moyenne non calcul\u00E9e : il faut au moins " + ConsoStats.MIN_PERIODS + " p\u00E9riodes valides, "
                    + s.validPeriods + " disponible(s).");
        }
    }

    private void tile(LinearLayout parent, String label, String value, String sub, int color) {
        LinearLayout c = column();
        c.setPadding(dp(8), dp(8), dp(8), dp(8));
        c.setBackground(shape(card, 12));
        c.addView(tv(label, 9, dim, true));
        QuickPanel.FitTv v = new QuickPanel.FitTv(getContext(), 24, 12);
        v.setText(value);
        v.setTextColor(color);
        v.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        c.addView(v, new LayoutParams(-1, -2));
        c.addView(tv(sub, 10, dim, false));
        LayoutParams lp = new LayoutParams(0, -1, 1f);
        if (parent.getChildCount() > 0) lp.leftMargin = dp(6);
        parent.addView(c, lp);
    }

    private void chart(ConsoStats.Result s) {
        LinearLayout c = card();
        c.addView(tv("Consommation par mois", 13, ink, true));
        final TextView info = tv("Touchez une barre pour le d\u00E9tail", 11, dim, false);
        c.addView(info);
        final Chart ch = new Chart(getContext(), s, info);
        final HorizontalScrollView hs = new HorizontalScrollView(getContext()) {
            private boolean placed;

            @Override
            protected void onLayout(boolean changed, int l, int t, int rr, int b) {
                super.onLayout(changed, l, t, rr, b);
                if (!placed) {
                    placed = true;
                    scrollTo(ch.getWidth(), 0); // les mois recents d'abord
                }
            }
        };
        hs.setFillViewport(true);
        hs.addView(ch, new android.widget.FrameLayout.LayoutParams(-2, dp(180)));
        c.addView(hs, new LayoutParams(-1, dp(180)));
        String legend = "\u25A0 normal   \u25B2 \u00E9lev\u00E9   \u25BC bas";
        if (s.hasAverage) legend += "   - - moyenne";
        if (!Double.isNaN(s.current)) legend += "   \u25A1 relev\u00E9 actuel";
        c.addView(tv(legend, 10, dim, false));
    }

    private void history(ConsoStats.Result s) {
        LinearLayout c = card();
        c.addView(tv("Historique complet (" + s.periods.size() + " p\u00E9riodes)", 13, ink, true));
        for (int i = s.periods.size() - 1; i >= 0; i--) {
            ConsoStats.Period p = s.periods.get(i);
            View sep = new View(getContext());
            sep.setBackgroundColor(line);
            LayoutParams sl = new LayoutParams(-1, 1);
            sl.setMargins(0, dp(6), 0, dp(6));
            c.addView(sep, sl);
            LinearLayout l = row();
            l.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left = column();
            left.addView(tv(monthLabel(p), 13, ink, true));
            left.addView(tv("index " + num(p.from) + " \u2192 " + num(p.to)
                    + (p.months > 1 ? " \u00B7 " + p.months + " mois" : ""), 10, dim, false));
            l.addView(left, new LayoutParams(0, -2, 1f));
            LinearLayout right = column();
            right.setGravity(Gravity.END);
            int col = !p.valid ? neg : p.flag == ConsoStats.HIGH ? high : p.flag == ConsoStats.LOW ? low : ink;
            TextView v = tv(!p.valid ? "index en baisse"
                    : (p.flag == ConsoStats.HIGH ? "\u25B2 " : p.flag == ConsoStats.LOW ? "\u25BC " : "") + num(p.monthly)
                    + (p.months > 1 ? " /mois" : ""), p.valid ? 16 : 11, col, true);
            v.setGravity(Gravity.END);
            right.addView(v);
            if (p.valid && s.hasAverage) {
                double dv = p.monthly - s.average;
                TextView e = tv(signed(dv) + (s.average > 0 ? " (" + signed(dv / s.average * 100) + " %)" : ""), 10, dim, false);
                e.setGravity(Gravity.END);
                right.addView(e);
            }
            l.addView(right, new LayoutParams(-2, -2));
            c.addView(l);
        }
    }

    private void footnotes(ConsoStats.Result s) {
        StringBuilder b = new StringBuilder();
        if (s.gapPeriods > 0) b.append("Mois manquants : la consommation de ")
                .append(s.gapPeriods).append(" p\u00E9riode(s) est r\u00E9partie sur les mois couverts. ");
        if (s.invalidPeriods > 0) b.append(s.invalidPeriods)
                .append(" p\u00E9riode(s) avec index en baisse exclue(s) de la moyenne. ");
        if (s.fromArchive > 0) b.append(s.fromArchive).append(" relev\u00E9(s) repris des cycles archiv\u00E9s. ");
        if (!s.periods.isEmpty()) b.append("L'historique du fichier import\u00E9 indique les mois sans l'ann\u00E9e.");
        if (b.length() > 0) note(b.toString().trim());
    }

    private static String monthLabel(ConsoStats.Period p) {
        return Smart.monthName(p.month) + (p.year > 0 ? " " + p.year : "");
    }

    // ---------------------------------------------------------------- graphique

    /** Barres par periode (consommation mensuelle), ligne de moyenne, releve actuel en contour. */
    private final class Chart extends View {
        private final ConsoStats.Result s;
        private final TextView info;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int n;
        private int sel = -1;

        Chart(Context c, ConsoStats.Result s, TextView info) {
            super(c);
            this.s = s;
            this.info = info;
            n = s.periods.size() + (Double.isNaN(s.current) ? 0 : 1);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int need = n * dp(36);
            setMeasuredDimension(Math.max(need, MeasureSpec.getSize(w)), MeasureSpec.getSize(h));
        }

        private float slot() {
            return Math.min(getWidth() / (float) Math.max(1, n), dp(56));
        }

        @Override
        protected void onDraw(Canvas cv) {
            double max = 1;
            for (ConsoStats.Period q : s.periods) if (q.valid) max = Math.max(max, q.monthly);
            if (!Double.isNaN(s.current)) max = Math.max(max, s.current);
            float top = dp(20), base = getHeight() - dp(22), h = base - top, w = slot();
            p.setStyle(Paint.Style.FILL);
            p.setColor(line);
            cv.drawRect(0, base, getWidth(), base + dp(1), p);
            for (int i = 0; i < n; i++) {
                boolean cur = i >= s.periods.size();
                ConsoStats.Period q = cur ? null : s.periods.get(i);
                float cx = w * i + w / 2;
                p.setPathEffect(null);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(dp(10));
                p.setTypeface(Typeface.DEFAULT);
                p.setStyle(Paint.Style.FILL);
                p.setColor(cur || i == sel ? ink : dim);
                String m = cur ? "Actuel" : Smart.monthName(q.month);
                if (!cur) m = m.substring(0, Math.min(4, m.length()));
                cv.drawText(m, cx, base + dp(14), p);
                if (!cur && !q.valid) {
                    p.setColor(neg);
                    p.setTextSize(dp(14));
                    cv.drawText("\u00D7", cx, base - dp(5), p);
                    continue;
                }
                double v = cur ? Math.max(0, s.current) : q.monthly;
                int flag = cur ? s.currentFlag : q.flag;
                int col = flag == ConsoStats.HIGH ? high : flag == ConsoStats.LOW ? low : flag == ConsoStats.NEGATIVE ? neg
                        : (cur ? barCur : bar);
                float y = base - (float) (v / max) * h;
                if (base - y < dp(2)) y = base - dp(2);
                float bw = Math.min(w - dp(8), dp(28));
                RectF rc = new RectF(cx - bw / 2, y, cx + bw / 2, base);
                float rad = Math.min(dp(4), (base - y) / 2);
                Path path = new Path();
                path.addRoundRect(rc, new float[]{rad, rad, rad, rad, 0, 0, 0, 0}, Path.Direction.CW);
                p.setColor(col);
                if (cur) {
                    p.setAlpha(60);
                    cv.drawPath(path, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setColor(col);
                    cv.drawPath(path, p);
                    p.setStyle(Paint.Style.FILL);
                } else {
                    cv.drawPath(path, p);
                }
                // valeurs seulement sur les barres utiles: actuel, inhabituelles, selection, ou petit historique
                if (cur || flag != ConsoStats.NONE || i == sel || n <= 8) {
                    p.setColor(ink);
                    p.setTextSize(dp(11));
                    p.setTypeface(Typeface.DEFAULT_BOLD);
                    cv.drawText((flag == ConsoStats.HIGH ? "\u25B2" : flag == ConsoStats.LOW ? "\u25BC" : "")
                            + (cur ? num(s.current) : num(v)), cx, y - dp(5), p);
                }
            }
            if (s.hasAverage) {
                float y = base - (float) (s.average / max) * h;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.5f));
                p.setColor(ink);
                p.setAlpha(150);
                p.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(4)}, 0));
                Path ln = new Path();
                ln.moveTo(0, y);
                ln.lineTo(getWidth(), y);
                cv.drawPath(ln, p);
                p.setPathEffect(null);
                p.setAlpha(255);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return false;
            int i = (int) (e.getX() / slot());
            if (i < 0 || i >= n) return true;
            sel = i;
            if (i >= s.periods.size()) {
                info.setText("Relev\u00E9 actuel : " + num(s.current) + " (index " + num(s.oldIndex) + " \u2192 "
                        + num(s.newIndex) + ")");
            } else {
                ConsoStats.Period q = s.periods.get(i);
                info.setText(monthLabel(q) + " : " + (q.valid ? num(q.monthly) + " /mois" : "index en baisse")
                        + " (index " + num(q.from) + " \u2192 " + num(q.to) + ")");
            }
            info.setTextColor(ink);
            performClick();
            invalidate();
            return true;
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }
    }

    // ---------------------------------------------------------------- petits outils

    private int dp(float v) {
        return Math.round(v * d);
    }

    private static String num(double v) {
        if (Double.isNaN(v)) return "\u2014";
        if (Math.abs(v - Math.rint(v)) < 0.05) return String.valueOf(Math.round(v));
        return String.format(Locale.FRANCE, "%.1f", v);
    }

    private static String signed(double v) {
        String s = num(Math.abs(v));
        return s.equals("0") ? "0" : (v > 0 ? "+" : "\u2212") + s;
    }

    private static String join(String... a) {
        StringBuilder b = new StringBuilder();
        for (String x : a) {
            if (x == null || x.isEmpty()) continue;
            if (b.length() > 0) b.append(" \u00B7 ");
            b.append(x);
        }
        return b.toString();
    }

    private GradientDrawable shape(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return t;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(HORIZONTAL);
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(VERTICAL);
        return l;
    }

    /** Ajoute une carte au contenu et la retourne. */
    private LinearLayout card() {
        LinearLayout c = column();
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        c.setBackground(shape(card, 14));
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        body.addView(c, lp);
        return c;
    }

    private void note(String s) {
        TextView t = tv(s, 11, dim, false);
        t.setPadding(dp(4), dp(6), dp(4), 0);
        body.addView(t);
    }
}
