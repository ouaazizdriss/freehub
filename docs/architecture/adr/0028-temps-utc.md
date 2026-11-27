# ADR-0028 — Forcer l'UTC pour la JVM et les sessions PostgreSQL

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (étape E4) |
| Date | 2026-11-19 |
| Décideurs | Architecture logicielle, sur un défaut constaté en E4 |
| Exigences et contraintes liées | ENF-INT-06, ENF-SEC-05 ; 1.2 C-TEC-02 ; ADR-0016 |

## Contexte et problème

Les colonnes horodatées du schéma Prisma sont des `timestamp(3)` **sans fuseau**, écrites en UTC par Prisma. La JVM
du poste de développement tournait en Europe/Paris : Spring écrivait `updatedAt`, `deactivatedAt`, `uploadedAt` et
les fenêtres de limitation de débit avec une à deux heures d'écart par rapport à Next.js. Pendant la coexistence,
les deux backends lisent les valeurs de l'autre : l'écart faussait l'audit et partageait mal les compteurs de débit.

## Critères de décision

- Valeurs identiques à celles de Prisma, quel que soit le fuseau du serveur
- Aucune migration de schéma pendant la coexistence

## Options envisagées

1. Forcer l'UTC : JVM (`TimeZone.setDefault`), sessions PostgreSQL (`SET TIME ZONE 'UTC'`), tests (`-Duser.timezone=UTC`) (retenue)
2. Migrer les colonnes en `timestamptz`
3. Convertir explicitement à chaque lecture et écriture

## Décision

`FreelanceHubApplication.main` fixe l'UTC ; Hikari exécute `SET TIME ZONE 'UTC'` à l'ouverture de chaque connexion
(`application.yml`, `connection-init-sql`) ; Surefire lance les tests en UTC (`pom.xml`).

## Conséquences

- Positives : écritures identiques à Prisma ; comportement indépendant de l'hébergeur.
- Négatives / coûts acceptés : tout affichage en heure locale doit convertir explicitement (Africa/Casablanca, Europe/Paris).
- À surveiller : passage en `timestamptz` envisageable après E8, quand Spring sera seul écrivain (« étendre puis contracter »).

## Options écartées

- **`timestamptz` maintenant** : migration du schéma partagé pendant la coexistence, contraire à 2.6 § 5.1.
- **Conversions manuelles** : oubli probable à chaque nouvelle requête.
