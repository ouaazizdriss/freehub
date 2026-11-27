# ADR-0013 — Appels pour les questions, événements pour les conséquences

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (appels entre modules E1 à E5 ; événements écoutés après commit par `notification`, E6) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-DISPO-04, ENF-INTEROP-04 |

## Contexte et problème

Décision D4 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Appels pour les questions, événements pour les conséquences (retenue)
- Tout en appels directs, ou tout en événements

## Décision

Un module appelle l'API d'un autre quand il a besoin d'une réponse pour continuer (taux du contrat, fériés). Il publie un événement quand d'autres modules doivent réagir (audit, e-mail).

## Conséquences

- Positive : L'émetteur ignore ses écouteurs : ajouter un webhook ou un flux ERP ne touche pas le code métier.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Tout en appels directs, ou tout en événements : voir la raison de la décision ci-dessus.
