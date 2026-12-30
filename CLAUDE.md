# Instructions

Avant de toucher a l automatique, lire et respecter AUTOMATION_RULES.md.
Ce fichier est la memoire du projet: toute session (quel que soit le compte) doit le lire en premier et le mettre a jour
quand l utilisateur donne une nouvelle consigne durable.

## Utilisateur
Releveur de compteurs au Maroc, ecrit en arabe. Repondre en arabe litteraire (fusha), chiffres latins, court, concret,
sans jargon de developpeur. Une seule question a la fois, de type oui/non, jamais de questions vagues ni techniques.
Donner le lien de telechargement complet et exact de chaque APK de test. Dire clairement ce qui n a PAS ete verifie sur
son telephone (les tests CI ne couvrent pas les gestes sur l application d origine).

## Consignes permanentes (ne jamais violer)
1. Ne rien casser, ne rien supprimer, ne rien desactiver. Corriger seulement ce qui est demande, rien de plus.
2. L automatique en groupe fonctionne bien (27-30/12): ne pas la modifier sauf demande explicite.
3. Ne pas changer les bases de donnees, les donnees utilisateur, ni l ordre des compteurs.
4. Pas de fusion dans main sans accord explicite. Ne jamais demander de desinstaller l application ni d effacer ses donnees.
5. Pas de navigation au hasard pour trouver le compteur suivant. Pas de fausse prise de photo.
6. Ne pas ajouter de boutons ni de reglages (il en a assez): privilegier un comportement fixe et correct.
7. Le temps sur le terrain est precieux: ne pas ajouter de risque a la version utilisee sur le terrain.
8. Nouvelle option = desactivee par defaut, sauf demande contraire de l utilisateur.
9. Smart RV2: ne toucher qu au pont (bridge) et a l apparence des photos.

## Decisions deja prises (30/12)
- Suivi de la base (a la main): apres chaque releve, retour a l ordre de la base (glissades proches, recherche sinon).
  Si le compteur attendu n est pas trouve en 10 s: arret du suivi, saisie a la main proposee, compteur non marque.
  Marque "absent de l application" seulement apres echec certain de la recherche.
- Seuil intelligent: seuil du compteur = max(minimum, facteur x habituel); sans historique (moins de 2 mois): seuil fixe
  (reglage "Seuil fixe"). Pas d arret en groupe par defaut (option "Hausse anormale en groupe", desactivee).
- A la main: Ok par clic direct, ressaisie directe dans le champ, J ai fini final sans attendre le clavier.
- Groupe: option "Affichage en groupe" (clavier masque, cartes flottantes), desactivee par defaut.

## A faire / en attente
- Compteur dans la base mais absent de l application d origine: proposer la saisie a la main (fait partiellement, voir ci-dessus).
- Eventuellement: limiter les glissades proches (5 s perdues dans la jauge du 30/12).
- Reecriture de l automatique en groupe avec RV2 comme poste de commande: reportee par l utilisateur.
- Conception des ecrans fiche client et reglages: reportee.
