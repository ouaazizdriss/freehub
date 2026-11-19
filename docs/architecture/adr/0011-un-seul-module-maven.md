# ADR-0011 — Un seul module Maven, les paquets comme frontières

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre partiellement (sous réserve d'ADR-0009) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-MAINT-01 |

## Contexte et problème

Décision D2 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : `backend/pom.xml` unique ; `ModularityTests` vérifie les frontières.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Un seul module Maven, les paquets comme frontières (retenue)
- Un module Maven par module métier

## Décision

Un seul `pom.xml` ; les modules sont les sous-paquets directs de `com.freelancehub`, vérifiés par Spring Modulith à partir de la structure des paquets.

## Conséquences

- Positive : Un build Maven multi-modules ajoute de la configuration sans garantie plus forte.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Un module Maven par module métier : voir la raison de la décision ci-dessus.
