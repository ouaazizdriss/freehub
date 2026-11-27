# ADR-0001 — Utiliser Next.js (App Router) comme stack applicative initiale

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) — sur la branche, Next.js réduit à l'interface en E8 (ADR-0009, ADR-0030) ; inchangé en production (main) |
| Date | 2026-11-02 (décision) · consignée le 2026-11-11 |
| Décideurs | Développeur unique, sur recommandation du dossier de design |
| Exigences et contraintes liées | ENF-MAINT-02, ENF-PORT-01 ; 1.2 C-ORG-01, C-ORG-02, Q-11 |

## Contexte et problème

Il fallait livrer en quelques jours une application interne complète (7 lots). Le dossier de design recommandait « Next.js 15 (App Router) + TypeScript + Tailwind, Server Actions pour les mutations » (`../design_handoff_freelance_cra/README.md`, « Stack recommandée »). Le dépôt a été initialisé avec Create Next App le 2 novembre 2026 ; l'application tourne aujourd'hui sur Next.js 16.4.5 (`package.json`).

## Critères de décision

- Un seul langage (TypeScript) du navigateur à la base
- Vitesse de livraison des lots 0 à 6
- Rendu serveur et mutations sans API séparée (Server Actions)
- Compétences de l'équipe et maintenance sur 10 ans — **non examinées** (1.2, C-ORG-02)

## Options envisagées

- Next.js App Router, Server Actions et route handlers (retenue)
- SPA React + backend Spring Boot (Java)
- SPA React + backend NestJS ou Fastify (TypeScript)
- Application serveur classique (Spring MVC + Thymeleaf, ou Rails/Django)

## Décision

La recommandation du design a été appliquée telle quelle : Next.js App Router, Server Actions pour les mutations, route handlers pour les documents et l'API publique de vérification.

## Conséquences

- Positive : Livraison des lots 0 à 6 en trois jours, un seul langage, un seul déployable
- Positive : Typage de bout en bout avec Prisma et Zod
- Négative ou coût accepté : Aucune comparaison d'options ni examen des compétences de l'équipe n'a eu lieu : la décision n'est pas justifiée au regard de C-ORG-02
- Négative ou coût accepté : Les Server Actions sont des points d'entrée POST publics : l'autorisation doit être répétée dans chacune (invariant 1 du `CLAUDE.md`)
- Négative ou coût accepté : Montées de version majeures fréquentes du framework (`AGENTS.md` : « This is NOT the Next.js you know »)
- À surveiller : Réponse à Q-11 (compétences) ; si elle désigne Java, ADR-0009 remplace la partie backend de cette décision.

## Options écartées

Non évaluées à l'époque. L'étude « Freelance Hub on Spring Boot » (10 novembre 2026) a examiné après coup l'option Spring Boot ; elle aurait dû l'être avant le lot 0.
