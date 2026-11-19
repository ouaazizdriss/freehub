# ADR-0022 — Records partout, ni Lombok ni MapStruct

| Fiche | |
|---|---|
| Statut | Accepté sur la branche `feat/spring-modulith` — mis en œuvre partiellement (sous réserve d'ADR-0009) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-MAINT-02 |

## Contexte et problème

Décision D13 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : Aucune dépendance Lombok/MapStruct dans `backend/pom.xml` ; `SealedContent`, `CodeInput` sont des records.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Records partout, ni Lombok ni MapStruct (retenue)
- Lombok et MapStruct

## Décision

DTO, événements et objets valeur sont des records Java ; le mapping est écrit à la main dans des méthodes `from()` statiques.

## Conséquences

- Positive : Les records rendent Lombok inutile ; les mappings sont peu nombreux et simples, le code explicite vaut mieux qu'un générateur.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Lombok et MapStruct : voir la raison de la décision ci-dessus.
