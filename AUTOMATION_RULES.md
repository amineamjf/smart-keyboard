# Regles de protection de l'automatique

Reference: branche `reference/stable-2026-11-30` (commit 2ef2163), a ne jamais modifier. C'est un candidat:
seul l'utilisateur peut confirmer qu'elle etait saine sur le terrain.

## Obligatoire
1. Toute decision "traiter / sauter / arreter" se trouve dans `AutoRules.java`, jamais dans `ScanService`.
2. Aucun compteur n'est saute sans trace (statut et note), sauf: deja envoye, hors tournees choisies, non suspect en mode confirmation.
3. Apres un echec, un compteur avec anomalie ou annotation n'est jamais depasse (`AutoGuard`).
4. Toute correction d'un bug commence par un test qui le reproduit.
5. On ne modifie pas l'attente d'un test existant et on ne supprime pas de test sans l'accord ecrit de l'utilisateur.
6. Une branche = un seul changement. Pas de fusion ni de version finale sans tests verts ET essai sur telephone.

## Ce que les tests NE couvrent PAS
Les gestes sur l'application d'origine (listes, boutons, photo, cloture, passage d'ecran), le clavier et les fenetres
flottantes. Un build vert ne prouve rien sur ces points: essai sur telephone, avec le Journal technique.
La regle "trop tot" (desactivee par defaut) est encore dans `ScanService` et passe avant l'anomalie.
