package com.smartkeyboard.releve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** Jauge verticale en capsule: progression de la tournee (lus / total), remplie du bas vers le haut. */
final class TourGauge extends View {
    private int done = 0, total = 0;
    private String tour = "";
    private int cCard = 0xFFFFFFFF, cEdge = 0xFFB9C3D6, cTx = 0xFF0F1A33, cMut = 0xFF3F4B66, cBlue = 0xFF2F6BFF, cGreen = 0xFF1FA34A;
    private boolean alert = false;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    TourGauge(Context c) {
        super(c);
    }

    void colors(int card, int edge, int tx, int mut, int blue, int green) {
        cCard = card;
        cEdge = edge;
        cTx = tx;
        cMut = mut;
        cBlue = blue;
        cGreen = green;
        invalidate();
    }

    void set(int d, int t, String name, boolean al) {
        if (d == done && t == total && al == alert && (name == null ? "" : name).equals(tour)) return;
        done = d;
        total = t;
        tour = name == null ? "" : name;
        alert = al;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        r.set(0, 0, w, h);
        p.setStyle(Paint.Style.FILL);
        p.setColor(alert ? 0xFFFFE0B3 : cCard);
        c.drawRoundRect(r, w / 2, w / 2, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        p.setColor(alert ? 0xFFF59E0B : cEdge);
        r.set(0.75f * d, 0.75f * d, w - 0.75f * d, h - 0.75f * d);
        c.drawRoundRect(r, w / 2, w / 2, p);
        p.setStyle(Paint.Style.FILL);
        float tw = 8 * d;
        float tx = (w - tw) / 2;
        float topPad = 20 * d, botPad = 20 * d;
        float ty0 = topPad, ty1 = h - botPad;
        if (total <= 0 || ty1 - ty0 < 20 * d) return;
        p.setColor(cEdge);
        r.set(tx, ty0, tx + tw, ty1);
        c.drawRoundRect(r, tw / 2, tw / 2, p);
        float frac = Math.max(0f, Math.min(1f, done / (float) total));
        if (frac > 0) {
            float fy = ty1 - (ty1 - ty0) * frac;
            p.setShader(new LinearGradient(0, ty1, 0, ty0, cBlue, cGreen, Shader.TileMode.CLAMP));
            r.set(tx, fy, tx + tw, ty1);
            c.drawRoundRect(r, tw / 2, tw / 2, p);
            p.setShader(null);
        }
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(10.5f * d);
        p.setColor(alert ? 0xFF4F2600 : cTx);
        c.drawText(String.valueOf(done), w / 2, 14 * d, p);
        p.setColor(alert ? 0xFF4F2600 : cMut);
        c.drawText(String.valueOf(total), w / 2, h - 7 * d, p);
        // nom de la tournee, ecrit verticalement au milieu de la capsule
        if (!tour.isEmpty() && ty1 - ty0 > 70 * d) {
            p.setTextSize(8.5f * d);
            p.setColor(alert ? 0xFF4F2600 : cMut);
            c.save();
            c.rotate(-90, w / 2, h / 2);
            // le texte est sur la piste: on le decale pour rester lisible sur le remplissage
            p.setColor(0xFFFFFFFF);
            p.setShadowLayer(2 * d, 0, 0, 0xCC000000);
            c.drawText(tour, w / 2, h / 2 + 3 * d, p);
            p.clearShadowLayer();
            c.restore();
        }
    }
}
