# ADR-0012 — Découpage interne léger de chaque module

| Fiche | |
|---|---|
| Statut | Remplacé par ADR-0032 (paquet internal plat, sans JPA) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-MAINT-02 |

## Contexte et problème

Décision D3 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Découpage interne léger de chaque module (retenue)
- Architecture hexagonale complète avec jMolecules

## Décision

Paquets `web`, `application`, `domain` et `persistence` sous `internal`. Le domaine utilise directement les annotations JPA ; les règles qui doivent être pures (totaux, contrôles de jours, scellement) sont des records et fonctions testables sans Spring.

## Conséquences

- Positive : Le domaine est modeste ; une architecture hexagonale complète doublerait le nombre de classes.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Architecture hexagonale complète avec jMolecules : voir la raison de la décision ci-dessus.
