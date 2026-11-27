# ADR-0019 — Chaque module possède ses endpoints

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (/api/{module} pour 10 modules ; audit n'expose que le canal service /api/internal/security-events) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-MAINT-01 |

## Contexte et problème

Décision D10 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Chaque module possède ses endpoints (retenue)
- Un module `web` central dépendant de tout

## Décision

Les contrôleurs vivent dans `internal.web` de chaque module, sous `/api/{module}`.

## Conséquences

- Positive : Une évolution fonctionnelle ne touche qu'un module ; les règles de sécurité sont déclarées à côté du code qu'elles protègent.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Un module `web` central dépendant de tout : voir la raison de la décision ci-dessus.
