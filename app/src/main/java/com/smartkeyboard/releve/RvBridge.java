package com.smartkeyboard.releve;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/** Pont vers Smart RV 2 (com.smartrv.app2): envoie un compteur absent de l'application d'origine pour en prendre la photo. */
final class RvBridge {
    static final String PKG = "com.smartrv.app2";

    private RvBridge() {
    }

    static boolean send(Context c, Meters.Row r) {
        try {
            if (r == null) return false;
            String[] g = Meters.gpsOf(r);
            Uri.Builder b = new Uri.Builder().scheme("smartrv").authority("kb").appendPath("new")
                    .appendQueryParameter("meter", r.compteur.isEmpty() ? r.key : r.compteur)
                    .appendQueryParameter("contract", r.contrat)
                    .appendQueryParameter("name", Meters.nameOf(r))
                    .appendQueryParameter("address", Meters.addressOf(r))
                    .appendQueryParameter("prev", r.oldIdx)
                    .appendQueryParameter("type", "EAU");
            if (g != null && g.length >= 2) b.appendQueryParameter("lat", g[0]).appendQueryParameter("lon", g[1]);
            Intent i = new Intent(Intent.ACTION_VIEW, b.build());
            i.setPackage(PKG);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            Toast.makeText(c, "Smart RV 2 introuvable ou pas encore mis à jour", Toast.LENGTH_LONG).show();
            return false;
        }
    }
}
