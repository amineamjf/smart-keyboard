package com.smartkeyboard.releve;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Petit journal des demandes de photo (diagnostic de Smart Photo Bridge), garde les 40 dernieres lignes. */
final class PhotoLog {
    private PhotoLog() {
    }

    static synchronized void add(Context c, String line) {
        try {
            SharedPreferences p = c.getApplicationContext().getSharedPreferences("pblog", Context.MODE_PRIVATE);
            String old = p.getString("log", "");
            String[] ls = old.isEmpty() ? new String[0] : old.split("\n");
            StringBuilder sb = new StringBuilder();
            int from = Math.max(0, ls.length - 39);
            for (int i = from; i < ls.length; i++) sb.append(ls[i]).append('\n');
            sb.append(new SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE).format(new Date())).append("  ").append(line);
            p.edit().putString("log", sb.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    static String read(Context c) {
        try {
            String s = c.getSharedPreferences("pblog", Context.MODE_PRIVATE).getString("log", "");
            return s.isEmpty() ? "(aucune demande de photo enregistree)" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static void clear(Context c) {
        try {
            c.getSharedPreferences("pblog", Context.MODE_PRIVATE).edit().remove("log").apply();
        } catch (Throwable ignored) {
        }
    }
}
