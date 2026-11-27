# ADR-0018 — Un module `reporting` en lecture seule

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E7 : module reporting sur les vues reporting_* de V13 et V15) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-PERF-01 |

## Contexte et problème

Décision D9 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Un module `reporting` en lecture seule (retenue)
- Composition d'API de modules

## Décision

Les tableaux de bord transverses lisent des vues SQL possédées par `reporting`, sans écriture ni entité.

## Conséquences

- Positive : Composer le tableau de bord depuis cinq API de modules ferait des appels N+1 et des jointures en mémoire ; les vues gardent une requête et rendent le couplage explicite.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Composition d'API de modules : voir la raison de la décision ci-dessus.
