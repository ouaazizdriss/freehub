# ADR-0021 — Générer le contrat d'API pour la SPA

| Fiche | |
|---|---|
| Statut | Proposé — dépend d'ADR-0009 |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-INTEROP-04 |

## Contexte et problème

Décision D12 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Générer le contrat d'API pour la SPA (retenue)
- Types écrits à la main des deux côtés

## Décision

springdoc génère l'OpenAPI depuis les contrôleurs ; openapi-typescript génère les types de la SPA au build.

## Conséquences

- Positive : Front et back ne peuvent pas diverger sur les noms de champs ou les énumérations, principal coût de la sortie d'une base de code TypeScript unique.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Types écrits à la main des deux côtés : voir la raison de la décision ci-dessus.
