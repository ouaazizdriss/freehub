# ADR-0017 — Un seul historique Flyway

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre partiellement (sous réserve d'ADR-0009) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-PORT-04, ENF-SEC-08 |

## Contexte et problème

Décision D8 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : `application-migrate.yml` (`baseline-version: 11`) ; `ApplicationIT` rejoue V1 à V12 sur PostgreSQL 16.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Un seul historique Flyway (retenue)
- Un historique par module

## Décision

Une seule séquence de migrations, référence posée sur les 11 migrations SQL existantes. Chaque nouveau fichier porte le nom de son module (`V13__timesheet_….sql`). Flyway ne s'exécute que dans le profil `migrate`, avec le rôle propriétaire.

## Conséquences

- Positive : Un historique ordonné unique est plus simple à suivre avec des clés étrangères partagées.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Un historique par module : voir la raison de la décision ci-dessus.
