package com.smartkeyboard.releve;

import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Bouton STOP flottant, visible seulement pendant l'automatisation, a portee du pouce droit.
 * Deux touchers rapproches arretent tout; un seul ne fait rien. On peut le faire glisser.
 */
final class StopButton {
    private final ScanService service;
    private TextView view;
    private WindowManager.LayoutParams lp;
    private long lastTap = 0;

    StopButton(ScanService s) {
        service = s;
    }

    private WindowManager wm() {
        return (WindowManager) service.getSystemService(android.content.Context.WINDOW_SERVICE);
    }

    private DisplayMetrics screen() {
        DisplayMetrics d = new DisplayMetrics();
        wm().getDefaultDisplay().getRealMetrics(d);
        return d;
    }

    void show(boolean on) {
        try {
            if (on && view == null) add();
            else if (!on && view != null) {
                wm().removeView(view);
                view = null;
                lastTap = 0;
            }
        } catch (Throwable t) {
            view = null;
        }
    }

    private void add() {
        final DisplayMetrics d = screen();
        final int size = (int) (64 * d.density + 0.5f);
        TextView b = new TextView(service);
        b.setText("STOP\n2x");
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xE6D32F2F);
        b.setBackground(bg);
        lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        android.content.SharedPreferences sp = service.getSharedPreferences("cfg", 0);
        lp.x = clamp(sp.getInt("stopX", d.widthPixels - size), 0, d.widthPixels - size);
        lp.y = clampY(sp.getInt("stopY", (int) (d.heightPixels * 0.62f)), d);
        b.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragged = false;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (dragged || Math.hypot(dx, dy) > 24 * d.density) {
                        dragged = true;
                        lp.x = clamp(startX + (int) dx, 0, d.widthPixels - size);
                        lp.y = clampY(startY + (int) dy, d);
                        wm().updateViewLayout(v, lp);
                    }
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    if (dragged) {
                        service.getSharedPreferences("cfg", 0).edit().putInt("stopX", lp.x).putInt("stopY", lp.y).apply();
                        return true;
                    }
                    long now = SystemClock.uptimeMillis();
                    if (AutoPlan.doubleTap(lastTap, now)) {
                        lastTap = 0;
                        service.userStop("bouton STOP");
                        Toast.makeText(service, "Arr\u00EAt\u00E9", Toast.LENGTH_SHORT).show();
                    } else {
                        lastTap = now;
                    }
                }
                return true;
            }
        });
        wm().addView(b, lp);
        view = b;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Ni sur le bandeau du compteur (glissades), ni sur les boutons de l'appareil photo en bas. */
    private static int clampY(int y, DisplayMetrics d) {
        return clamp(y, (int) (d.heightPixels * 0.36f), (int) (d.heightPixels * 0.70f));
    }

    /**
     * Un geste de l'automatisation tomberait sur le bouton: il s'ecarte. Vrai = attendre un instant avant le geste.
     */
    boolean makeWay(float x, float y) {
        if (view == null || x < lp.x || x > lp.x + lp.width || y < lp.y || y > lp.y + lp.height) return false;
        DisplayMetrics d = screen();
        int other = y < d.heightPixels * 0.53f ? (int) (d.heightPixels * 0.70f) : (int) (d.heightPixels * 0.36f);
        lp.y = other;
        try {
            wm().updateViewLayout(view, lp);
        } catch (Throwable ignored) {
        }
        return true;
    }
}
