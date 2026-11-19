# ADR-0010 — Construire un monolithe modulaire, pas des microservices

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre partiellement (sous réserve d'ADR-0009) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-CAP-01 ; volumétrie 1.1 § 3.4 |

## Contexte et problème

Décision D1 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : 13 paquets de modules sous `com.freelancehub`, un seul déployable.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Construire un monolithe modulaire, pas des microservices (retenue)
- Microservices

## Décision

Un seul déployable aux frontières internes vérifiées. Quelques centaines d'utilisateurs, une équipe, une base, et de forts besoins transactionnels (scellement + audit + changement de statut).

## Conséquences

- Positive : Les microservices ajouteraient pannes réseau et transactions distribuées sans bénéfice ; un module pourra être extrait plus tard si un vrai besoin apparaît.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Microservices : voir la raison de la décision ci-dessus.
