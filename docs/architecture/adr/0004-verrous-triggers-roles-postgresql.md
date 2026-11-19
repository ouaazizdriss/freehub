# ADR-0004 — Verrouiller les CRA par triggers PostgreSQL et séparer les rôles de base

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) |
| Date | 2026-11-04 (lot 6, SEC-02) · consignée le 2026-11-11 |
| Décideurs | Développeur unique ; audit de sécurité |
| Exigences et contraintes liées | ENF-INT-01, ENF-SEC-08, ENF-CONF-01 ; 1.2 C-TEC-04 |

## Contexte et problème

Un CRA soumis ou validé est une pièce comptable. Un contrôle dans l'application seule ne protège ni d'un bug, ni d'une requête directe, ni d'un compte applicatif compromis.

## Critères de décision

- Immuabilité garantie même si le code applicatif se trompe
- Purge de rétention possible, mais seulement par un rôle dédié
- Le compte applicatif ne peut pas désactiver la protection

## Options envisagées

- Triggers + rôles séparés (retenue)
- Contrôle applicatif seul
- Table en ajout seul (event sourcing) ou base WORM

## Décision

Triggers `Timesheet_lock_validated` et `TimesheetDay_lock` (migrations V6, V7, V11), levés seulement si `fh_retention_purge()` est vrai : réglage `app.retention_purge` local à la transaction **et** rôle `fh_retention` ou superutilisateur. Rôles `fh_app` (application), `fh_rw`, `fh_retention`, propriétaire des tables séparé (`prisma/roles.sql`) ; l'application refuse de démarrer si son rôle est superutilisateur, propriétaire, ou membre de l'un d'eux (`src/instrumentation.ts`, `ProductionChecks.java`).

## Conséquences

- Positive : Protection indépendante du langage : reprise telle quelle par le backend Spring (C-TEC-04)
- Positive : `search_path` des fonctions figé contre le masquage d'objets (V11)
- Négative ou coût accepté : Logique métier en PL/pgSQL, testée seulement par les tests d'intégration
- Négative ou coût accepté : Le script `prisma/roles.sql` doit être exécuté par un administrateur en production
- À surveiller : Toute nouvelle table de pièce comptable doit recevoir le même traitement.

## Options écartées

Contrôle applicatif seul : insuffisant pour une pièce comptable ; event sourcing : refonte disproportionnée.
