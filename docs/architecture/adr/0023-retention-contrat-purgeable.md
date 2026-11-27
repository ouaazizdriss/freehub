# ADR-0023 — Rétention par un contrat `Purgeable`

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre en E7 (sous réserve d'ADR-0009) : Purgeable dans 7 modules, purge gdpr en fh_retention, lancée par une commande d'exploitation (backend/README.md) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-CONF-01, ENF-CONF-02 ; ADR-0004 |

## Contexte et problème

Décision D14 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : Interface `shared/Purgeable.java` créée ; aucune implémentation encore.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Rétention par un contrat `Purgeable` (retenue)
- Un script de purge central (actuel `scripts/retention.ts`)

## Décision

`shared` définit `Purgeable` ; chaque module qui détient des données personnelles l'implémente ; `gdpr` les exécute tous dans une transaction avec `app.retention_purge`, connecté en `fh_retention`.

## Conséquences

- Positive : Chaque module connaît ses données et ses durées, `gdpr` ne touche jamais une table étrangère, et la base décide toujours qui peut lever les verrous.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Un script de purge central (actuel `scripts/retention.ts`) : voir la raison de la décision ci-dessus.
