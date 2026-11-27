# ADR-0026 — Accéder aux données par JdbcClient, sans JPA

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (étapes E1 à E5) ; **remplace ADR-0015** |
| Date | 2026-11-19 |
| Décideurs | Architecture logicielle, pendant l'étape E1 |
| Exigences et contraintes liées | ENF-MAINT-02, ENF-INT-01 ; 1.2 C-TEC-02 ; ADR-0015, ADR-0016 |

## Contexte et problème

ADR-0015 prévoyait Spring Data JPA pour les écritures et JdbcClient pour les lectures transverses. En construisant
E1, trois faits sont apparus : le schéma reste celui de Prisma (tables et colonnes en camelCase entre guillemets,
énumérations PostgreSQL, `updatedAt` sans valeur par défaut) ; le verrou optimiste existant est une colonne
`version` incrémentée par l'application, pas un `@Version` JPA ; et les deux backends écrivent les mêmes tables
pendant la coexistence, ce qui exige un SQL prévisible, ligne à ligne, identique à celui de Prisma.

## Critères de décision

- Écrire exactement les mêmes lignes que Prisma (coexistence, retour arrière)
- Verrou optimiste compatible avec la colonne `version` existante
- Aucune requête générée imprévisible (N+1, flush implicite) dans des transactions qui scellent des pièces comptables

## Options envisagées

1. JdbcClient partout, SQL écrit à la main (retenue)
2. JPA pour les agrégats, JdbcClient pour les lectures (ADR-0015)
3. jOOQ avec génération de code depuis le schéma

## Décision

Tous les modules utilisent `JdbcClient` avec des requêtes paramétrées (jamais de concaténation, invariant 4).
Le verrou optimiste compare `version` dans le `WHERE` et l'expose en `ETag`. La dépendance
`spring-boot-starter-data-jpa` est retirée au profit de `spring-boot-starter-jdbc` (`backend/pom.xml`).

## Conséquences

- Positives : SQL identique à l'existant, aucun mapping objet-relationnel à configurer sur un schéma Prisma, démarrage plus rapide ; 0 entité JPA dans le code.
- Négatives / coûts acceptés : mapping des lignes écrit à la main ; pas de cascade automatique (les jours d'un CRA sont écrits explicitement).
- À surveiller : à la fin de la migration (E8), réexaminer jOOQ si le volume de SQL écrit à la main devient difficile à maintenir.

## Options écartées

- **JPA (ADR-0015)** : mapping fragile sur un schéma qu'il ne possède pas, `@Version` incompatible avec l'incrément fait par Prisma pendant la coexistence.
- **jOOQ** : bon candidat, mais ajoute une génération de code au build sans bénéfice immédiat à cette taille.
