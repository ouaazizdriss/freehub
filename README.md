# Freelance Hub

Application interne de gestion des freelances et du CRA mensuel.
Spécification : `../design_handoff_freelance_cra/README.md` (maquette hifi + règles métier).

## Démarrage local

Deux processus : le **backend Spring** (`backend/`, seul à accéder à la base, au SMTP et aux fichiers) et
l'**interface Next.js**, qui l'appelle côté serveur. Ordre : PostgreSQL → migrations Flyway → seed → backend → Next.js
(détail et variables : `backend/README.md`, « Démarrage local »).

```bash
npm install
npm run db:up                                   # Postgres 16 dans Docker, port 5433
(cd backend && mvn -q package -DskipTests)      # jar du backend (Java 21)
cp backend/.env.example backend/.env            # variables du backend (base, AUTH_CODE_SECRET, BACKEND_DEV_TOKEN_SECRET…)
set -a; . backend/.env; set +a                  # dans ce terminal seulement
java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=migrate   # migrations
npm run db:seed                                 # données de démo (maquette) — jamais en production
java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar                                    # API, port 8080
# Autre terminal (sans les variables du backend) :
cp .env.example .env                            # AUTH_SECRET (openssl rand -base64 33), BACKEND_DEV_TOKEN_SECRET (le même)
npm run dev                                     # http://localhost:3000 (écoute sur 127.0.0.1 seulement)
```

