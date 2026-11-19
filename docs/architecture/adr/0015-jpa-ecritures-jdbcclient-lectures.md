# ADR-0015 — Spring Data JPA pour les écritures, JdbcClient pour les lectures transverses

| Fiche | |
|---|---|
| Statut | Proposé — dépend d'ADR-0009 |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-PERF-01, ENF-PERF-03 |

## Contexte et problème

Décision D6 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Spring Data JPA pour les écritures, JdbcClient pour les lectures transverses (retenue)
- jOOQ partout (bonne option pour une équipe orientée SQL, ajoute de la génération de code)

## Décision

Les agrégats (CRA et ses jours) utilisent JPA avec `@Version`. Listes, file de validation et reporting utilisent `JdbcClient` avec du SQL et un mapping en records.

## Conséquences

- Positive : JPA apporte le verrou optimiste et la cascade ; le SQL écrit à la main garde les écrans de lecture rapides et prévisibles.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

jOOQ partout (bonne option pour une équipe orientée SQL, ajoute de la génération de code) : voir la raison de la décision ci-dessus.
