# ADR-0014 — Registre de publications d'événements JDBC

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E6 : écouteurs après commit, republication au redémarrage, tâche de reprise) |
| Date | 2026-11-10 (blueprint Spring Modulith) · consignée le 2026-11-11 |
| Décideurs | À valider avec ADR-0009 (sponsor, DSI, responsable de l'équipe) |
| Exigences et contraintes liées | ENF-DISPO-04, ENF-OBS-02 |

## Contexte et problème

Décision D5 du blueprint « Freelance Hub Modulith Blueprint », prise dans le cadre de la migration proposée par ADR-0009. État sur la branche : table `event_publication` créée par `V12__platform_event_publication.sql`, configuration dans `application.yml` ; écouteurs `@ApplicationModuleListener` du module `notification` et tâche de reprise `PublicationRetry` (E6, `NotificationIT`).

## Critères de décision

- Respect des frontières de modules et de la matrice de dépendances du blueprint
- Simplicité pour une petite équipe (1.2, C-ORG-01)

## Options envisagées

- Registre de publications d'événements JDBC (retenue)
- Registre JPA (aucun gain), Kafka (infrastructure injustifiée)

## Décision

`spring-modulith-starter-jdbc`, republication des événements en attente au redémarrage, mode de complétion `delete`, et tâche de relance des publications incomplètes de plus de 5 minutes.

## Conséquences

- Positive : Livraison fiable après validation de la transaction, sans courtier de messages ; le mode `delete` garde la table petite.
- Négative ou coût accepté : Ne vaut que si ADR-0009 est acceptée
- À surveiller : Revue à la fin de l'étape `identity` de la migration.

## Options écartées

Registre JPA (aucun gain), Kafka (infrastructure injustifiée) : voir la raison de la décision ci-dessus.
