# Freelance Hub — backend Spring Modulith

Migration du backend Next.js vers un monolithe modulaire Spring Boot 4.1 / Spring Modulith 2.1
(étude : « Freelance Hub Modulith Blueprint »). L'application Next.js reste la référence tant que la
parité n'est pas atteinte ; les deux partagent la même base PostgreSQL et le même schéma.

## État

| Étape (blueprint) | État |
|---|---|
| Fondations : `shared`, `platform`, Flyway, CI | fait |
| Scellement (`timesheet/internal/sealing`) + golden test | fait (portage pur, pas encore branché à la base) |
| E1 `identity` : serveur de ressources (jeton Entra ou jeton local), `/api/identity/me`, déconnexion ; `audit` ; aiguillage Next.js | fait — 34/34 e2e avec `BACKEND_IDENTITY=spring` |
| E2 `calendar` (fériés, règles de calendrier) et `referential` (A-09 à A-15, portefeuille, fiche, missions, API `Referential` pour E4) | fait — `BACKEND_CALENDAR`, `BACKEND_REFERENTIAL` |
| E3 `absence` (A-07, A-08, plan de charge, capacité) et `compliance` (signature, pièces, `FileStorage` dans `platform`) | fait — `BACKEND_ABSENCE`, `BACKEND_COMPLIANCE` |
| E4 `timesheet` : brouillon (verrou optimiste, rejeu idempotent), soumission (gel, scellement en base), décisions, « Tout valider », file, éditeur ; API `SealedTimesheets` pour E5 | fait — `BACKEND_TIMESHEET` ; golden test sur codes réels 4/4 (`RealCodesGoldenIT`) |
| E5 `documents` : PDF une page (PDFBox, polices standard, crénage AFM comme pdfkit), Code 128 (ZXing), Excel (POI), export mensuel, vérification publique `GET /api/verify/{code}` | fait — `BACKEND_DOCUMENTS` ; comparaison visuelle sur 10 CRA de la base _e2e : ≤ 0,18 % de pixels différents (60 dpi), Excel identique sur 2 088 cellules |
| E6 `notification` : e-mails après commit (`@ApplicationModuleListener`, registre JDBC), reprise des publications en échec, relances J-3 / retard planifiées (ShedLock) ; la route cron de Next.js ne relance plus | fait — `BACKEND_NOTIFICATION` côté Next.js, `NOTIFICATION_ENABLED` et `NOTIFICATION_REMINDERS_ENABLED` côté Spring ; textes identiques à l'octet (`MailTemplatesGoldenTest`, cas produits par `notify.ts`) ; SMTP coupé pendant une soumission : la soumission aboutit, l'e-mail part au retour du service (`NotificationIT`) |
| E7 `reporting` (tableau de bord et alertes du pilotage, vues `reporting_*`) et `gdpr` (export RGPD, purge de rétention par les `Purgeable` des modules, commande d'exploitation `retention`) | fait — `BACKEND_REPORTING`, `BACKEND_GDPR` ; export et tableau de bord identiques à Next.js sur la base _e2e, seed puis jeu enrichi (journal jsonb imbriqué, relances, BC dépassé, listes de plus de 3 noms) : 12 exports sur 12, 4 profils de pilotage sur 4 (`parity-reporting-gdpr.test.ts`) ; simulation de purge : mêmes 9 comptes que `scripts/retention.ts` sans `--apply` (critère E7) ; application testée sur Testcontainers seulement (`GdprIT`) |
| E8a connexion et canal service par Spring (ADR-0030) ; règle de propriété des tables (risque R-02) | fait — `POST /api/identity/sign-in/entra` (jetons Entra de l'utilisateur, liaison du compte) et `/api/identity/sign-in/dev` (démo) ; canal service `/api/internal/**` (révocation des sessions, événements de sécurité détectés par Next.js) ; avec `BACKEND_IDENTITY=spring`, Next.js n'utilise plus la base pour la connexion, la déconnexion ni le journal de sécurité ; `TableOwnershipTest` (écritures croisées interdites, lectures croisées sur liste blanche) ; e2e 36/36 dans les deux positions (`ServiceChannelIT`, `IdentityIT`) |

Les 13 modules existent comme paquets avec leurs dépendances autorisées (`package-info.java`). Écarts au
blueprint :

- `identity` n'écoute pas `FreelancerDeactivated` (cycle avec `referential`) : `referential` appelle
  `Accounts.setActive` d'`identity`, qui révoque les sessions dans la même transaction (ADR-0024).
- `audit` ne dépend que de `shared` : il écoute les événements `Auditable` et `SecurityEvent`.
- `referential` lit la consommation des BC, le gel des taux et l'état des pièces dans des **vues** SQL
  (`V13__reporting_read_views.sql` : `reporting_po_consumption`, `reporting_contract_submissions`,
  `reporting_freelancer_documents`) plutôt que dans les tables de `timesheet` et `compliance` (pas de cycle).
- `GET /api/calendar/holidays` est public (données publiques, utilisées par la page publique de vérification).
- E-mails d'absence : `absence` publie `AbsenceDeclared` / `AbsenceCancelled` avec les managers à prévenir ;
  module notification basculé (E6), Spring envoie l'e-mail après commit ; sinon Next.js l'envoie lui-même à partir
  de la réponse de l'API (`src/app/(app)/absences/actions.ts`).
- Signature : réencodage PNG, rognage et réduction en Java (ImageIO) ; l'orientation EXIF des JPEG n'est pas
  appliquée (sharp le faisait).
- Stockage : `freelancehub.storage.dir` (`STORAGE_DIR`, relatif au répertoire courant comme Next.js) ; même
  format de clés : chaque backend lit les fichiers de l'autre.

- **Fuseau** : JVM et sessions PostgreSQL en UTC (`main`, `hikari.connection-init-sql`, `-Duser.timezone=UTC` des
  tests). Les colonnes `timestamp(3)` de Prisma sont en UTC sans fuseau ; sans ce réglage, `now()` et les
  conversions JDBC décalaient d'une à deux heures les dates écrites par Spring (corrige aussi E1 à E3).
- `timesheet` (E4) : endpoints par clé naturelle en plus du contrat 2.4 — `PUT /api/timesheets/draft` et
  `POST /api/timesheets/submit` (`{ poId, month, version }`), mêmes règles que `saveDraft` / `submitTimesheet`
  (le brouillon n'existe qu'à la première saisie non vide, en une seule transaction). Les routes par identifiant
  (`PUT …/{id}/days`, `POST …/{id}/submit`, `…/decision`) exigent `If-Match`. Ajouts : `GET …/queue/counts`,
  `GET …/pending-count`, `GET …/{id}/review`, `GET /api/timesheets`. Contrôles non satisfaits : 400
  `/problems/timesheet-invalid` avec `issues[]` (codes de `cra-editor.ts`).
- `timesheet` lit en SQL les tables du référentiel (noms, BC, manager, contrat) pour l'instantané scellé et la
  file ; il n'écrit que `Timesheet` et `TimesheetDay`. Lectures admises par la règle des tables (risque R-02) : section « Tables lues par un autre module ».
- E-mails de soumission et de décision : la réponse de Spring porte `notice` ; Next.js envoie l'e-mail tant que
  `BACKEND_NOTIFICATION` n'est pas `spring` (même schéma que les absences), sinon le module notification (E6).
- Golden test sur codes réels : `RealCodesGoldenIT`, connexion en lecture seule, activé par `GOLDEN_DB_URL` et
  `GOLDEN_SECRET`. Golden test inverse : le parcours e2e (`journey.spec.ts`) en mode Spring fait sceller par Spring
  puis vérifier le code par la page TypeScript (`/verify`).

- `documents` (E5) : `GET /api/documents/timesheets/{id}.pdf[?download]`, `….xlsx`, `GET /api/documents/monthly?month=AAAA-MM`,
  `GET /api/verify/{code}` (public, limite « verify » par `X-Client-IP`, format validé avant toute requête, 404 si inconnu
  ou mal formé, champs limités à ceux de la page /verify). Le PDF est un portage ligne à ligne de `pdf.ts` sur une
  surface aux conventions de pdfkit (`Canvas`) : crénage AFM lu dans les fichiers AFM complets (PDFBox les charge sans
  crénage), espacement des lettres compté sur chaque caractère, coupure des URL après « / ». Enregistré sans flux
  d'objets (comme pdfkit) : le contrôle `/Type /Page` du parcours e2e reste valable. Écarts visuels restants : quelques
  lettres du bandeau espacé décalées de moins d'un point, anticrénelage du filigrane. Excel : seules les cellules
  d'en-tête n'héritent pas du format numérique de la colonne (ExcelJS l'y appliquait ; sans effet visible).
- Next.js garde le refus intersite (`Sec-Fetch-Site`) et la session (`authorize()`) avant d'appeler Spring ; la limite
  de débit est alors appliquée par Spring seul (compteurs partagés, pas de double comptage). La page `/verify/[code]`
  reste en Next.js et lit `GET /api/verify/{code}` quand `BACKEND_DOCUMENTS=spring`.

- `notification` (E6) — **bascule à deux drapeaux, posés ensemble** : `BACKEND_NOTIFICATION=spring` (Next.js) et
  `freelancehub.notification.enabled=true` (`NOTIFICATION_ENABLED`, Spring), sinon un e-mail partirait deux fois ou pas
  du tout. Relances : `freelancehub.notification.reminders.enabled` (`NOTIFICATION_REMINDERS_ENABLED`, faux par défaut,
  avertissement au démarrage s'il manque ; `reminders.cron`, défaut `0 0 8 * * *`, fuseau Africa/Casablanca). Retour
  arrière : les deux drapeaux retirés, le planificateur externe rappelle de nouveau `POST /api/cron/reminders` ; les
  publications restées incomplètes (`event_publication`, écoutes `notification.*`) sont à traiter à la main puis à
  supprimer, sinon elles repartiraient à la réactivation (plan 2.6, § 7).
- Next.js n'envoie plus que les e-mails des actions qu'il traite lui-même : `springSendsMail(émetteur)` =
  émetteur ET notification sur Spring (`src/lib/backend/modules.ts`). Corrige un trou : une décision prise par Prisma
  avec `BACKEND_NOTIFICATION=spring` n'envoyait plus rien. `POST /api/cron/reminders` garde son contrôle `CRON_SECRET`
  (401 / 405 inchangés) puis répond `{ sent: 0, handledBy: "backend" }` sans rien envoyer. Pas de déclencheur HTTP
  côté Spring (contrat 2.4 : R-07 supprimée) ; une journée se rejoue par `Reminders.run(date)` (tests).
- E-mail de liaison SSO (E8a) : la liaison est faite par Spring quand `BACKEND_IDENTITY=spring` ; `identity` publie
  `IdentityEvents.AccountLinked` dans la transaction de la liaison et `notification` envoie l'e-mail après commit (écoute
  `notification.account-linked`, texte de `accountLinkedMail` de `notify.ts`, golden test) ; sinon la réponse porte
  `notice` et Next.js l'envoie (`springSendsMail("identity")`, même schéma que les absences). Module identity local :
  Next.js lie et envoie, comme avant.
- Écouteurs (`MailListeners`, identifiants d'écoute explicites `notification.*`, stockés avec chaque publication) :
  destinataires et libellés relus au traitement par les API des modules (proposition de Q-29) — ajouts
  `Referential.purchaseOrderMission`, `freelancerContact`, `expectedTimesheets` et API `Timesheets` (`find`, `lodged`) ;
  aucun champ ajouté aux événements. Ce sont des lectures système, sans `require()` (un écouteur après commit n'a pas
  d'utilisateur), comme `managersOf` ou `freelancerName` : jamais appelées par un contrôleur. Les managers d'une
  absence restent ceux de l'événement (liste figée à la déclaration, comme la réponse affichée). Exécutés hors
  transaction (`NOT_SUPPORTED`) : aucune connexion retenue pendant le dialogue SMTP ; au plus
  `freelancehub.mail.max-concurrent` (2) connexions SMTP simultanées.
- Livraison au moins une fois (Q-28 non tranchée, pas de réservation par destinataire) : arrêt brutal entre l'envoi et
  la complétion → renvoi au redémarrage ; absence à plusieurs managers avec un échec temporaire → renvoi à tous.
  Échecs définitifs (adresse illisible, destinataire refusé en 5xx) : journalisés masqués et abandonnés, comme Next.js.
  Reprise : `PublicationRetry` (chaque minute, publications en échec dont la dernière tentative a plus de 5 minutes,
  20 en vol au plus) ; republication au redémarrage ; reprise interrompue (`RESUBMITTED` depuis 30 min) repassée en
  échec (`staleness`). Sonde de santé SMTP désactivée : un SMTP en panne ne rend pas l'application indisponible.
- SMTP : `SMTP_URL` lu comme `smtpOptions()` (465 / 587, STARTTLS exigé hors `smtps`, identifiants décodés comme
  `decodeURIComponent`, certificat et nom d'hôte vérifiés). JavaMail n'a pas de délai d'accueil distinct : connexion
  5 s, lecture et écriture 10 s (l'accueil relève du délai de lecture). Plus strict que Next.js : schéma autre que
  `smtp`/`smtps` ou `MAIL_FROM` illisible refusés au démarrage (message sans la valeur). Sans `SMTP_URL`, journal seul
  hors production ; `freelancehub.mail.enabled=false` force le journal seul (e2e), interdit en production.
  `ProductionChecks` exige `SMTP_URL` (même variable que Next.js) au lieu de `spring.mail.host`.
- Verrous ShedLock : `V14__notification_shedlock.sql`, fournisseur JDBC à l'heure de la base ; tâches
  `notification-reminders` et `notification-retry`.
- Modèles : identiques à `notify.ts` à l'octet près ; les e-mails d'absence, jusque-là écrits dans
  `absences/actions.ts`, sont passés dans `notify.ts` (`absenceDeclaredMail`, `absenceCancelledMail`) pour être
  exportés par `golden-mail-export.test.ts`.

- `reporting` (E7) : `GET /api/reporting/dashboard` renvoie l'objet de `dashboard()` (période, retard, KPI, clôture,
  BC actifs, **alertes comprises** : un seul appel pour la page /pilotage) ; `GET /api/reporting/alerts`, les alertes
  seules. Manager (ses missions), Admin, Finance (`PILOTAGE_VIEWERS`) ; date du jour calculée par Spring (même fuseau
  métier). Lectures dans des vues du module seulement : `V15__reporting_dashboard_views.sql` (`reporting_missions`,
  `_purchase_orders`, `_contracts`, `_freelancers`, `_timesheets`, projections d'une table) et celles de V13
  (`reporting_po_consumption`, `reporting_freelancer_documents`). Les jointures, faites dans les requêtes du module, sont
  calquées sur celles de Prisma : les listes de noms des alertes (« A, B, C et 2 autre(s) ») sortent dans le même ordre,
  qui dépend du plan de PostgreSQL. Réutilisation plutôt que duplication : règles `Health` du référentiel (niveau des
  BC, état des pièces, seuils ; ajout de `Health.poRatio`), d'où la dépendance `reporting` → `referential` (pas de
  cycle) ; `BusinessCalendar.closingPeriod` / `closingDeadline`. Côté Next.js, seul `dashboard()` est aiguillé
  (`usesSpring("reporting")`) : statuts du portefeuille, fiche et « Mes missions » viennent déjà du référentiel (E2),
  points d'attention du CRA du module timesheet (E4) ; la route cron garde `expectedTimesheets()` de Prisma tant que
  `BACKEND_NOTIFICATION` n'est pas `spring` (lecture système sans utilisateur, `Referential.expectedTimesheets` sinon).
  Une alerte sans lien porte `href: null` (clé absente côté Next.js ; même rendu).
- `gdpr`, export (E7) : `GET /api/gdpr/export[?freelancerId=]`, mêmes champs dans le même ordre que
  `src/app/api/rgpd/export/route.ts`, mêmes formats (`Date.toJSON`, colonne `date` = minuit UTC), texte identique à
  `JSON.stringify(…, null, 2)` (`JsJson`), signature en PNG base64, journal sans l'identité des tiers. Limite
  `rgpdExport` (5 / h) appliquée par Spring seul ; Next.js garde `authorize()` (intersite, 401, 403) puis relaie
  (`backendFile`) et traduit 404 / 429 comme avant ; `?freelance=` devient `?freelancerId=`, toujours ignoré pour un
  freelance. Chaque module fournit sa part par son API, contrôlée par `CurrentUser.requirePersonalDataOf` (le freelance
  lui-même ou l'Admin) : `Accounts`, `Referential`, `Timesheets`, `Absences`, `ComplianceRecords`, `AuditTrail`
  (premier type public d'`audit`), `ReminderHistory` (premier type public de `notification`). `gdpr` dépend en plus
  d'`absence`, `compliance` et `notification` (pas de cycle). Ligne `RGPD_EXPORT` : événement `Auditable` publié dans la
  transaction de l'export (et non `AuditTrail.record` proposé en 2.5 § 5.7 : `audit` ne dépend que de `shared`, l'écoute
  ne crée pas de cycle). `Content-Type: application/json;charset=utf-8` (sans espace, forme de Spring).
- `gdpr`, purge (E7) — **commande d'exploitation, pas une tâche planifiée** (écart à 2.4 § 3.1) : profil `retention`
  (`application-retention.yml`), sans serveur web, simulation par défaut, `--apply` pour exécuter, comme
  `npm run retention`. Raisons : les identifiants de `fh_retention` ne sont donnés qu'à cette commande, jamais à
  l'application web (dont `ProductionChecks` refuse justement l'appartenance à `fh_retention`) ; la première purge
  appliquée, irréversible, se lance à la main après simulation identique et sauvegarde vérifiée (2.6 § 7) ; la
  planification mensuelle reste celle de `npm run retention` (planificateur externe, image « ops »). Connexion propre :
  `RETENTION_DATABASE_USER` / `RETENTION_DATABASE_PASSWORD` (et `RETENTION_DATABASE_URL`, sinon la base de
  l'application), pool privé d'une connexion, qui n'est pas une `DataSource` de Spring ; refus si le rôle n'est pas
  membre de `fh_retention` ou s'il est superutilisateur (plus strict que `retention.ts`). Contrat `Purgeable` (shared)
  revu : `count` (lignes du rapport, libellés de `retention.ts`), `purge`, `dormant` / `anonymize` (personnes à
  anonymiser, relues dans la transaction), `referencedFiles` ; contexte `Purgeable.Run` (connexion de la purge, seuils
  calculés comme les `Date` de `retention.ts`, `FISCAL_YEAR_END_MONTH`, fichiers à supprimer après validation).
  Implémentations : `TimesheetRetention` (CRA de plus de 10 ans d'exercice clos, commentaires, signatures figées),
  `AuditRetention` (10 ans, téléchargements 1 an, sécurité 12 mois, détails des fiches anonymisées),
  `ReminderLogs` (1 an), `AbsenceRetention` (3 ans, commentaires), `ComplianceRetention` (pièces 5 ans, signature et
  pièces des personnes anonymisées, fichiers orphelins), `ReferentialRetention` (règle des comptes inactifs, fiche),
  `AccountRetention` (compte, sessions révoquées). `gdpr` n'écrit ni ne lit aucune table : il ouvre la transaction,
  pose `set_config('app.retention_purge', 'on', true)`, vérifie `fh_retention_purge()`, puis appelle les modules. La
  règle des comptes inactifs lit `"User"` depuis le référentiel, comme ses autres requêtes (liste blanche R-02, section « Tables lues par un autre module »).
  Mêmes durées, mêmes seuils (colonne `date` comparée à la date du seuil, colonne `timestamp` à l'instant, comme les
  paramètres de Prisma), mêmes anonymisations, mêmes fichiers (orphelins constatés avant la transaction, supprimés après
  validation avec les pièces et les signatures non figées ; `FileStorage.isKey` obligatoire ; `FileStorage.list` ajouté
  pour les orphelins). Pas de ligne d'audit pour la purge (comme `retention.ts` ; 2.5 § 5.7 en proposait une : point
  ouvert) ; rapport dans le journal applicatif et sur la sortie standard.

- Connexion et canal service (E8a, ADR-0030) :
  - **Connexion Entra** : `POST /api/identity/sign-in/entra`, chaîne de sécurité dédiée (la seule qui admet le jeton d'un
    utilisateur pas encore lié). Jeton d'accès en Bearer : délégué (`scp`), de l'API, du tenant, demandé par
    l'application web (`azp` ou `appid` = `freelancehub.auth.entra.web-client-id`) ; jeton d'identité dans le corps
    (`{ idToken }`) : clés du tenant, émetteur, `tid`, audience = application web, expiration, même `oid`, pas de `idp`.
    Règle de `resolveEntraUser` : compte par `oid` (refusé s'il est inactif), sinon liaison atomique par le claim `email`
    (minuscules, `trim()` de JavaScript) d'un compte actif sans identité. Réponse `{ id, sessionVersion, notice }`.
    Refus : 403 `/problems/sign-in-denied` (`ApiException.SignInDenied`), `LOGIN_DENIED` déjà journalisé, sans
    `ACCESS_DENIED` ; jeton d'accès refusé : 401 de la chaîne, rien n'est journalisé par Spring et Next.js journalise
    `LOGIN_DENIED` (de même pour 429 et pour un backend injoignable) : un refus, un seul événement.
  - **Démo** : `POST /api/identity/sign-in/dev { email }` → `{ id, name, email, sessionVersion }` (401 sans distinction
    sinon, sans événement, comme `authorize()`), et `GET /api/identity/sign-in/dev` (comptes actifs de la page de
    connexion locale, ajout à ADR-0030 : la page lisait `"User"` par Prisma). Jeton de service de développement seul
    (autorité `SERVICE_DEV`), jamais sous le profil `prod`.
  - **Événements** : `SSO_LINK`, `LOGIN` (`provider`), `LOGIN_DENIED` (`provider`, e-mail masqué par `EmailMask`,
    commun avec `notification`) : mêmes charges que Next.js. `X-Client-IP` sert à la limite « login » (20 / 5 min,
    par adresse, Entra et démo) ; il n'est pas ajouté aux charges (parité des champs, plan 2.6 § 5.1). Un seul `LOGIN`
    par connexion : Next.js n'appelle Spring qu'une fois (rappel `signIn` ou `authorize`) et le rappel `jwt` reprend le
    résultat (même objet `account` ou `user` dans `@auth/core`, `WeakMap`).
  - **Jetons de service** : local HS256 (même secret, émetteur et audience, `sub = "service:next"`, `svc = true`) ;
    production : jeton d'application Entra (pas de `scp`, appelant = application web, rôle
    `freelancehub.auth.entra.service-role`, défaut `FreelanceHub.Service`, `idtyp` = `app` s'il est présent).
    Reconnus par `ServiceTokens` (plateforme) avant le convertisseur d'identity ; authentification sans utilisateur
    (`ServiceCaller`, autorité `SERVICE`). `/api/internal/**` : jeton de service seulement ; toute API métier refuse un
    jeton de service (403, `ACCESS_DENIED`) ; un jeton d'utilisateur reçoit 403 sur `/api/internal/**`.
  - **Canal service** : `POST /api/internal/identity/users/{id}/revoke-sessions` (`sessionVersion` + 1, `LOGOUT` au nom
    du titulaire, 404 si inconnu) ; `POST /api/internal/security-events` : actions `LOGIN_DENIED`, `ACCESS_DENIED`,
    `CROSS_SITE_REQUEST_BLOCKED`, `CRON_UNAUTHORIZED`, `LOGOUT_REVOCATION_FAILED`, clés admises par action, valeurs plates
    (chaîne ≤ 256, booléen, nul, liste ≤ 10 chaînes ≤ 64), e-mail masqué exigé ; même ligne `AuditLog` que
    `securityEvent()` (valeurs nulles conservées), sans seconde ligne de journal applicatif (Next.js l'a écrite).
  - **Déconnexion côté Next.js** : jeton de l'utilisateur (renouvelé au besoin), sinon canal service, sinon erreur
    journalisée et refus local de la session par l'instance jusqu'à 24 h (`src/lib/auth/revocation.ts`) ; une seule
    révocation par déconnexion (la barre latérale ne révoque plus elle-même en mode Spring).
  - **Configuration** : `freelancehub.auth.entra.web-client-id` (`BACKEND_ENTRA_WEB_CLIENT_ID`, sinon
    `AUTH_MICROSOFT_ENTRA_ID_ID`) et `.service-role` exigés par `ProductionChecks` avec Entra ;
    `freelancehub.auth.entra.jwk-set-uri` réservé aux tests (clés de test), refusé en production. Next.js : portée
    `BACKEND_API_SCOPE` obligatoire et lisible avec `BACKEND_IDENTITY=spring` (démarrage refusé sinon) ; le jeton de
    service demande `<URI de l'API>/.default`. Inscription Entra à prévoir : rôle d'application `FreelanceHub.Service`
    attribué à l'application web (Q-35).

## Tables lues par un autre module (R-02)

Règle (`TableOwnershipTest`, risque R-02 de 2.1 § 11) : un module n'écrit que ses tables ; il ne lit ni ne verrouille
celles d'un autre module, sauf sur la liste blanche ci-dessous ; une vue n'est jamais écrite ; un nom de table n'est
jamais construit par concaténation. Le test lit les littéraux SQL des sources de chaque module (commentaires exclus),
rattache chaque table et vue à son module (2.3 § 2 ; migrations : toute table ou vue créée doit avoir un propriétaire)
et échoue aussi sur une entrée devenue inutile. Toute nouvelle lecture croisée s'ajoute ici et dans le test, avec sa
raison, ou passe par l'API du module propriétaire.

| Module | Lit | Raison |
|---|---|---|
| `identity` | `"Freelancer"` | Fiche du compte (`CurrentUser.freelancerId`), relue à chaque requête : `referential` dépend d'`identity`, l'appel inverse créerait un cycle (ADR-0024) |
| `referential` | `"User"` | Noms et e-mails des comptes (portefeuille, fiche, managers, destinataires des avis) ; règle des comptes inactifs (rétention) |
| `referential` | `reporting_po_consumption`, `reporting_contract_submissions`, `reporting_freelancer_documents` | Consommation des BC, gel des taux, état des pièces : vues V13 plutôt que les tables de `timesheet` et `compliance` (pas de cycle) |
| `timesheet` | `"Freelancer"`, `"Mission"`, `"User"` | Instantané scellé, éditeur, file, revue : périmètre et noms (freelance, manager, validateur), e-mail du manager pour l'avis de soumission |
| `timesheet` | `"PurchaseOrder"`, `"Contract"` (lecture et verrou `FOR UPDATE`) | BC et taux du CRA ; soumissions d'un même BC sérialisées et taux relus sous verrou du contrat, comme `cra/actions.ts` |
| `timesheet` | `"Signature"` | Clé de la signature courante dans la requête du document, pour un CRA sans signature figée |
| `timesheet` | `"AuditLog"` | Historique du CRA sur la page de revue (décisions, auteurs) ; `audit` n'expose pas de lecture par objet |
| `absence` | `"Freelancer"` | Titulaire de l'absence à annuler (un freelance n'annule que les siennes) |
| `compliance` | `"Freelancer"` | Existence de la fiche avant le dépôt d'une pièce par l'Admin |

`reporting` ne lit que ses vues (V13, V15). Écritures : chaque module dans ses seules tables, sans exception.

## Commandes

```bash
mvn verify                       # tous les tests (Docker requis pour Testcontainers)
mvn test -Dtest=ModularityTests  # frontières des modules + documentation dans target/spring-modulith-docs
```

Migrations (rôle propriétaire du schéma, jamais `fh_app`) :

```bash
DATABASE_URL=jdbc:postgresql://localhost:5432/freelancehub DATABASE_USER=… DATABASE_PASSWORD=… \
  mvn spring-boot:run -Dspring-boot.run.profiles=migrate \
  -Dspring-boot.run.arguments=--spring.main.web-application-type=none
```

Sur une base existante, Flyway pose une référence à la version 11 (les 11 migrations Prisma, copiées
en `V1`…`V11`) et n'exécute que les suivantes (`V12__platform_event_publication.sql`). Les nouvelles
migrations portent le nom de leur module : `V13__timesheet_….sql`. Après une migration, rejouer
`prisma/roles.sql` n'est pas nécessaire : les droits par défaut couvrent les nouvelles tables.

Purge RGPD (E7, remplace `npm run retention`) : rôle `fh_retention` de `prisma/roles.sql`, identifiants propres,
jamais ceux de l'application. Simulation par défaut (comptes seulement) ; `--apply` exécute, après simulation et
sauvegarde vérifiée. À lancer depuis le dossier qui contient `STORAGE_DIR` (fichiers orphelins), une fois par mois :

```bash
DATABASE_URL=jdbc:postgresql://…/freelancehub RETENTION_DATABASE_USER=fh_retention RETENTION_DATABASE_PASSWORD=… \
  java -jar freelance-hub-backend.jar --spring.profiles.active=retention            # simulation
#   … --spring.profiles.active=retention --apply                                     # exécution
# Développement : mvn spring-boot:run -Dspring-boot.run.profiles=retention [-Dspring-boot.run.arguments=--apply]
```

`FISCAL_YEAR_END_MONTH` (1 à 12, décembre par défaut) comme `retention.ts` ; `RETENTION_DATABASE_URL` si la purge
passe par une autre adresse que l'application. Le processus affiche le tableau des comptes puis s'arrête (code 0 ; 1 si
la purge est refusée ou échoue, transaction annulée, aucun fichier supprimé). Retour arrière (2.6 § 7) : ne plus lancer
la commande et reprendre `npm run retention` ; seule la première purge appliquée est un point de non-retour.

## Golden test du scellement

`SealingGoldenTest` vérifie que le contenu canonique, l'empreinte SHA-256 et le code HMAC calculés en
Java sont identiques octet pour octet à ceux de l'implémentation TypeScript. Les cas
(`src/test/resources/golden/seal-cases.json`) sont produits par le code TypeScript lui-même :

```bash
cd .. && GOLDEN_EXPORT=1 DATABASE_URL=postgresql://unused@localhost/x \
  npx vitest run src/__tests__/golden-seal-export.test.ts
```

Étape suivante prévue : rejouer la vérification sur les CRA scellés d'une copie de la base (codes réels),
une fois le chargement des CRA écrit dans le module `timesheet`.

## Golden test des e-mails

`MailTemplatesGoldenTest` compare les objets et textes des e-mails (et les formats de mois, de date, le masquage des
adresses, le nettoyage des en-têtes) aux cas produits par les modèles TypeScript (`src/test/resources/golden/mail-cases.json`) :

```bash
cd .. && GOLDEN_EXPORT=1 DATABASE_URL=postgresql://unused@localhost/x \
  npx vitest run src/__tests__/golden-mail-export.test.ts
```

## Conventions de développement (posées par E1, à suivre pour E2 à E8)

**Authentification (ADR-0025).** Next.js appelle Spring côté serveur avec un jeton Bearer : jeton d'accès Entra
en production (`freelancehub.auth.entra.*`), jeton HS256 local en développement et en e2e
(`freelancehub.auth.dev-token-secret` = `BACKEND_DEV_TOKEN_SECRET` côté Next.js, interdit en production).
`identity` relit le compte en base à chaque requête : `CurrentUser.get()` donne l'utilisateur (rôle, fiche
freelance). Canal service (E8a, ADR-0030) : appels de Next.js sans utilisateur, sous `/api/internal/**` seulement,
avec un jeton de service (`ServiceCaller.current()`) ; jamais d'identité d'utilisateur prise sur la parole de Next.js.

**Autorisation.** Chaque méthode publique d'API de module et chaque contrôleur commence par
`CurrentUser.get().require(Role…)` (invariant 1). Le périmètre est appliqué dans la requête SQL ; hors périmètre
= `ApiException.NotFound` (404, pas de fuite d'existence).

**Structure d'un module.** Types publics à la racine du paquet (interface d'API, records, événements) ; tout le
reste sous `internal` (dépôts `JdbcClient`, services, contrôleurs `@RestController` sous `/api/{module}`).
`allowedDependencies` mis à jour dans `package-info.java` ; aucun cycle (`ModularityTests`).

**Persistance.** `JdbcClient` partout (écart à ADR-0015 : pas de JPA ; schéma Prisma inchangé, noms entre
guillemets). Identifiants : `Ids.newId()` ; `"updatedAt" = now()` à chaque écriture (pas de valeur par défaut en
base). Verrou optimiste : colonne `version` comparée dans le `WHERE`, exposée en `ETag`, exigée en `If-Match`
(412 / 428). Nouvelles migrations : `V13__<module>_<objet>.sql` et suivantes, additives seulement.

**Erreurs.** `ApiException.*` (RFC 9457, `application/problem+json`), messages en français identiques à ceux de
Next.js quand ils sont affichés à l'utilisateur (le frontend les reprend tels quels).

**Audit et sécurité.** Un événement métier `record … implements Auditable` produit la même ligne `AuditLog` que
Next.js (même entité, action, détails) ; `audit` l'écrit dans la transaction. `SecurityEvent` pour les
événements de sécurité. E-mails : `@ApplicationModuleListener` dans `notification` (fait en E6), jamais dans le module
émetteur.

**Limites de débit.** `RateLimits.check(Limit.X, sujet)` (mêmes clés que Next.js, compteurs partagés) ; sujet =
identifiant utilisateur ou `ClientIp.of(request)` (`X-Client-IP` transmis par Next.js).

**Côté Next.js.** `usesSpring("<module>")` (`src/lib/backend/modules.ts`) dans chaque Server Action, requête et
route du module ; `backend()` / `backendFile()` (`src/lib/backend/client.ts`) ; mêmes valeurs de retour qu'avant
(`FormState`, objets de page) ; `BackendError` traduit vers les mêmes messages. `revalidatePath` reste dans Next.js.

**Tests de sortie d'une étape.** `mvn verify` vert (dont `ModularityTests`), tests `*IT` du module
(Testcontainers, `support/TestTokens`, `support/EntraTestKeys`, `support/Fixtures`), `TableOwnershipTest` ;
e2e 36/36 dans les deux positions :

```bash
(cd backend && mvn -q package -DskipTests)
E2E_DATABASE_URL=…/freelancehub_e2e npx playwright test                                   # Next.js seul
E2E_DATABASE_URL=…/freelancehub_e2e E2E_SPRING=1 E2E_SPRING_MODULES=identity,… npx playwright test   # Spring
```

E7 en plus : parité de l'export RGPD et du pilotage (backend démarré sur la base _e2e, port 8181, jeton local des e2e)
et comparaison des simulations de purge, jamais `--apply` hors Testcontainers :

```bash
E7_PARITY=1 DATABASE_URL=…/freelancehub_e2e npx vitest run src/__tests__/parity-reporting-gdpr.test.ts
DATABASE_URL=postgresql://fh_retention:…@…/freelancehub_e2e npx tsx scripts/retention.ts            # simulation
DATABASE_URL=jdbc:postgresql://…/freelancehub_e2e RETENTION_DATABASE_USER=fh_retention RETENTION_DATABASE_PASSWORD=… \
  java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=retention   # simulation
```