Sans SSO configuré, `/login` propose les comptes de démo : mettre `AUTH_DEV_LOGIN="true"` dans `.env`
(désactivé par défaut ; toujours inactif en production, si le SSO est configuré ou si `APP_URL` n'est pas locale).

| Script | Rôle |
|---|---|
| `npm test` | Tests unitaires (règles métier, calendrier, client du backend, journal de sécurité, contraste des tokens) |
| `npm run test:e2e` | Parcours complet, contrôle d'accès et audit d'accessibilité (Playwright + axe), backend Spring compris — voir plus bas |
| `npm run typecheck` / `npm run lint` | Vérifications statiques |
| `npm run db:seed` | Remet la base de démo à zéro (seed node-postgres, `scripts/seed.ts`) |
| `cd backend && mvn verify` | Tests du backend (modules, Testcontainers) |

Purge RGPD : commande du backend (profil `retention`), voir `docs/RGPD.md` et `backend/README.md`.

## Stack

Interface : Next.js 16 (App Router, Cache Components) · TypeScript · Tailwind CSS 4 · Auth.js v5 (Microsoft Entra ID) ·
Vitest · Playwright + axe-core · Lucide.
Backend : Spring Boot 4.1 / Spring Modulith 2.1 (Java 21) · PostgreSQL 16 (JdbcClient, Flyway) · PDFBox + ZXing (PDF,
Code 128) · Apache POI (Excel) · JavaMail · ShedLock · JUnit + Testcontainers.

## Architecture

```
src/
  app/(app)/…            écrans authentifiés (un dossier par route)
  app/login, forbidden   pages publiques
  auth.ts                Auth.js : Entra ID + connexion de démo (dev uniquement) ; connexion et révocation par le backend
  proxy.ts               redirection optimiste vers /login sans cookie de session
  lib/auth/dal.ts        Data Access Layer : getCurrentUser / requireRole (compte relu par le backend à chaque requête)
  lib/backend/           client HTTP du backend (jeton de l'utilisateur, canal service, traduction des erreurs)
  lib/domain/            règles métier pures, partagées navigateur/serveur (calendrier, saisie du CRA)
  lib/navigation.ts      routes, rôles autorisés, menus par profil
  lib/queries/           lectures par l'API du backend (server-only)
  components/shell/      sidebar, en-tête, squelettes, garde de rôle
  components/cra/        saisie du CRA : grille, panneau du jour, autosave (hors ligne), récapitulatif
  components/validation/ file de validation et panneau de décision
  lib/documents/         contrôle d'accès des routes (authorize), relais des fichiers servis par le backend
  app/api/               documents (PDF, Excel, pièces), export mensuel, export RGPD : relais vers le backend
  app/verify/            vérification publique d'un code d'authenticité (par le backend)
backend/                 backend Spring Modulith : API, migrations Flyway, scellement, PDF / Excel, e-mails, relances,
                         purge RGPD, rôles PostgreSQL (db/roles.sql) — voir backend/README.md
scripts/seed.ts          données de démonstration (node-postgres)
e2e/                     tests Playwright (le backend est migré, rempli et démarré par la mise en place globale)
docs/                    RGPD, recette, rapport de sécurité, architecture
```

### Conventions

- **Autorisation** : chaque page, Server Action et Route Handler appelle `requireRole()`.
  Le layout n'est pas une barrière de sécurité ; `proxy.ts` n'est qu'un contrôle optimiste.
- **Unités** : argent en centimes (entiers), jours en demi-journées (entiers), dates calendaires en `date`
  PostgreSQL manipulées comme chaînes ISO `YYYY-MM-DD` (pas de décalage de fuseau).
- **Calcul** : le backend est la source de vérité des totaux persistés ; `lib/domain/timesheet.ts` (même règle) sert à
  l'estimation en direct dans l'écran de saisie.
- **Taux** figés sur le `Timesheet` à la soumission : une évolution du contrat ne modifie pas un CRA soumis.
- **Tokens de design** dans `src/app/globals.css` (`@theme`) : utiliser les classes sémantiques
  (`bg-cell-work`, `text-ink-subtle`…), jamais d'hex en dur. Les couples texte/fond sont testés ≥ 4,5:1.
- **Cache Components** : en-têtes statiques, contenu dépendant de la session sous `<Suspense>`
  (cf. `components/shell/guarded.tsx`).

## Écarts assumés vs maquette

| Maquette | Implémentation | Raison |
|---|---|---|
| Texte tertiaire `#9A93A8` / `#8C8399` | `#6E6680` | Contraste AA (2,9:1 → 5,4:1) |
| Texte orange `#FF5A00`, badge rose texte blanc | `#A33B00`, fond `#D6247C` | Contraste AA |
| Férié 14 juillet | Calendrier du pays de la mission (MA par défaut) | Missions au Maroc |
| HS / astreinte facturées sur un jour d'absence | Non valorisées | Bug du prototype |
| Icônes Unicode, logo placeholder | Lucide ; logo à fournir | Cf. handoff « Assets » |
| Libellé de cellule « Congé » | « Absence » | Une absence peut être un congé, un arrêt ou une indisponibilité |
| Boutons de 40 px environ | 44 px minimum | Cibles tactiles (cf. handoff « Vue mobile ») |
| Correction demandée → retour en `draft` | Reste `REJECTED`, modifiable, motif affiché | Garde la trace de la demande ; à confirmer |
| Bascule Desktop / Mobile (démo) | Responsive : vue mobile distincte sous 768 px | Le prototype simulait un téléphone |
| PDF via `window.print()` | PDF généré côté serveur (backend, PDFBox), une page A4 | Cf. handoff « Génération des documents » |
| Code-barres décoratif, clé mod 97 | Code 128 réel, clé HMAC-SHA256 | Cf. handoff « Règles métier » |
| Astreintes en carte ambre (validation) | Point d'information (lavande) | Contractuelles et fréquentes : n'empêchent pas « Tout valider » |

## Lot 1 — Saisie du CRA

Écran `/cra` (freelance) : grille du mois, panneau de la journée, « appliquer à la semaine »,
totaux et montant estimé en direct, autosave du brouillon, récapitulatif puis soumission.

- **Règles** dans `lib/domain/cra-editor.ts` (pures, testées), rejouées par le backend (module `timesheet`) avant
  chaque écriture.
  Bloquant à la soumission : incohérences de journée, travail un week-end ou un férié sans motif, saisie hors contrat,
  dépassement du reste à consommer du PO, CRA vide, mois non commencé, taux différents dans le mois.
  Simples avertissements : jours ouvrés non saisis, mois en cours.
- **Autosave** (`components/cra/use-autosave.ts`) : état complet envoyé 700 ms après la dernière modification,
  une requête à la fois, verrou optimiste par `version`. Pas de relance automatique en cas d'échec (bouton « Réessayer ») ;
  conflit avec un autre onglet → rechargement demandé ; modifications en attente envoyées en quittant l'écran.
- **Soumission** (module `timesheet` du backend, appelé par `app/(app)/cra/actions.ts`) : verrou sur le PO
  (`SELECT … FOR UPDATE`) pour que le contrôle du reste à consommer reste juste en cas de soumissions simultanées,
  taux du contrat figés, scellement, journal d'audit.
- **Un CRA par bon de commande** : plusieurs contrats sur la même mission dans le mois (renouvellement, avenant)
  alimentent le même CRA ; la période saisissable est l'union des contrats, bornée aux dates du PO.
- **Clavier** : flèches pour changer de jour, `J` journée, `D` demi-journée, `A` absence, `N` non travaillé.

### Décisions prises par défaut (à confirmer)

1. Une journée peut mêler une demi-journée travaillée et une demi-journée d'absence.
2. Un freelance sur plusieurs PO dans le mois a un CRA par PO (onglets en haut de l'écran).
3. Si deux contrats d'un même PO ont des taux différents dans le mois, la soumission est bloquée :
   valoriser jour par jour au taux de chaque contrat demande une décision métier et un changement de schéma.
4. Pas de saisie au-delà du mois en cours ; le mois en cours peut être soumis avec un avertissement.

## Lot 2 — Validation manager

`/validation` : file filtrée par périmètre (un manager ne voit que ses missions ; admin tout ; finance en
lecture), panneau détail avec points d'attention (`lib/domain/attention.ts`), grille du mois en lecture,
historique. « Valider » / « Demander une correction » (motif obligatoire) : transition conditionnée au statut
et à la version, journalisée, e-mail au freelance envoyé par le backend après commit. « Tout valider » ne valide que
les CRA sans avertissement, chacun recontrôlé côté serveur.

## Lot 3 — Documents

- **Signature** : PNG/JPG ≤ 1 Mo, format vérifié sur le contenu, réencodée et rognée (backend), obligatoire pour
  soumettre, figée sur le CRA à la soumission.
- **PDF** (`/api/cra/:id/pdf`) : une page A4, filigrane « provisoire » / tampon « validé », jours sur deux
  colonnes, Code 128. **Excel** (`/api/cra/:id/xlsx`, `/api/exports/monthly?mois=AAAA-MM`) : cellules typées.
- **Code d'authenticité** `CRA-MMAA-PO-CLÉ` : HMAC(secret, id | statut | empreinte du contenu figé). Recalculé
  à chaque transition, annulé par une demande de correction, vérifiable publiquement sur `/verify` (détecte
  un document modifié en base ; reconnaît un PDF provisoire remplacé par la version validée).

## Lot 4 — Référentiel & pilotage

- `/freelances` (admin : création / modification ; manager : lecture de son périmètre) : freelances, missions,
  bons de commande, contrats (pas de chevauchement, taux figés dès qu'un CRA est soumis), pièces justificatives
  avec expiration plafonnée par type.
- `/pilotage` : KPI, consommé vs budget par PO, alertes (`lib/domain/alerts.ts`), carte de clôture.
- **Relances** : tâche planifiée du backend (8 h, fuseau Africa/Casablanca, ShedLock : une seule instance) :
  J-3 avant l'échéance et lendemain de l'échéance, une seule fois par freelance (table `ReminderLog`).

## Lot 5 — Absences & mobile

- `/absences` : déclaration par le freelance (pas de chevauchement, rétroactivité 31 j), Gantt mensuel,
  impact capacitaire par mission avec encart d'arbitrage. Les absences déclarées sont proposées dans le CRA
  (« Abs. ? ») et reportées sur demande.
- **Mobile** : barre supérieure + tiroir, synthèse du mois en tête, cases de 44 px, soumission en bas d'écran.
- **Hors ligne** : copie locale (par utilisateur) des modifications non envoyées, synchronisée au retour du
  réseau ; ignorée si le CRA a changé entre-temps ; effacée à la déconnexion.

## Lot 6 — Durcissement

- **Verrouillage en base** : triggers PostgreSQL interdisant toute modification des jours d'un CRA soumis ou
  validé, et de tout champ d'un CRA validé hors scellement (exception : purge de rétention).
- **Tests de bout en bout** (`e2e/`) : parcours saisie → soumission → validation → PDF → vérification, contrôle
  d'accès par profil, audit axe WCAG 2.1 AA de chaque écran.
  `(cd backend && mvn -q package -DskipTests)` puis
  `E2E_DATABASE_URL=postgresql://…/freelancehub_e2e npm run test:e2e` — base dédiée (nom en `_e2e` ou
  `_test`), migrée par le jar du backend, remplie par le seed, réinitialisée à chaque exécution ; le backend Spring est
  démarré sur cette base (port 8181) et un serveur `next dev` sur le port 3300, sans aucune URL de base. Avec
  `E2E_BASE_URL`, le serveur indiqué doit être relié à ce backend (jamais à la base de dev).
- **RGPD** : `docs/RGPD.md` (registre, durées), purge par la commande du backend (profil `retention`), export JSON
  des données d'un freelance. En production : rôles PostgreSQL de `backend/db/roles.sql` — le backend se connecte en
  `fh_app` (lecture/écriture, ni DDL, ni TRUNCATE, ni désactivation de trigger), la purge en `fh_retention` (seul rôle
  pour lequel `app.retention_purge` lève les verrous), les migrations avec le rôle propriétaire. Le backend refuse de
  démarrer si son rôle est superutilisateur ou propriétaire des tables ; Next.js n'a aucun identifiant de base.
- **Recette** : `docs/RECETTE.md`.

## Exploitation

Variables d'environnement : interface Next.js dans `.env.example` (`AUTH_SECRET`, Entra ID, `APP_URL`, `BACKEND_URL`,
`BACKEND_API_SCOPE`, `TRUSTED_PROXY_HOPS`…) ; backend dans `backend/.env.example` (`DATABASE_URL`, `AUTH_CODE_SECRET`,
`SMTP_URL`, `MAIL_FROM`, `STORAGE_DIR`, Entra…). Tâches : relances planifiées par le backend lui-même (quotidien) ;
purge RGPD, commande mensuelle du backend (profil `retention`, planificateur externe). Le dossier `STORAGE_DIR` du
backend doit être sauvegardé avec la base.

Images Docker :

```bash
docker build --build-arg APP_URL=https://hub.example.com -t freelance-hub .          # interface (standalone)
docker build -t freelance-hub-backend backend                                         # backend (API, migrations, purge)
docker run --rm --env-file migrate.env freelance-hub-backend --spring.profiles.active=migrate                 # migrations
docker run --rm --env-file retention.env -v fh-storage:/data/storage freelance-hub-backend \
  --spring.profiles.active=retention                                                                          # purge (simulation)
```

L'image de l'interface ne contient que les fichiers tracés par `output: "standalone"` (`node server.js`) :
ni npm, ni cartes de sources, ni pilote de base de données. Contrôles : `bash security/container-test.sh`. Image du
backend : `backend/README.md`, « Image Docker ».
Hors Docker : `npm run build` puis `node .next/standalone/server.js` (après copie de `public/` et `.next/static/`).

## Reste à faire (hors code)

- [ ] Logo définitif (`components/shell/brand-mark.tsx`).
- [ ] Enregistrement de l'application dans Entra ID (tenant de l'entreprise) et mapping des rôles.
- [ ] Validation RH du calendrier des fériés (dates lunaires marquées `tentative`).
- [ ] Validation des durées de conservation par le DPO ; recette avec le panel (`docs/RECETTE.md`).
- [ ] Choix du stockage de production (S3 / Azure Blob) et du serveur SMTP.
