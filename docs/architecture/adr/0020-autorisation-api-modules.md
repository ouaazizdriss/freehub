# ADR-0020 — Autoriser au niveau de l'API des modules, pas seulement des contrôleurs

| Fiche | |
|---|---|
| Statut | Accepté — en partie (require() en tête des contrôleurs et services ; règle ArchUnit à écrire) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-SEC-04 |

## Contexte et problème

Décision D11 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009.

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Autoriser au niveau de l'API des modules, pas seulement des contrôleurs (retenue)
- Contrôle dans les contrôleurs seulement

## Décision

`@PreAuthorize` sur les méthodes publiques des services ; filtres de propriété dans les requêtes des dépôts ; règle ArchUnit exigeant une annotation d'autorisation sur toute méthode publique de service.

## Conséquences

- Positive : Un module appelant ne peut pas contourner le contrôle : l'invariant « autoriser d'abord » est reporté un niveau plus bas.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Contrôle dans les contrôleurs seulement : voir la raison de la décision ci-dessus.
