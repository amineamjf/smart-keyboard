package com.smartkeyboard.releve;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.provider.MediaStore;

import java.util.List;

/**
 * Test de Smart Photo Bridge sans l'application d'origine: lance une demande de photo standard
 * (ACTION_IMAGE_CAPTURE) comme le ferait n'importe quelle application et montre ce qui repond.
 */
public class BridgeTestActivity extends Activity {
    private static final int REQ = 91;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent cap = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        StringBuilder sb = new StringBuilder();
        try {
            List<ResolveInfo> l = getPackageManager().queryIntentActivities(cap, PackageManager.MATCH_DEFAULT_ONLY);
            sb.append("Applications qui répondent à une demande de photo:\n");
            for (ResolveInfo ri : l) sb.append(" • ").append(ri.activityInfo.packageName).append('\n');
            try {
                android.content.ComponentName cn = new android.content.ComponentName(this, PhotoBridgeActivity.class);
                int st = getPackageManager().getComponentEnabledSetting(cn);
                Intent own = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).setPackage(getPackageName());
                List<ResolveInfo> mine = getPackageManager().queryIntentActivities(own, 0);
                List<ResolveInfo> mineDef = getPackageManager().queryIntentActivities(own, PackageManager.MATCH_DEFAULT_ONLY);
                sb.append("\nPont: etat=").append(st).append(" (1=actif, 0=defaut manifeste=inactif, 2=desactive)")
                        .append(", repond avec filtre complet=").append(mine.size())
                        .append(", avec categorie standard=").append(mineDef.size()).append('\n');
            } catch (Throwable t) {
                sb.append("\nPont: verification impossible (").append(t.getMessage()).append(")\n");
            }
            ResolveInfo d = getPackageManager().resolveActivity(cap, PackageManager.MATCH_DEFAULT_ONLY);
            sb.append("\nChoix du système: ").append(d == null ? "?" : d.activityInfo.packageName)
                    .append("\n(\"android\" = liste de choix affichée)");
        } catch (Throwable t) {
            sb.append("Liste indisponible: ").append(t.getMessage());
        }
        PhotoLog.add(this, "TEST -> " + sb.toString().replace('\n', ' '));
        info = sb.toString();
        try {
            startActivityForResult(cap, REQ);
        } catch (Throwable t) {
            show("Impossible de lancer: " + t.getMessage());
        }
    }

    private String info = "";

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ + 1) {
            PhotoLog.add(this, "TEST direct du pont: " + (res == RESULT_OK ? "photo recue" : "annule"));
            show((res == RESULT_OK ? "Le pont fonctionne: photo re\u00E7ue." : "Pont ferm\u00E9 sans photo.") + "\n\n" + info);
            return;
        }
        String r = res == RESULT_OK ? "RESULTAT: photo reçue"
                + (data != null && data.getExtras() != null && data.getExtras().get("data") instanceof Bitmap ? " (miniature)" : "")
                : "RESULTAT: annulé";
        PhotoLog.add(this, "TEST " + r);
        show(r + "\n\n" + info);
    }

    private void show(String m) {
        new AlertDialog.Builder(this).setTitle("Test du pont photo").setMessage(m)
                .setPositiveButton("Fermer", (d, w) -> finish())
                .setNeutralButton("Ouvrir le pont (test direct)", (d, w) -> {
                    try {
                        Intent in = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        in.setClassName(getPackageName(), PhotoBridgeActivity.class.getName());
                        startActivityForResult(in, REQ + 1);
                    } catch (Throwable t) {
                        PhotoLog.add(this, "TEST direct impossible: " + t.getMessage());
                        finish();
                    }
                })
                .setOnCancelListener(d -> finish()).show();
    }
}
