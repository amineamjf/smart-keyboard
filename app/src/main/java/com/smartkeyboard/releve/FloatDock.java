package com.smartkeyboard.releve;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Poignee discrete collee au bord gauche de l'ecran + eventail circulaire (Nouveau, Ancien, Estimation, Numero,
 * Client, Tout) + carte Client opaque et deplacable (nom, adresse, contrat, tournee). Fenetres de superposition du
 * service d'accessibilite, comme FloatCards. Tout est protege: en cas d'erreur rien n'apparait.
 */
final class FloatDock {
    private FloatDock() {
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean ticking = false;
    /** Vrai uniquement quand l'application d'origine est au premier plan (faux par defaut). */
    private static boolean inOriginal = false;
    private static View handle, fan, card;
    private static WindowManager.LayoutParams hlp, flp, clp;
    private static boolean fanOpen = false;
    private static long fanT = 0;
    private static String shownKey = null;
    private static Meters.Row curRow = null;
    private static final java.util.ArrayList<TextView> ITEMS = new java.util.ArrayList<>();
    private static TextView cName, cAddr, cChips;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private static int ci(Context c, String k, int def) {
        try {
            return prefs(c).getInt(k, def);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void setI(Context c, String k, int v) {
        try {
            prefs(c).edit().putInt(k, v).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Champs visibles de la carte Client: 1 nom, 2 adresse, 4 contrat, 8 tournee + avancement. */
    private static int fields(Context c) {
        return ci(c, "fd_f2", 3);
    }

    private static void rebuildCard(final ScanService s) {
        UI.post(() -> {
            try {
                removeCard(s);
                addCard(s);
            } catch (Throwable ignored) {
            }
        });
    }

    private static TextView small(Context c, String t, boolean on, final Runnable a) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(10);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        v.setTextColor(on ? 0xFFFFFFFF : 0xFFCFE0FF);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 10));
        g.setColor(on ? 0xFF2F6BFF : 0xFF1E2C55);
        v.setBackground(g);
        v.setClickable(true);
        v.setOnClickListener(x -> {
            try {
                a.run();
            } catch (Throwable ignored) {
            }
        });
        return v;
    }

    static boolean clientOn(Context c) {
        try {
            return prefs(c).getBoolean("fd_client", false);
        } catch (Throwable t) {
            return false;
        }
    }

    static void setClient(Context c, boolean on) {
        try {
            prefs(c).edit().putBoolean("fd_client", on).apply();
        } catch (Throwable ignored) {
        }
    }

    /** {lus, total} pour la tournee du compteur; {0,0} si inconnue. */
    static int[] progress(Meters.Row r) {
        try {
            if (r == null) return new int[]{0, 0};
            String tour = Meters.tourneeOf(r);
            if (tour == null || tour.isEmpty()) return new int[]{0, 0};
            int total = 0, done = 0;
            for (Meters.Row x : Meters.ROWS) {
                if (!tour.equals(Meters.tourneeOf(x))) continue;
                total++;
                if (!x.newIdx.isEmpty() || x.status == Meters.SENT) done++;
            }
            return new int[]{done, total};
        } catch (Throwable t) {
            return new int[]{0, 0};
        }
    }

    /** Appele par le bandeau a chaque affichage: le compteur courant alimente la carte Client. */
    static void onMeter(Meters.Row r) {
        curRow = r;
        UI.post(FloatDock::paintCard);
    }

    static void ensure() {
        if (ticking) return;
        ticking = true;
        UI.postDelayed(TICK, 400);
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            ticking = false;
            try {
                ScanService s = ScanService.instance;
                if (s != null) {
                    int front = s.originalAppFront();
                    if (front >= 0) inOriginal = front == 1; // -1 = inconnu: on garde l'etat precedent
                }
                boolean vis = s != null && !ScanService.autoRunning && inOriginal && !ScanService.screenHidden;
                if (vis) {
                    if (handle == null) addHandle(s);
                    if (clientOn(s) && card == null) addCard(s);
                    if (!clientOn(s) && card != null) removeCard(s);
                    if (fanOpen && System.currentTimeMillis() - fanT > 12000) closeFan(s);
                } else if (s != null) {
                    if (handle != null) removeHandle(s);
                    if (fan != null) closeFan(s);
                    if (card != null) removeCard(s);
                }
            } catch (Throwable ignored) {
            }
            ensure();
        }
    };

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static WindowManager wm(Context c) {
        return (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    private static WindowManager.LayoutParams params(int w, int h) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        return lp;
    }

    // ------------------------------------------------------------------ poignee

    private static final class HandleView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();

        HandleView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xE00B1226);
            r.set(-20 * d, 0, w, h);
            c.drawRoundRect(r, 14 * d, 14 * d, p);
            p.setColor(0xFF9FB4E8);
            for (int i = 0; i < 3; i++) c.drawCircle(w / 2 + d, h / 2 + (i - 1) * 7 * d + 8 * d, 1.6f * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f * d);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFFFFFFFF);
            float cx = w / 2 + d, cy = h / 2 - 12 * d;
            c.drawLine(cx - 2 * d, cy - 4 * d, cx + 2 * d, cy, p);
            c.drawLine(cx + 2 * d, cy, cx - 2 * d, cy + 4 * d, p);
        }
    }

    private static void addHandle(final ScanService s) {
        try {
            final WindowManager w = wm(s);
            final HandleView v = new HandleView(s);
            final WindowManager.LayoutParams lp = params(dp(s, 15), dp(s, 56));
            lp.x = 0;
            lp.y = prefs(s).getInt("fd_y", dp(s, 150));
            DisplayMetrics dm = new DisplayMetrics();
            w.getDefaultDisplay().getRealMetrics(dm);
            lp.y = Math.max(0, Math.min(lp.y, dm.heightPixels - dp(s, 80)));
            hlp = lp;
            v.setOnTouchListener(new View.OnTouchListener() {
                float ry;
                int sy;
                boolean moved;

                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    try {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                ry = e.getRawY();
                                sy = lp.y;
                                moved = false;
                                return true;
                            case MotionEvent.ACTION_MOVE: {
                                float dy = e.getRawY() - ry;
                                if (Math.abs(dy) > dp(s, 8)) moved = true;
                                if (moved) {
                                    DisplayMetrics m2 = new DisplayMetrics();
                                    w.getDefaultDisplay().getRealMetrics(m2);
                                    lp.y = Math.max(0, Math.min(m2.heightPixels - dp(s, 60), sy + (int) dy));
                                    w.updateViewLayout(view, lp);
                                    if (fan != null) closeFan(s);
                                }
                                return true;
                            }
                            case MotionEvent.ACTION_UP:
                                if (moved) prefs(s).edit().putInt("fd_y", lp.y).apply();
                                else if (fanOpen) closeFan(s);
                                else openFan(s);
                                return true;
                            default:
                                return true;
                        }
                    } catch (Throwable t) {
                        return true;
                    }
                }
            });
            w.addView(v, lp);
            handle = v;
        } catch (Throwable t) {
            handle = null;
        }
    }

    private static void removeHandle(ScanService s) {
        try {
            if (handle != null) wm(s).removeViewImmediate(handle);
        } catch (Throwable ignored) {
        }
        handle = null;
    }

    // ------------------------------------------------------------------ eventail

    private static final String[] LABELS = {"NOUVEAU", "ANCIEN", "ESTIM.", "N°", "CLIENT", "TOUT"};

    private static boolean itemActive(Context c, int i) {
        switch (i) {
            case 0:
                return FloatCards.active(c, 2);
            case 1:
                return FloatCards.active(c, 1);
            case 2:
                return FloatCards.active(c, 4);
            case 3:
                return FloatCards.numOn(c) && FloatCards.isOn(c);
            case 4:
                return clientOn(c);
            default:
                return FloatCards.isOn(c) && FloatCards.mode(c) == 7 && FloatCards.numOn(c) && clientOn(c);
        }
    }

    private static void itemClick(ScanService s, int i) {
        switch (i) {
            case 0:
                FloatCards.toggleBit(s, 2);
                break;
            case 1:
                FloatCards.toggleBit(s, 1);
                break;
            case 2:
                FloatCards.toggleBit(s, 4);
                break;
            case 3:
                if (!FloatCards.isOn(s)) FloatCards.toggle(s);
                FloatCards.setNumOn(s, !FloatCards.numOn(s));
                break;
            case 4:
                setClient(s, !clientOn(s));
                break;
            default: {
                boolean all = itemActive(s, 5);
                FloatCards.setAll(s, !all);
                setClient(s, !all);
            }
        }
        fanT = System.currentTimeMillis();
        paintFan(s);
        UI.post(() -> {
            try {
                ScanService ss = ScanService.instance;
                if (ss != null) {
                    if (clientOn(ss) && card == null) addCard(ss);
                    if (!clientOn(ss) && card != null) removeCard(ss);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private static void paintFan(Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        for (int i = 0; i < ITEMS.size(); i++) {
            boolean on = itemActive(c, i);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(on ? 0xFFDDF4E5 : 0xFFFFFFFF);
            g.setStroke((int) ((on ? 3 : 2) * d), on ? 0xFF1FA34A : 0xFFC3CCDD);
            ITEMS.get(i).setBackground(g);
            ITEMS.get(i).setTextColor(on ? 0xFF0A5A2A : 0xFF0F1A33);
        }
    }

    private static void openFan(final ScanService s) {
        try {
            final WindowManager w = wm(s);
            final int W = dp(s, 140), H = dp(s, 230);
            FrameLayout f = new FrameLayout(s);
            ITEMS.clear();
            final float ax = dp(s, 22), ay = H / 2f, R = dp(s, 88);
            int[] ang = {-80, -48, -16, 16, 48, 80};
            for (int i = 0; i < 6; i++) {
                final int idx = i;
                double th = Math.toRadians(ang[i]);
                TextView t = new TextView(s);
                t.setText(LABELS[i]);
                t.setTextSize(8.5f);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setGravity(Gravity.CENTER);
                t.setIncludeFontPadding(false);
                t.setClickable(true);
                t.setOnClickListener(v -> {
                    try {
                        itemClick(s, idx);
                    } catch (Throwable ignored) {
                    }
                });
                int sz = dp(s, 44);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sz, sz);
                lp.leftMargin = (int) (ax + R * Math.cos(th) - sz / 2f);
                lp.topMargin = (int) (ay + R * Math.sin(th) - sz / 2f);
                f.addView(t, lp);
                ITEMS.add(t);
            }
            TextView ball = new TextView(s);
            ball.setText("✕");
            ball.setTextSize(16);
            ball.setTypeface(Typeface.DEFAULT_BOLD);
            ball.setTextColor(0xFFFFFFFF);
            ball.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0xFF0B1226);
            ball.setBackground(bg);
            ball.setClickable(true);
            ball.setOnClickListener(v -> closeFan(s));
            int bs = dp(s, 46);
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(bs, bs);
            bl.leftMargin = (int) (ax - bs / 2f);
            bl.topMargin = (int) (ay - bs / 2f);
            f.addView(ball, bl);
            WindowManager.LayoutParams lp = params(W, H);
            lp.x = 0;
            lp.y = Math.max(0, hlp.y + dp(s, 28) - H / 2);
            flp = lp;
            w.addView(f, lp);
            fan = f;
            fanOpen = true;
            fanT = System.currentTimeMillis();
            paintFan(s);
        } catch (Throwable t) {
            fan = null;
            fanOpen = false;
        }
    }

    private static void closeFan(ScanService s) {
        try {
            if (fan != null) wm(s).removeViewImmediate(fan);
        } catch (Throwable ignored) {
        }
        fan = null;
        fanOpen = false;
        ITEMS.clear();
    }

    // ------------------------------------------------------------------ carte client

    private static final int[] BLUES = {0xFF3B82F6, 0xFF2563EB, 0xFF1D4ED8, 0xFF1E3A8A, 0xFF0F1F55};

    private static boolean chOn(Context c) {
        return ci(c, "fd_ch", 64) > 0;
    }

    private static int cardColor(Context c) {
        int lvl = Math.max(0, Math.min(BLUES.length - 1, ci(c, "fd_cd", 2)));
        int a = Math.max(15, Math.min(100, ci(c, "fd_ca", 70)));
        return (Math.round(a * 2.55f) << 24) | (BLUES[lvl] & 0xFFFFFF);
    }

    private static void addCard(final ScanService s) {
        try {
            final WindowManager w = wm(s);
            DisplayMetrics dm = new DisplayMetrics();
            w.getDefaultDisplay().getRealMetrics(dm);
            int cw = Math.max(dp(s, 120), Math.min(dp(s, ci(s, "fd_cw", 260)), (int) (dm.widthPixels * 0.98f)));
            final float sc = Math.max(0.6f, Math.min(1.8f, ci(s, "fd_cs", 100) / 100f));
            final boolean showSet = ci(s, "fd_cset", 0) == 1;
            final FrameLayout root = new FrameLayout(s);
            GradientDrawable g = new GradientDrawable();
            g.setColor(cardColor(s));
            g.setCornerRadius(dp(s, 14));
            root.setBackground(g);
            LinearLayout box = new LinearLayout(s);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(s, 11), dp(s, 6), dp(s, 22), dp(s, 7));
            root.addView(box, new FrameLayout.LayoutParams(-1, -2));
            cName = new TextView(s);
            cName.setTextSize(18 * sc);
            cName.setMaxLines(chOn(s) ? 3 : 2);
            cName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cName.setTypeface(Typeface.DEFAULT_BOLD);
            cName.setTextColor(0xFFFFFFFF);
            cName.setShadowLayer(2f, 0, 1f, 0x99000000);
            cName.setPadding(0, 0, dp(s, 14), 0);
            box.addView(cName, new LinearLayout.LayoutParams(-1, -2));
            cAddr = new TextView(s);
            cAddr.setTextSize(13 * sc);
            cAddr.setMaxLines(chOn(s) ? 8 : 3);
            cAddr.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cAddr.setTextColor(0xFFFFFFFF);
            cAddr.setShadowLayer(2f, 0, 1f, 0x99000000);
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
            al.topMargin = dp(s, 2);
            box.addView(cAddr, al);
            cChips = new TextView(s);
            cChips.setTextSize(10 * sc);
            cChips.setTypeface(Typeface.DEFAULT_BOLD);
            cChips.setTextColor(0xFFE0ECFF);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.topMargin = dp(s, 3);
            box.addView(cChips, cl);

            if (showSet) {
                final int f0 = fields(s);
                LinearLayout r1 = new LinearLayout(s);
                String[] fl = {"Nom", "Adresse", "Contrat", "Tourn\u00E9e"};
                for (int i = 0; i < 4; i++) {
                    final int bit = 1 << i;
                    TextView c1 = small(s, fl[i], (f0 & bit) != 0, () -> {
                        int nf = fields(s) ^ bit;
                        if (nf == 0) nf = bit;
                        setI(s, "fd_f2", nf);
                        rebuildCard(s);
                    });
                    LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(s, 24), 1f);
                    l1.rightMargin = dp(s, 3);
                    r1.addView(c1, l1);
                }
                LinearLayout.LayoutParams r1p = new LinearLayout.LayoutParams(-1, -2);
                r1p.topMargin = dp(s, 5);
                box.addView(r1, r1p);
                String[] bl = {"A\u2212", "A+", "Opac\u2212", "Opac+", "Clair", "Fonc\u00E9", "Haut. auto", "Masquer"};
                LinearLayout r2 = new LinearLayout(s);
                for (int i = 0; i < bl.length; i++) {
                    final int k = i;
                    if (i == 4) {
                        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                        rp.topMargin = dp(s, 4);
                        box.addView(r2, rp);
                        r2 = new LinearLayout(s);
                    }
                    TextView c2 = small(s, bl[i], false, () -> {
                        if (k == 0) setI(s, "fd_cs", Math.max(60, ci(s, "fd_cs", 100) - 10));
                        else if (k == 1) setI(s, "fd_cs", Math.min(180, ci(s, "fd_cs", 100) + 10));
                        else if (k == 2) setI(s, "fd_ca", Math.max(15, ci(s, "fd_ca", 70) - 10));
                        else if (k == 3) setI(s, "fd_ca", Math.min(100, ci(s, "fd_ca", 70) + 10));
                        else if (k == 4) setI(s, "fd_cd", Math.max(0, ci(s, "fd_cd", 2) - 1));
                        else if (k == 5) setI(s, "fd_cd", Math.min(BLUES.length - 1, ci(s, "fd_cd", 2) + 1));
                        else if (k == 6) setI(s, "fd_ch", 0);
                        else {
                            setClient(s, false);
                            removeCard(s);
                            return;
                        }
                        rebuildCard(s);
                    });
                    LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(s, 26), 1f);
                    l2.rightMargin = dp(s, 3);
                    r2.addView(c2, l2);
                }
                LinearLayout.LayoutParams rp2 = new LinearLayout.LayoutParams(-1, -2);
                rp2.topMargin = dp(s, 4);
                box.addView(r2, rp2);
            }

            // petit engrenage discret (coin haut droit)
            TextView gear = new TextView(s);
            gear.setText("\u2699");
            gear.setTextSize(13);
            gear.setTextColor(0xCCFFFFFF);
            gear.setGravity(Gravity.CENTER);
            gear.setClickable(true);
            gear.setOnClickListener(v -> {
                setI(s, "fd_cset", showSet ? 0 : 1);
                rebuildCard(s);
            });
            FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(dp(s, 24), dp(s, 24), Gravity.TOP | Gravity.END);
            gp.topMargin = dp(s, 1);
            gp.rightMargin = dp(s, 1);
            root.addView(gear, gp);

            final int chDp = ci(s, "fd_ch", 64);
            final WindowManager.LayoutParams lp = params(cw, chDp > 0 ? dp(s, chDp) : WindowManager.LayoutParams.WRAP_CONTENT);
            lp.x = prefs(s).getInt("fd_cx", dp(s, 22));
            lp.y = prefs(s).getInt("fd_cy", dp(s, 140));
            lp.x = Math.max(0, Math.min(lp.x, dm.widthPixels - cw));
            lp.y = Math.max(0, Math.min(lp.y, dm.heightPixels - dp(s, 80)));
            clp = lp;

            // poignee de largeur (bord droit): glisser pour etirer la carte
            View grip = new View(s) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas c) {
                    float d = getResources().getDisplayMetrics().density;
                    p.setColor(0xCCFFFFFF);
                    float cx = getWidth() / 2f, cy = getHeight() / 2f;
                    for (int i = -1; i <= 1; i++) c.drawCircle(cx, cy + i * 6 * d, 1.5f * d, p);
                }
            };
            grip.setOnTouchListener(new View.OnTouchListener() {
                float rx;
                int sw;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    try {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                rx = e.getRawX();
                                sw = root.getWidth();
                                return true;
                            case MotionEvent.ACTION_MOVE: {
                                DisplayMetrics m2 = new DisplayMetrics();
                                w.getDefaultDisplay().getRealMetrics(m2);
                                int nw = sw + (int) (e.getRawX() - rx);
                                nw = Math.max(dp(s, 120), Math.min(nw, m2.widthPixels - lp.x));
                                lp.width = nw;
                                w.updateViewLayout(root, lp);
                                return true;
                            }
                            case MotionEvent.ACTION_UP:
                            case MotionEvent.ACTION_CANCEL:
                                setI(s, "fd_cw", Math.round(lp.width / s.getResources().getDisplayMetrics().density));
                                return true;
                            default:
                                return true;
                        }
                    } catch (Throwable t) {
                        return true;
                    }
                }
            });
            root.addView(grip, new FrameLayout.LayoutParams(dp(s, 20), -1, Gravity.END));

            View vgrip = new View(s) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas c) {
                    float d = getResources().getDisplayMetrics().density;
                    p.setColor(0xCCFFFFFF);
                    float cx = getWidth() / 2f, cy = getHeight() / 2f;
                    for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * 6 * d, cy, 1.5f * d, p);
                }
            };
            vgrip.setOnTouchListener(new View.OnTouchListener() {
                float ry;
                int sh;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    try {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                ry = e.getRawY();
                                sh = root.getHeight();
                                return true;
                            case MotionEvent.ACTION_MOVE: {
                                DisplayMetrics m2 = new DisplayMetrics();
                                w.getDefaultDisplay().getRealMetrics(m2);
                                int nh = sh + (int) (e.getRawY() - ry);
                                nh = Math.max(dp(s, 36), Math.min(nh, (int) (m2.heightPixels * 0.8f)));
                                lp.height = nh;
                                w.updateViewLayout(root, lp);
                                return true;
                            }
                            case MotionEvent.ACTION_UP:
                            case MotionEvent.ACTION_CANCEL:
                                setI(s, "fd_ch", Math.round(lp.height / s.getResources().getDisplayMetrics().density));
                                return true;
                            default:
                                return true;
                        }
                    } catch (Throwable t) {
                        return true;
                    }
                }
            });
            root.addView(vgrip, new FrameLayout.LayoutParams(-1, dp(s, 16), Gravity.BOTTOM));

            root.setOnTouchListener(new View.OnTouchListener() {
                float rx, ry;
                int sx, sy;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    try {
                        switch (e.getActionMasked()) {
                            case MotionEvent.ACTION_DOWN:
                                rx = e.getRawX();
                                ry = e.getRawY();
                                sx = lp.x;
                                sy = lp.y;
                                return true;
                            case MotionEvent.ACTION_MOVE: {
                                DisplayMetrics m2 = new DisplayMetrics();
                                w.getDefaultDisplay().getRealMetrics(m2);
                                lp.x = Math.max(0, Math.min(m2.widthPixels - v.getWidth(), sx + (int) (e.getRawX() - rx)));
                                lp.y = Math.max(0, Math.min(m2.heightPixels - v.getHeight(), sy + (int) (e.getRawY() - ry)));
                                w.updateViewLayout(v, lp);
                                return true;
                            }
                            case MotionEvent.ACTION_UP:
                            case MotionEvent.ACTION_CANCEL:
                                prefs(s).edit().putInt("fd_cx", lp.x).putInt("fd_cy", lp.y).apply();
                                return true;
                            default:
                                return true;
                        }
                    } catch (Throwable t) {
                        return true;
                    }
                }
            });
            w.addView(root, lp);
            card = root;
            shownKey = null;
            paintCard();
        } catch (Throwable t) {
            card = null;
        }
    }

    private static void removeCard(ScanService s) {
        try {
            if (card != null) wm(s).removeViewImmediate(card);
        } catch (Throwable ignored) {
        }
        card = null;
        cName = null;
        cAddr = null;
        cChips = null;
    }

    private static String nz(String v) {
        return v == null ? "" : v.trim();
    }

    private static void paintCard() {
        try {
            if (card == null || cName == null) return;
            Meters.Row r = curRow;
            String key = r == null ? "" : r.key;
            if (key.equals(shownKey)) return;
            shownKey = key;
            if (r == null) {
                cName.setText("—");
                cAddr.setText("—");
                cChips.setText("");
                return;
            }
            int f = ci(card.getContext(), "fd_f2", 3);
            String nm = nz(Meters.nameOf(r)), ad = nz(Meters.addressOf(r));
            cName.setVisibility((f & 1) != 0 ? View.VISIBLE : View.GONE);
            cAddr.setVisibility((f & 2) != 0 ? View.VISIBLE : View.GONE);
            cName.setText(nm.isEmpty() ? "\u2014" : nm);
            cAddr.setText(ad.isEmpty() ? "\u2014" : "\uD83D\uDCCD " + ad);
            StringBuilder sb = new StringBuilder();
            String ct = nz(Meters.contractOf(r));
            if ((f & 4) != 0 && !ct.isEmpty()) sb.append("CONTRAT ").append(ct);
            if ((f & 8) != 0) {
                String tour = nz(Meters.tourneeOf(r));
                if (!tour.isEmpty()) sb.append(sb.length() > 0 ? "   \u2022   " : "").append(tour);
                int[] pr = progress(r);
                if (pr[1] > 0) sb.append(sb.length() > 0 ? "   \u2022   " : "").append(pr[0]).append(" / ").append(pr[1]);
            }
            cChips.setText(sb.toString());
            cChips.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
        } catch (Throwable ignored) {
        }
    }
}
