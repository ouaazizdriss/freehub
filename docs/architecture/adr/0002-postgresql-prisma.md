# ADR-0002 — Utiliser PostgreSQL avec Prisma comme ORM et outil de migration

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) — sur la branche, Prisma remplacé par Flyway (ADR-0017) et JdbcClient (ADR-0026) en E8, PostgreSQL conservé ; en vigueur en production (main) jusqu'à la bascule |
| Date | 2026-11-02 (décision) · consignée le 2026-11-11 |
| Décideurs | Développeur unique, sur recommandation du dossier de design |
| Exigences et contraintes liées | ENF-PORT-02, ENF-INT-01, ENF-CAP-03 |

## Contexte et problème

Les données sont relationnelles (freelance, mission, BC, contrat, CRA, jours) avec des règles d'intégrité fortes (unicité d'un CRA par freelance, BC et mois ; demi-journées bornées). Le design recommandait « PostgreSQL via Prisma ».

## Critères de décision

- Intégrité en base (contraintes, CHECK, triggers)
- Migrations versionnées et rejouables
- Typage des requêtes dans TypeScript

## Options envisagées

- PostgreSQL + Prisma (retenue)
- PostgreSQL + Drizzle ou Kysely (SQL typé)
- PostgreSQL + SQL brut (`pg`)

## Décision

PostgreSQL 16 (`docker-compose.yml`) avec Prisma 7 et l'adaptateur `pg` (`src/lib/db.ts`) ; schéma dans `prisma/schema.prisma`, 11 migrations SQL dans `prisma/migrations/`. Les règles que Prisma n'exprime pas (CHECK, triggers, fonctions) sont écrites à la main dans les migrations.

## Conséquences

- Positive : Requêtes typées, migrations SQL lisibles et rejouées telles quelles par Flyway (V1 à V11 du backend Spring)
- Positive : Le SQL brut est limité aux gabarits paramétrés (invariant 4)
- Négative ou coût accepté : Une partie de la logique d'intégrité vit hors du schéma Prisma (triggers), invisible pour l'ORM
- Négative ou coût accepté : Client généré à recompiler à chaque changement de schéma
- À surveiller : Passage éventuel à Spring : ADR-0016 (D7) et ADR-0017 (D8) reprennent le schéma et l'historique.

## Options écartées

Drizzle/Kysely n'ont pas été comparés ; le SQL brut aurait multiplié le code de mapping.
