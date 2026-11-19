# ADR-0016 — Conserver le schéma et les identifiants existants

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre partiellement (sous réserve d'ADR-0009) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-INT-05 ; 1.2 C-TEC-02 |

## Contexte et problème

Décision D7 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : Migrations Prisma rejouées telles quelles (V1 à V11) ; `shared/Ids.java` génère les UUIDv7.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Conserver le schéma et les identifiants existants (retenue)
- Un schéma PostgreSQL par module (plus propre, mais migration de données vivantes pour peu de bénéfice)

## Décision

Schéma `public` unique, noms de tables actuels, identifiants en texte ; les nouvelles lignes reçoivent un UUIDv7 en texte.

## Conséquences

- Positive : Pas de migration de données, bascule sur la même base, les identifiants cuid restent valides.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Un schéma PostgreSQL par module (plus propre, mais migration de données vivantes pour peu de bénéfice) : voir la raison de la décision ci-dessus.
