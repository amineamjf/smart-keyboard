# Regles de protection de l'automatique

Reference: branche `reference/stable-2026-11-30` (commit 2ef2163), a ne jamais modifier. C'est un candidat:
seul l'utilisateur peut confirmer qu'elle etait saine sur le terrain.

## Obligatoire
1. Toute decision "traiter / sauter / arreter" se trouve dans `AutoRules.java`, jamais dans `ScanService`.
2. Aucun compteur n'est saute sans trace (statut et note), sauf: deja envoye, hors tournees choisies, non suspect en mode confirmation.
3. (Demande de l'utilisateur, 27/12) Aucun compteur n'arrete la passe: echec note dans le tableau, 2 nouveaux essais,
   puis compteur suivant (`AutoPlan`). Arrets restants: bouton Stop, application d'origine quittee plus de 60 s,
   5 recherches ratees d'affilee (avec Suivi base, un compteur "introuvable" ne compte pas), reglage "photo: arreter".
   Jamais de second envoi apres un toucher sur "Cloturer".
   Avec Suivi base: compteur proche = glissades (`SwipePlan`), compteur loin = recherche.
   Option "Auto par heure de lecture" (coupee par defaut, avec Suivi base): `TimeOrder`, tournee puis heure.
   (Demande de l utilisateur, 28/12) Automatique groupee: photo retouchee sans limite tant que l appareil est
   affiche (arret: bouton Stop); au demarrage, proposer le compteur apres le dernier envoye, echecs a la fin.
   Avant de partir: lire le journal du mois (`LogResume`): deja cloture = Envoye avec note; contrat complete
   seulement si index et heure ne laissent qu une possibilite.
   (Demande de l utilisateur, 28/12) Saisie a la main: pas d attente fixe entre les deux "J'ai fini", chaque etape
   attend seulement que l ecran soit pret. Ligne notee "cloture peut-etre envoyee": aucune passe automatique ne la
   traite (`AutoRules.maybeSent`), la note et l index restent. Reussite tardive reconnue pour tous les compteurs.
   (Demande de l utilisateur, 29/12) Jamais un index sur un autre compteur: chaque saisie verifie le compteur
   affiche. Valeur "(a confirmer)" (vue dans le champ, jamais validee) et ligne rapprochee par le nom seulement:
   aucune passe automatique ne l envoie. Photo: a la main, memes reprises qu en groupe; sans validation, pas d envoi.
   (Demande de l utilisateur, 29/12) Saisie a la main: un echec d envoi relance la saisie du meme index sur le
   meme compteur (5 reprises), y compris quand le message revient. Jamais si le compteur a change. En groupe: inchange.
   (Demande de l utilisateur, 29/12) Sens des glissades fixe: suivant = de droite a gauche. Jamais d inversion
   automatique.
   (Demande de l utilisateur, 29/12) A la main: clavier retenu pendant l envoi (`holdKeyboard`). Ecran eteint
   (bouton marche/arret) = arret de l automatisation.
   (Demande de l utilisateur, 29/12) Bouton STOP flottant (2 touchers) visible seulement pendant l automatisation.
   Envoi a la main interrompu par l utilisateur: valeur gardee "(a confirmer)".
4. Toute correction d'un bug commence par un test qui le reproduit.
5. On ne modifie pas l'attente d'un test existant et on ne supprime pas de test sans l'accord ecrit de l'utilisateur.
6. Une branche = un seul changement. Pas de fusion ni de version finale sans tests verts ET essai sur telephone.

## Ce que les tests NE couvrent PAS
Les gestes sur l'application d'origine (listes, boutons, photo, cloture, passage d'ecran), le clavier et les fenetres
flottantes. Un build vert ne prouve rien sur ces points: essai sur telephone, avec le Journal technique.
La regle "trop tot" (desactivee par defaut) est encore dans `ScanService` et passe avant l'anomalie.
