package com.smartkeyboard.releve;

import java.util.Set;

/**
 * POINT DE DECISION UNIQUE de l'automatique: que faire du compteur affiche (traiter, sauter, arreter).
 * Aucune dependance Android: tout est couvert par AutoRulesTest. Toute nouvelle regle de saut ou d'arret
 * s'ajoute ICI, avec son test, jamais dans ScanService. Voir AUTOMATION_RULES.md.
 */
final class AutoRules {
    private AutoRules() {
    }

    enum Kind {
        SKIP,          // passer au suivant
        STOP,          // arreter sur ce compteur
        ANOMALY,       // cloture avec anomalie
        ANNOTATION,    // annotation puis index
        INDEX          // index seul
    }

    /** Reglages de l'utilisateur au moment de la decision. */
    static final class Settings {
        boolean live, force;
        int photoMode;            // 0 = photo auto, 1 = sauter, 2 = arreter
        Set<String> skipAnoms;    // textes normalises
        long ceiling, maxDrop;
        boolean skipHigh;
        /** Option (desactivee par defaut): en groupe, s'arreter sur un compteur dont la hausse est anormale pour lui. */
        boolean stopAbnormal;
    }

    /** Seuil "hors limites" (historique du compteur). */
    interface Range {
        boolean out(Meters.Row r, long oldIdx, long newIdx);

        String describe(Meters.Row r);
    }

    static final class Decision {
        Kind kind;
        String why = "";     // texte du journal
        int mark = -1;       // statut a ecrire dans le tableau (-1: ligne inchangee)
        String note = "";    // note a ecrire avec le statut
        String value = "";   // index a saisir
        String review = "";  // envoye mais a verifier
    }

    private static Decision skip(String why) {
        Decision d = new Decision();
        d.kind = Kind.SKIP;
        d.why = why;
        return d;
    }

    private static Decision mark(Kind kind, int status, String note) {
        Decision d = new Decision();
        d.kind = kind;
        d.mark = status;
        d.note = note;
        return d;
    }

    /** Lignes a ne pas traiter du tout (avant toute lecture de l'ecran). null = continuer. */
    /** Trace laissee quand l'echec arrive apres le toucher sur "Cloturer". */
    static final String MAYBE_SENT = "A VERIFIER: cloture peut-etre envoyee";

    /** Cloture peut-etre deja partie et jamais confirmee: aucune passe automatique ne la renvoie. */
    static boolean maybeSent(Meters.Row r) {
        return r != null && r.status != Meters.SENT && r.note != null && r.note.contains(MAYBE_SENT);
    }

    /**
     * Valeur seulement vue dans le champ (jamais validee): elle peut etre incomplete ou effacee ensuite.
     * Elle reste dans le tableau, mais aucune passe automatique ne l'envoie.
     */
    static boolean unconfirmed(Meters.Row r) {
        return r != null && r.status != Meters.SENT && r.newIdx != null && !r.newIdx.isEmpty() && r.note != null
                && r.note.contains("saisi: " + r.newIdx + " (a confirmer)");
    }

    /** Envoi manuel rate depuis l'ecran d'un autre numero (rapproche par le nom): l'index n'est peut-etre pas le sien. */
    static final String OTHER_SCREEN = "index saisi sur l'ecran d'un autre numero";

    static boolean otherScreen(Meters.Row r) {
        return r != null && r.status != Meters.SENT && r.note != null && r.note.contains(OTHER_SCREEN);
    }

    /** Ligne que seule une decision de l'utilisateur peut debloquer. */
    static boolean held(Meters.Row r) {
        return maybeSent(r) || unconfirmed(r) || otherScreen(r);
    }

    /** Ecran rapproche d'une ligne par le seul nom: l'index de cette ligne n'est pas envoye; trace dans la note. */
    static Decision nameOnly(Meters.Row r, String screenId, boolean guessed, boolean single) {
        if (single || !guessed) return null;
        String why = "non envoye: ecran " + screenId + " rapproche par le nom seulement, a confirmer";
        if (!r.note.contains(why)) r.note = why + (r.note.isEmpty() ? "" : " | " + r.note);
        return skip(why);
    }

    /** Une nouvelle note ne doit pas effacer cette trace. */
    static String keepMaybeSent(Meters.Row r, String note) {
        return maybeSent(r) && !note.contains(MAYBE_SENT) ? note + " | " + MAYBE_SENT : note;
    }

    /** single: action demandee sur ce seul compteur, l'utilisateur est devant: on ne bloque pas. */
    static Decision excluded(Meters.Row r, boolean active, boolean force, boolean single) {
        if (!single && maybeSent(r)) return skip("cloture peut-etre envoyee: a verifier a la main, saute");
        if (!single && unconfirmed(r)) return skip("index " + r.newIdx + " jamais valide: a confirmer, saute");
        if (!single && otherScreen(r)) return skip(OTHER_SCREEN + ": a confirmer, saute");
        return excluded(r, active, force);
    }

