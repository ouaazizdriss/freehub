# ADR-0024 — Le module `identity` n'écoute pas `FreelancerDeactivated`

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre sur la branche `feat/spring-modulith` |
| Date | 2026-11-10 · consignée le 2026-11-11 |
| Décideurs | Architecture logicielle |
| Exigences et contraintes liées | ENF-MAINT-01 ; ADR-0011, ADR-0013 |

## Contexte et problème

La matrice de dépendances du blueprint faisait appeler l'API d'`identity` par `referential`, tout en faisant écouter par `identity` l'événement `FreelancerDeactivated` de `referential`. Pour Spring Modulith, écouter un événement est une dépendance de type : les deux lignes forment un cycle, que `ApplicationModules.verify()` rejette.

## Critères de décision

- Aucun cycle entre modules
- La désactivation d'un freelance supprime toujours ses sessions

## Options envisagées

- `referential` appelle une API d'`identity` à la désactivation (retenue)
- `identity` écoute l'événement et `referential` ne dépend plus d'`identity`
- Événement déplacé dans `shared`

## Décision

`identity` ne dépend que de `shared` et `platform` (`backend/src/main/java/com/freelancehub/identity/package-info.java`) ; `referential` appellera une méthode publique d'`identity` (désactiver le compte et révoquer ses sessions) dans sa propre transaction.

## Conséquences

- Positive : Pas de cycle ; la révocation est synchrone, donc immédiate
- Négative ou coût accepté : `referential` connaît `identity` ; écart documenté avec la matrice du blueprint
- À surveiller : Mettre à jour la matrice du blueprint lors de sa prochaine révision.

## Options écartées

Inverser la dépendance obligerait `referential` à se passer des comptes ; mettre l'événement dans `shared` y ferait entrer un concept métier.
