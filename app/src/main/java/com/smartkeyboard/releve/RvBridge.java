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

    /** Ouvre simplement Smart RV2. */
    static boolean openOnly(Context c) {
        try {
            Intent l = c.getPackageManager().getLaunchIntentForPackage(PKG);
            if (l == null) {
                Toast.makeText(c, "Smart RV 2 n'est pas install\u00E9", Toast.LENGTH_LONG).show();
                return false;
            }
            l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(l);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Ouvre RV2 sur un numero tape (compteur inconnu partout). */
    static boolean sendRaw(Context c, String meter) {
        Meters.Row r = new Meters.Row();
        r.compteur = meter == null ? "" : meter.trim();
        r.key = Meters.key(r.compteur);
        return send(c, r);
    }

    static boolean send(Context c, Meters.Row r) {
        try {
            if (r == null) return false;
            String[] g = null;
            try {
                g = Meters.gpsOf(r);
            } catch (Throwable ignored) {
            }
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
            // version de Smart RV 2 sans le pont: on ouvre quand meme l'application
            try {
                Intent l = c.getPackageManager().getLaunchIntentForPackage(PKG);
                if (l == null) {
                    Toast.makeText(c, "Smart RV 2 n'est pas install\u00E9", Toast.LENGTH_LONG).show();
                    return false;
                }
                l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(l);
                Toast.makeText(c, "Smart RV 2 ouvert. Installez la version avec le pont pour pr\u00E9remplir le compteur.", Toast.LENGTH_LONG).show();
                return true;
            } catch (Throwable t2) {
                Toast.makeText(c, "Impossible d'ouvrir Smart RV 2", Toast.LENGTH_LONG).show();
                return false;
            }
        }
    }
}