    static Decision excluded(Meters.Row r, boolean active, boolean force) {
        if (!active) return skip("hors des tournees choisies, saute");
        if (r.status == Meters.SENT) return skip("deja envoye, saute");
        if (force && r.status != Meters.SUSPECT) return skip("pas suspect, saute");
        return null;
    }

    /** Smart RV2 envoie "Local inhabite" dans le champ anomalie: c'est une annotation. Vrai si la ligne a change. */
    static boolean normalize(Meters.Row r) {
        if (Meters.isInhabiteCode(r.anomaly) && Meters.noAnnotation(r.annotation)) {
            r.annotation = "LOCAL INHABITE";
            return true;
        }
        return false;
    }

    static boolean hasAnomaly(Meters.Row r) {
        return !Meters.noAnomaly(r.anomaly) && !Meters.isInhabiteCode(r.anomaly);
    }

    /** Decision pour une ligne non exclue, deja normalisee. */
    static Decision decide(Meters.Row r, Settings s, Range range) {
        String tag = ScanService.SKIP_TAG;
        if (hasAnomaly(r)) {
            if (s.photoMode == 0 && s.skipAnoms.contains(Meters.norm(r.anomaly))) {
                return mark(Kind.SKIP, Meters.PHOTO, tag + "anomalie choisie: " + r.anomaly);
            }
            if (s.photoMode == 1) return mark(Kind.SKIP, Meters.PHOTO, tag + "photo requise (anomalie " + r.anomaly + ")");
            if (s.photoMode == 2) {
                Decision d = new Decision();
                d.kind = Kind.STOP;
                d.why = "STOP: photo requise (mode arret)";
                return d;
            }
            if (!s.live) return mark(Kind.SKIP, Meters.SIM, "SIM: anomalie " + r.anomaly + " + photo + cloture");
            Decision d = new Decision();
            d.kind = Kind.ANOMALY;
            d.why = "anomalie: " + r.anomaly;
            return d;
        }
        boolean hasAnnot = !Meters.noAnnotation(r.annotation);
        String val = Meters.indexToSend(r);
        if (val.isEmpty()) return mark(Kind.SKIP, Meters.NODATA, tag + "pas de nouvel index");
        if (!val.matches("\\d{1,9}")) return mark(Kind.SKIP, Meters.SUSPECT, tag + "index invalide: " + val);
        String review = "";
        if (r.oldIdx.matches("\\d{1,9}")) {
            long o = Long.parseLong(r.oldIdx);
            long n = Long.parseLong(val);
            long diff = n - o;
            if (s.stopAbnormal && !s.force && range.out(r, o, n)) {
                // option facultative: hausse hors du seuil propre a ce compteur (minimum et habituel): on s'arrete sur lui
                Decision d = mark(Kind.STOP, Meters.SUSPECT, tag + "STOP hausse " + (diff >= 0 ? "+" : "") + diff
                        + " m3 anormale pour ce compteur (" + range.describe(r) + "), photo a prendre");
                d.why = "STOP: hausse " + (diff >= 0 ? "+" : "") + diff + " m3 anormale (" + range.describe(r) + ")";
                return d;
            }
            if (!s.force && s.ceiling > 0 && diff > s.ceiling) {
                // plafond fixe par l'utilisateur: rien n'est envoye, le compteur reste "a confirmer"
                return mark(Kind.SKIP, Meters.SUSPECT,
                        tag + "plafond: hausse +" + diff + " m3 (plafond " + s.ceiling + "), a confirmer");
            }
            if (!s.force && s.ceiling > 0 && range.out(r, o, n)) {
                // sous le plafond: on envoie quand meme, et on le signale dans le tableau pour verification
                review = (diff >= 0 ? "hausse +" : "baisse ") + diff + " m3 (" + range.describe(r) + ")";
            } else if (!s.force && s.ceiling <= 0 && s.skipHigh && range.out(r, o, n)) {
                return mark(Kind.SKIP, Meters.SUSPECT, tag + "ecart " + (n >= o ? "+" : "") + diff + " hors limites ("
                        + range.describe(r) + " / -" + s.maxDrop + "), a confirmer");
            }
        }
        Decision d;
        if (!s.live) {
            d = mark(Kind.SKIP, Meters.SIM, "SIM: enverrait " + val + (hasAnnot ? " + " + r.annotation : ""));
        } else {
            d = new Decision();
            d.kind = hasAnnot ? Kind.ANNOTATION : Kind.INDEX;
        }
        d.value = val;
        d.review = review;
        return d;
    }
}
