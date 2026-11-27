# ADR-0027 — Journal d'audit générique par le contrat `Auditable`

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E1 à E5 ; 18 événements) |
| Date | 2026-11-19 |
| Décideurs | Architecture logicielle, pendant l'étape E1 |
| Exigences et contraintes liées | ENF-INT-06, ENF-OBS-01, ENF-MAINT-01 ; ADR-0013 ; précise le blueprint (module `audit`) |

## Contexte et problème

Le blueprint faisait écouter par `audit` les événements de chaque module (matrice de dépendances : `audit` →
identity, referential, compliance, absence, timesheet). Chaque nouvel événement aurait demandé de modifier `audit`,
et le catalogue 2.5 a montré qu'`audit` devrait aussi dépendre de `documents`, ce qui allonge la liste et crée
des risques de cycles (par exemple avec `gdpr`, qui lit le journal).

## Critères de décision

- Aucune transition métier sans ligne d'audit (écriture dans la transaction de l'émetteur)
- Même ligne `AuditLog` que l'application Next.js (entité, action, détails)
- `audit` ne doit dépendre d'aucun module métier

## Options envisagées

1. Contrat `Auditable` dans `shared` : chaque événement produit sa ligne ; `audit` écoute ce type de façon générique (retenue)
2. `audit` écoute chaque type d'événement (blueprint)
3. Chaque module écrit lui-même dans `AuditLog`

## Décision

`shared.Auditable` expose `AuditEntry audit()`. Les événements métier l'implémentent (18 à ce jour). Le module
`audit` (`audit/internal/AuditJournal.java`) écoute `Auditable` et `SecurityEvent` de façon synchrone, dans la
transaction de l'émetteur ; il ne dépend que de `shared` (`audit/package-info.java`). Les événements de sécurité
sont aussi écrits en JSON sur le journal applicatif, sans jamais faire échouer la requête.

## Conséquences

- Positives : ajouter un événement audité ne touche pas `audit` ; plus aucun risque de cycle autour d'`audit` ; parité vérifiable événement par événement.
- Négatives / coûts acceptés : le format de la ligne d'audit est défini par chaque module émetteur (relu en revue de code).
- À surveiller : les écouteurs « après commit » (`notification`, E6) restent typés : ce contrat ne vaut que pour l'audit.

## Options écartées

- **Écoute par type** : dépendances d'`audit` vers tous les modules, modifiées à chaque nouvel événement.
- **Écriture directe** : chaque module toucherait une table qu'il ne possède pas.
