# ADR-0009 — Migrer le backend vers Spring Boot 4 et Spring Modulith

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre sur la branche (E0 à E8, 26/11/2026) ; Prisma retiré sans la période d'observation prévue (décision du 24/11/2026, Q-38) ; acceptation formelle à consigner (Q-20) |
| Date | 2026-11-10 (étude) · consignée le 2026-11-11 |
| Décideurs | À désigner (sponsor, DSI, responsable de l'équipe — Q-19) |
| Exigences et contraintes liées | ENF-MAINT-01, ENF-MAINT-03, ENF-INT-05 ; 1.2 C-ORG-01, C-ORG-02, C-TEC-02, C-TEC-03 |

## Contexte et problème

La stack initiale (ADR-0001) n'a pas été comparée. Une étude Spring Boot puis un blueprint Spring Modulith ont été produits, et la fondation du backend existe sur la branche `feat/spring-modulith` (`backend/`, 21 tests verts, scellement porté).

## Critères de décision

- Compétences de l'équipe et capacité à recruter (Q-11)
- Coût et délai de la migration : estimation 10 à 12 semaines (Q-17)
- Frontières de modules vérifiées automatiquement
- Aucune rupture des codes émis (C-TEC-03)
- Dépendances stables (ENF-MAINT-03)

## Options envisagées

- Rester sur Next.js et durcir l'existant
- Migrer le backend vers Spring Modulith, front en SPA (proposée)
- Migrer vers un autre backend TypeScript modulaire (NestJS)

## Décision

Proposition : migrer le backend vers Spring Boot 4.1 / Spring Modulith 2.1 (Java 21 minimum, 25 en cible), monolithe modulaire sur la même base PostgreSQL, bascule module par module (blueprint, ADR-0010 à ADR-0023). **Non décidé** : la poursuite au-delà de l'étape `identity` attend Q-11 et Q-17.

## Conséquences

- Positive : Frontières vérifiées au build (`ModularityTests`)
- Positive : Écosystème stable et outillé pour une maintenance longue
- Négative ou coût accepté : Deux stacks à maintenir pendant la migration avec un seul développeur (C-ORG-01)
- Négative ou coût accepté : Front à réécrire en SPA et contrat d'API à générer (ADR-0021)
- Négative ou coût accepté : Risque principal : reproduction du scellement (ADR-0005)
- À surveiller : Réponses à Q-11, Q-17, Q-19 ; jalon : fin de l'étape `identity`.

## Options écartées

À trancher : rester sur Next.js est une option légitime si l'équipe est TypeScript ; NestJS garderait un seul langage mais sans vérification des modules aussi aboutie.
