# Freelance Hub — backend Spring Modulith

Monolithe modulaire Spring Boot 4.1 / Spring Modulith 2.1 (étude : « Freelance Hub Modulith Blueprint »), issu de la
migration du backend Next.js. Depuis E8b, c'est le **seul backend** : le serveur Next.js n'est plus qu'une interface
qui appelle cette API côté serveur (jeton de l'utilisateur ou canal service). Il n'a aucun accès à la base, au SMTP ni
au stockage des fichiers, et ne détient aucun identifiant de base. Le schéma PostgreSQL reste celui de l'application
historique (tables entre guillemets) ; Flyway est le seul outil de migration.

## État

| Étape (blueprint) | État |
|---|---|
| Fondations : `shared`, `platform`, Flyway, CI | fait |
| Scellement (`timesheet/internal/sealing`) + golden test | fait (portage pur, branché à la base en E4) |
| E1 `identity` : serveur de ressources (jeton Entra ou jeton local), `/api/identity/me`, déconnexion ; `audit` ; aiguillage Next.js | fait — 34/34 e2e avec `BACKEND_IDENTITY=spring` |
| E2 `calendar` (fériés, règles de calendrier) et `referential` (A-09 à A-15, portefeuille, fiche, missions, API `Referential` pour E4) | fait — drapeaux `BACKEND_CALENDAR`, `BACKEND_REFERENTIAL` |
| E3 `absence` (A-07, A-08, plan de charge, capacité) et `compliance` (signature, pièces, `FileStorage` dans `platform`) | fait — `BACKEND_ABSENCE`, `BACKEND_COMPLIANCE` |
| E4 `timesheet` : brouillon (verrou optimiste, rejeu idempotent), soumission (gel, scellement en base), décisions, « Tout valider », file, éditeur ; API `SealedTimesheets` pour E5 | fait — `BACKEND_TIMESHEET` ; golden test sur codes réels 4/4 (`RealCodesGoldenIT`) |
| E5 `documents` : PDF une page (PDFBox, polices standard, crénage AFM comme pdfkit), Code 128 (ZXing), Excel (POI), export mensuel, vérification publique `GET /api/verify/{code}` | fait — `BACKEND_DOCUMENTS` ; comparaison visuelle sur 10 CRA de la base _e2e : ≤ 0,18 % de pixels différents (60 dpi), Excel identique sur 2 088 cellules |
| E6 `notification` : e-mails après commit (`@ApplicationModuleListener`, registre JDBC), reprise des publications en échec, relances J-3 / retard planifiées (ShedLock) | fait — `BACKEND_NOTIFICATION` côté Next.js ; textes identiques à l'octet (`MailTemplatesGoldenTest`) ; SMTP coupé pendant une soumission : la soumission aboutit, l'e-mail part au retour du service (`NotificationIT`) |
| E7 `reporting` (tableau de bord et alertes du pilotage, vues `reporting_*`) et `gdpr` (export RGPD, purge de rétention par les `Purgeable` des modules, commande d'exploitation `retention`) | fait — `BACKEND_REPORTING`, `BACKEND_GDPR` ; export et tableau de bord identiques à Next.js sur la base _e2e, seed puis jeu enrichi (journal jsonb imbriqué, relances, BC dépassé, listes de plus de 3 noms) : 12 exports sur 12, 4 profils de pilotage sur 4 ; simulation de purge : mêmes 9 comptes que l'ancien `scripts/retention.ts` sans `--apply` (critère E7) ; application testée sur Testcontainers seulement (`GdprIT`) |
| E8a connexion et canal service par Spring (ADR-0030) ; règle de propriété des tables (risque R-02) | fait — `POST /api/identity/sign-in/entra` (jetons Entra de l'utilisateur, liaison du compte) et `/api/identity/sign-in/dev` (démo) ; canal service `/api/internal/**` (révocation des sessions, événements de sécurité détectés par Next.js) ; `TableOwnershipTest` (écritures croisées interdites, lectures croisées sur liste blanche) ; e2e 36/36 dans les deux positions (`ServiceChannelIT`, `IdentityIT`) |
| E8b retrait de Prisma et des aiguillages : Spring seul backend | **fait sur la branche le 26 nov. 2026** — Next.js sans base ni Prisma (`src/lib/db.ts`, client généré, requêtes, PDF / Excel, scellement, stockage, envoi d'e-mails et route cron supprimés ; drapeaux `BACKEND_<MODULE>` retirés) ; outillage sans Prisma (Flyway seul, seed node-postgres, rôles `backend/db/roles.sql`, purge par le profil `retention`, image `backend/Dockerfile`) ; notification et relances actives par défaut ; API métier : application appelante Entra contrôlée (`azp` / `appid`) ; e2e 36/36 avec Spring seul, `mvn verify` vert. **Rodage de 2 semaines en production non fait** (décision du propriétaire du 24 nov. 2026) : retour arrière = redéploiement de la version précédente (plan 2.6, § 7) |

Les 13 modules existent comme paquets avec leurs dépendances autorisées (`package-info.java`). Écarts au
blueprint :

- `identity` n'écoute pas `FreelancerDeactivated` (cycle avec `referential`) : `referential` appelle
  `Accounts.setActive` d'`identity`, qui révoque les sessions dans la même transaction (ADR-0024).
- `audit` ne dépend que de `shared` : il écoute les événements `Auditable` et `SecurityEvent`.
- `referential` lit la consommation des BC, le gel des taux et l'état des pièces dans des **vues** SQL
  (`V13__reporting_read_views.sql` : `reporting_po_consumption`, `reporting_contract_submissions`,
  `reporting_freelancer_documents`) plutôt que dans les tables de `timesheet` et `compliance` (pas de cycle).
- `GET /api/calendar/holidays` est public (données publiques, utilisées par la page publique de vérification).
- E-mails d'absence : `absence` publie `AbsenceDeclared` / `AbsenceCancelled` avec les managers à prévenir ; le module
  notification envoie l'e-mail après commit. La réponse de l'API porte toujours la liste des managers (message affiché
  par Next.js : « Votre manager est prévenu »).
- Signature : réencodage PNG, rognage et réduction en Java (ImageIO) ; l'orientation EXIF des JPEG n'est pas
  appliquée (sharp le faisait). Mémoire bornée (E8-SEC-05) : dimensions lues dans l'en-tête et refusées au-delà de
  4 Mpx avant tout décodage (signature finale ≤ 600 × 240) ; pas de copie pleine taille de l'image décodée ; au plus
  2 décodages simultanés par instance, hors transaction (`ImageSlots`), sinon 503 `/problems/busy` (`Retry-After: 5`).
- Stockage : `freelancehub.storage.dir` (`STORAGE_DIR`, relatif au répertoire courant) ; mêmes dossier et format de clés
  que l'ancienne implémentation Next.js : les fichiers déjà déposés sont lus tels quels.

- **Fuseau** : JVM et sessions PostgreSQL en UTC (`main`, `hikari.connection-init-sql`, `-Duser.timezone=UTC` des
  tests). Les colonnes `timestamp(3)` du schéma historique sont en UTC sans fuseau ; sans ce réglage, `now()` et les
  conversions JDBC décalaient d'une à deux heures les dates écrites par Spring (corrige aussi E1 à E3).
- `timesheet` (E4) : endpoints par clé naturelle en plus du contrat 2.4 — `PUT /api/timesheets/draft` et
  `POST /api/timesheets/submit` (`{ poId, month, version }`), mêmes règles que les anciennes actions `saveDraft` /
  `submitTimesheet` (le brouillon n'existe qu'à la première saisie non vide, en une seule transaction). Les routes par
  identifiant (`PUT …/{id}/days`, `POST …/{id}/submit`, `…/decision`) exigent `If-Match`. Ajouts :
  `GET …/queue/counts`, `GET …/pending-count`, `GET …/{id}/review`, `GET /api/timesheets`. Contrôles non satisfaits :
  400 `/problems/timesheet-invalid` avec `issues[]` (codes de `src/lib/domain/cra-editor.ts`).
- `timesheet` lit en SQL les tables du référentiel (noms, BC, manager, contrat) pour l'instantané scellé et la
  file ; il n'écrit que `Timesheet` et `TimesheetDay`. Lectures admises par la règle des tables (risque R-02) : section « Tables lues par un autre module ».
- E-mails de soumission et de décision : module notification, après commit. Le champ `notice` des réponses
  (soumission, décision, connexion Entra) n'est plus lu par Next.js depuis E8b ; il est conservé (contrat d'API
  inchangé, point ouvert).
- Golden test sur codes réels : `RealCodesGoldenIT`, connexion en lecture seule, activé par `GOLDEN_DB_URL` et
  `GOLDEN_SECRET`. Le golden test inverse d'E4 (codes scellés par Spring vérifiés par la page TypeScript) n'a plus
  d'objet depuis E8b : Spring scelle et vérifie seul ; le parcours e2e vérifie toujours le code du PDF validé sur
  `/verify`.

- `documents` (E5) : `GET /api/documents/timesheets/{id}.pdf[?download]`, `….xlsx`, `GET /api/documents/monthly?month=AAAA-MM`,
  `GET /api/verify/{code}` (public, limite « verify » par `X-Client-IP`, format validé avant toute requête, 404 si inconnu
  ou mal formé, champs limités à ceux de la page /verify). Le PDF est un portage ligne à ligne de l'ancien `pdf.ts` sur
  une surface aux conventions de pdfkit (`Canvas`) : crénage AFM lu dans les fichiers AFM complets (PDFBox les charge
  sans crénage), espacement des lettres compté sur chaque caractère, coupure des URL après « / ». Enregistré sans flux
  d'objets (comme pdfkit) : le contrôle `/Type /Page` du parcours e2e reste valable. Écarts visuels restants : quelques
  lettres du bandeau espacé décalées de moins d'un point, anticrénelage du filigrane. Excel : seules les cellules
  d'en-tête n'héritent pas du format numérique de la colonne (ExcelJS l'y appliquait ; sans effet visible).
- Next.js garde le refus intersite (`Sec-Fetch-Site`) et la session (`authorize()`) avant d'appeler Spring ; les
  limites de débit sont appliquées par Spring seul. La page `/verify/[code]` reste en Next.js : elle contrôle le format
  de la référence puis lit `GET /api/verify/{code}`.

- `notification` (E6), **seul expéditeur depuis E8b** : `freelancehub.notification.enabled` (`NOTIFICATION_ENABLED`)
  et `freelancehub.notification.reminders.enabled` (`NOTIFICATION_REMINDERS_ENABLED`) sont **vrais par défaut**
  (`matchIfMissing`) ; désactivables pour les tests (`src/test/resources/application.yml`, qui remplace celui de
  l'application sur le classpath des tests ; e2e : relances non planifiées) et pour les tâches ponctuelles (profils
  `migrate`, `retention`) ; refusés à faux en production (`ProductionChecks`). Relances : `reminders.cron`, défaut
  `0 0 8 * * *`, fuseau Africa/Casablanca ; plus de route cron côté Next.js (supprimée, 404) ni de déclencheur HTTP côté
  Spring (contrat 2.4 : R-07 supprimée) ; une journée se rejoue par `Reminders.run(date)` (tests).
- E-mail de liaison SSO (E8a) : la liaison est faite par Spring ; `identity` publie `IdentityEvents.AccountLinked` dans
  la transaction de la liaison et `notification` envoie l'e-mail après commit (écoute `notification.account-linked`).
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
  Échecs définitifs (adresse illisible, destinataire refusé en 5xx) : journalisés masqués et abandonnés.
  Reprise : `PublicationRetry` (chaque minute, publications en échec dont la dernière tentative a plus de 5 minutes,
  20 en vol au plus) ; republication au redémarrage ; reprise interrompue (`RESUBMITTED` depuis 30 min) repassée en
  échec (`staleness`). Sonde de santé SMTP désactivée : un SMTP en panne ne rend pas l'application indisponible.
- SMTP : `SMTP_URL` lu comme l'ancien `smtpOptions()` de Next.js (465 / 587, STARTTLS exigé hors `smtps`, identifiants
  décodés comme `decodeURIComponent`, certificat et nom d'hôte vérifiés). JavaMail n'a pas de délai d'accueil
  distinct : connexion 5 s, lecture et écriture 10 s (l'accueil relève du délai de lecture). Schéma autre que
  `smtp`/`smtps` ou `MAIL_FROM` illisible refusés au démarrage (message sans la valeur). Sans `SMTP_URL`, journal seul
  hors production ; `freelancehub.mail.enabled=false` force le journal seul (e2e), interdit en production.
  `ProductionChecks` exige `SMTP_URL`.
- Verrous ShedLock : `V14__notification_shedlock.sql`, fournisseur JDBC à l'heure de la base ; tâches
  `notification-reminders` et `notification-retry`.
- Modèles : identiques à l'octet à ceux de l'ancien `notify.ts` (fixtures figées, section « Golden tests »).

- `reporting` (E7) : `GET /api/reporting/dashboard` renvoie l'objet du tableau de bord (période, retard, KPI, clôture,
  BC actifs, **alertes comprises** : un seul appel pour la page /pilotage) ; `GET /api/reporting/alerts`, les alertes
  seules. Manager (ses missions), Admin, Finance (`PILOTAGE_VIEWERS`) ; date du jour calculée par Spring (même fuseau
  métier). Lectures dans des vues du module seulement : `V15__reporting_dashboard_views.sql` (`reporting_missions`,
  `_purchase_orders`, `_contracts`, `_freelancers`, `_timesheets`, projections d'une table) et celles de V13
  (`reporting_po_consumption`, `reporting_freelancer_documents`). Les jointures, faites dans les requêtes du module, sont
  calquées sur celles de l'ancienne implémentation Prisma : les listes de noms des alertes (« A, B, C et 2 autre(s) »)
  sortent dans le même ordre, qui dépend du plan de PostgreSQL. Réutilisation plutôt que duplication : règles `Health`
  du référentiel (niveau des BC, état des pièces, seuils ; ajout de `Health.poRatio`), d'où la dépendance `reporting` →
  `referential` (pas de cycle) ; `BusinessCalendar.closingPeriod` / `closingDeadline`. Côté Next.js, `dashboard()`
  (`src/lib/queries/referential.ts`) lit cette réponse. Une alerte sans lien porte `href: null`.
- `gdpr`, export (E7) : `GET /api/gdpr/export[?freelancerId=]`, mêmes champs dans le même ordre que l'ancienne route
  Next.js, mêmes formats (`Date.toJSON`, colonne `date` = minuit UTC), texte identique à `JSON.stringify(…, null, 2)`
  (`JsJson`), signature en PNG base64, journal sans l'identité des tiers. Limite `rgpdExport` (5 / h) appliquée par
  Spring ; Next.js garde `authorize()` (intersite, 401, 403) puis relaie (`backendFile`) et traduit 404 / 429 ;
  `?freelance=` devient `?freelancerId=`, toujours ignoré pour un freelance. Chaque module fournit sa part par son API,
  contrôlée par `CurrentUser.requirePersonalDataOf` (le freelance lui-même ou l'Admin) : `Accounts`, `Referential`,
  `Timesheets`, `Absences`, `ComplianceRecords`, `AuditTrail` (premier type public d'`audit`), `ReminderHistory`
  (premier type public de `notification`). `gdpr` dépend en plus d'`absence`, `compliance` et `notification` (pas de
  cycle). Ligne `RGPD_EXPORT` : événement `Auditable` publié dans la transaction de l'export (et non `AuditTrail.record`
  proposé en 2.5 § 5.7 : `audit` ne dépend que de `shared`, l'écoute ne crée pas de cycle).
  `Content-Type: application/json;charset=utf-8` (sans espace, forme de Spring).
- `gdpr`, purge (E7) — **commande d'exploitation, pas une tâche planifiée** (écart à 2.4 § 3.1, ADR-0031) : profil
  `retention` (`application-retention.yml`), sans serveur web, simulation par défaut, `--apply` pour exécuter. Raisons :
  les identifiants de `fh_retention` ne sont donnés qu'à cette commande, jamais à l'application web (dont
  `ProductionChecks` refuse justement l'appartenance à `fh_retention`) ; la première purge appliquée, irréversible, se
  lance à la main après simulation et sauvegarde vérifiée (2.6 § 7) ; la planification mensuelle relève d'un
  planificateur externe (cron du serveur, pipeline) qui lance l'image du backend avec ce profil. Connexion propre :
  `RETENTION_DATABASE_USER` / `RETENTION_DATABASE_PASSWORD` (et `RETENTION_DATABASE_URL`, sinon la base de
  l'application), pool privé d'une connexion, qui n'est pas une `DataSource` de Spring ; refus si le rôle n'est pas
  membre de `fh_retention` ou s'il est superutilisateur. Contrat `Purgeable` (shared) : `count` (lignes du rapport),
  `purge`, `dormant` / `anonymize` (personnes à anonymiser, relues dans la transaction), `referencedFiles` ; contexte
  `Purgeable.Run` (connexion de la purge, seuils, `FISCAL_YEAR_END_MONTH`, fichiers à supprimer après validation).
  Implémentations : `TimesheetRetention` (CRA de plus de 10 ans d'exercice clos, commentaires, signatures figées),
  `AuditRetention` (10 ans, téléchargements 1 an, sécurité 12 mois, détails des fiches anonymisées),
  `ReminderLogs` (1 an), `AbsenceRetention` (3 ans, commentaires), `ComplianceRetention` (pièces 5 ans, signature et
  pièces des personnes anonymisées, fichiers orphelins), `ReferentialRetention` (règle des comptes inactifs, fiche),
  `AccountRetention` (compte, sessions révoquées). `gdpr` n'écrit ni ne lit aucune table : il ouvre la transaction,
  pose `set_config('app.retention_purge', 'on', true)`, vérifie `fh_retention_purge()`, puis appelle les modules. La
  règle des comptes inactifs lit `"User"` depuis le référentiel, comme ses autres requêtes (liste blanche R-02, section
  « Tables lues par un autre module »). Mêmes durées, mêmes seuils, mêmes anonymisations et mêmes fichiers que l'ancien
  `scripts/retention.ts` (critère E7). Pas de ligne d'audit pour la purge (2.5 § 5.7 en proposait une : point ouvert) ;
  rapport dans le journal applicatif et sur la sortie standard.

- Connexion et canal service (E8a, ADR-0030) :
  - **Connexion Entra** : `POST /api/identity/sign-in/entra`, chaîne de sécurité dédiée (la seule qui admet le jeton d'un
    utilisateur pas encore lié). Jeton d'accès en Bearer : délégué (`scp`), de l'API, du tenant, demandé par
    l'application web (`azp` ou `appid` = `freelancehub.auth.entra.web-client-id`) ; jeton d'identité dans le corps
    (`{ idToken }`) : clés du tenant, émetteur, `tid`, audience = application web, expiration, même `oid`, pas de `idp`.
    Règle : compte par `oid` (refusé s'il est inactif), sinon liaison atomique par le claim `email` (`trim()` de
    JavaScript, **ASCII imprimable seulement**, minuscules ASCII ; comparaison exacte, aucun rabattement Unicode :
    E8-SEC-03, signe kelvin U+212A refusé) d'un compte actif sans identité. Réponse `{ id, sessionVersion, notice }`.
    Jeton d'accès émis avant la dernière révocation des sessions : voir « Révocation des jetons Entra » ci-dessous.
    Refus : 403 `/problems/sign-in-denied` (`ApiException.SignInDenied`), `LOGIN_DENIED` déjà journalisé, sans
    `ACCESS_DENIED` ; jeton d'accès refusé : 401 de la chaîne, rien n'est journalisé par Spring et Next.js journalise
    `LOGIN_DENIED` (de même pour 429 et pour un backend injoignable) : un refus, un seul événement.
  - **API métier (E8b)** : un jeton d'accès Entra n'est admis que s'il a été demandé par l'application web (`azp`, à
    défaut `appid` = `web-client-id`), comme à la connexion (`JwtConfig.apiAccessTokenValidator` ; tests
    `EntraValidatorTest`, `ServiceChannelIT`). Sans `web-client-id`, tout jeton Entra est refusé. Tout jeton doit porter
    `exp`, et un jeton d'accès Entra `iat` (E8-SEC-08 ; Spring déduirait sinon `iat` de `exp`).
  - **Révocation des jetons Entra (E8-SEC-02, V16)** : chaque révocation des sessions (déconnexion, canal service,
    activation ou désactivation, anonymisation par la purge) pose `"User"."sessionsRevokedAt"` = `now()` en même temps
    que `"sessionVersion"` + 1. `BearerUserConverter` refuse (401) un jeton d'accès Entra dont `iat` est antérieur :
    une copie du jeton n'ouvre plus l'API après la déconnexion. Les jetons locaux gardent le contrôle `sv`. Tolérance
    d'horloge, documentée : à la connexion seulement (`SignIn.SIGN_IN_CLOCK_SKEW`, 5 minutes), un jeton d'accès émis
    jusqu'à 5 minutes avant la borne est admis et la borne est ramenée à son `iat` (horloge d'Entra, secondes entières,
    `iat` éventuellement antidaté) : une reconnexion juste après une déconnexion fonctionne, et les jetons d'avant la
    révocation, d'`iat` plus ancien, restent refusés. Au-delà de 5 minutes : connexion refusée (`LOGIN_DENIED`). Côté
    Next.js, le cache des jetons renouvelés est propre à chaque session (clé : utilisateur + empreinte du jeton de
    rafraîchissement). Limite : un jeton de rafraîchissement copié permet d'obtenir un nouveau jeton (révocation côté
    Entra, Graph `revokeSignInSessions`, non faite par l'application).
  - **Démo** : `POST /api/identity/sign-in/dev { email }` → `{ id, name, email, sessionVersion }` (401 sans distinction
    sinon, sans événement), et `GET /api/identity/sign-in/dev` (comptes actifs de la page de connexion locale, ajout à
    ADR-0030). Jeton de service de développement seul (autorité `SERVICE_DEV`), jamais sous le profil `prod`.
  - **Événements** : `SSO_LINK`, `LOGIN` (`provider`), `LOGIN_DENIED` (`provider`, e-mail masqué par `EmailMask`,
    commun avec `notification`) : mêmes charges que l'ancienne implémentation Next.js. `X-Client-IP` sert à la limite
    « login » (20 / 5 min, par adresse, Entra et démo) ; il n'est pas ajouté aux charges. Un seul `LOGIN` par connexion :
    Next.js n'appelle Spring qu'une fois (rappel `signIn` ou `authorize`) et le rappel `jwt` reprend le résultat (même
    objet `account` ou `user` dans `@auth/core`, `WeakMap`).
  - **Jetons de service** : local HS256 (même secret, émetteur et audience, `sub = "service:next"`, `svc = true`) ;
    production : jeton d'application Entra (pas de `scp`, appelant = application web, rôle
    `freelancehub.auth.entra.service-role`, défaut `FreelanceHub.Service`, `idtyp` = `app` s'il est présent).
    Reconnus par `ServiceTokens` (plateforme) avant le convertisseur d'identity ; authentification sans utilisateur
    (`ServiceCaller`, autorité `SERVICE`). `/api/internal/**` : jeton de service seulement ; toute API métier refuse un
    jeton de service (403, `ACCESS_DENIED`) ; un jeton d'utilisateur reçoit 403 sur `/api/internal/**`.
  - **Canal service** : `POST /api/internal/identity/users/{id}/revoke-sessions` (`sessionVersion` + 1, `LOGOUT` au nom
    du titulaire, 404 si inconnu) ; `POST /api/internal/security-events` : actions `LOGIN_DENIED`, `ACCESS_DENIED`,
    `CROSS_SITE_REQUEST_BLOCKED`, `CRON_UNAUTHORIZED` (plus émise depuis la suppression de la route cron), `LOGOUT_REVOCATION_FAILED`,
    clés admises par action, valeurs plates (chaîne ≤ 256, booléen, nul, liste ≤ 10 chaînes ≤ 64), e-mail masqué exigé ;
    même ligne `AuditLog` qu'auparavant (valeurs nulles conservées), sans seconde ligne de journal applicatif (Next.js
    l'a écrite).
  - **Déconnexion côté Next.js** : jeton de l'utilisateur (renouvelé au besoin), sinon canal service, sinon erreur
    journalisée et refus local de la session par l'instance jusqu'à 24 h (`src/lib/auth/revocation.ts`) ; une seule
    révocation par déconnexion.
  - **Configuration** : `freelancehub.auth.entra.web-client-id` (`BACKEND_ENTRA_WEB_CLIENT_ID`, sinon
    `AUTH_MICROSOFT_ENTRA_ID_ID`) et `.service-role` exigés par `ProductionChecks` avec Entra ;
    `freelancehub.auth.entra.jwk-set-uri` réservé aux tests (clés de test), refusé en production.
  - **Contrôles de démarrage (E8-SEC-01)** : sous le profil `prod`, `ProductionChecks` vérifie la configuration en
    post-traitement de la fabrique de beans, donc avant la création de tout bean et toute connexion à la base, et
    `ProductionChecks.DatabaseRole` vérifie le rôle de connexion à la création de son bean ; base injoignable = refus.
    Les deux échouent pendant le rafraîchissement du contexte, avant que Tomcat n'ouvre son port (aucune requête servie
    par une configuration refusée ; `StartupChecksTest`). Le décodeur des jetons locaux n'est jamais construit sous
    `prod`, même si `BACKEND_DEV_TOKEN_SECRET` est posé (`JwtConfig`). Tâches `migrate` et `retention` (E8-SEC-06,
    `TaskDatabaseChecks`) : même règle `sslmode` vers une base distante, pour `DATABASE_URL` et
    `RETENTION_DATABASE_URL`, avant toute connexion ; hôte local admis, `FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT=true`
    pour un réseau privé de confiance. Next.js : portée
    `BACKEND_API_SCOPE` obligatoire et lisible avec le SSO (démarrage refusé sinon) ; le jeton de service demande
    `<URI de l'API>/.default`. Inscription Entra à prévoir : rôle d'application `FreelanceHub.Service` attribué à
    l'application web (Q-35).

- Retrait de Prisma (E8b) :
  - **Next.js** : plus aucun accès à la base ni lecture de `DATABASE_URL` ; supprimés : `src/lib/db.ts` et le client
    généré, les requêtes Prisma et les périmètres (`missionScope`, `timesheetScope`…), PDF et Excel (`pdf.ts`,
    `xlsx.ts`), scellement (`content.ts`, `auth-code.ts`, `lifecycle.ts`), stockage (`storage.ts`), envoi d'e-mails
    (`notify.ts`, nodemailer), route `POST /api/cron/reminders` et `CRON_SECRET`, aiguillage (`usesSpring`,
    `springSendsMail`, `src/lib/backend/modules.ts`). Types des énumérations dans `src/lib/domain/enums.ts` ; adresse du
    visiteur (`X-Client-IP`) dans `src/lib/client-ip.ts` ; réponse 429 dans `src/lib/documents/http.ts`. Production :
    `BACKEND_URL` exigée, en HTTPS vers un hôte distant (sauf `BACKEND_ALLOW_PLAINTEXT=true`), à la place des contrôles
    de `DATABASE_URL` et du rôle de base, désormais faits par `ProductionChecks` seul.
  - **Outillage** : schéma par Flyway seul (`V1`–`V11` identiques à l'octet aux 11 migrations Prisma, vérifié avant
    leur suppression) ; profil `migrate` devenu une tâche (sans serveur web, arrêt en fin de migration, code de sortie) ;
    rôles dans `backend/db/roles.sql` (déplacé de `prisma/roles.sql`, `flyway_schema_history` en lecture seule) ; seed
    `scripts/seed.ts` (node-postgres) ; test de verrou `e2e/support/lock-check.ts` ; purge par le profil `retention`
    (`npm run retention` et `scripts/retention.ts` supprimés) ; image `backend/Dockerfile` ; e2e avec Spring seul.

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
| `timesheet` | `"PurchaseOrder"`, `"Contract"` (lecture et verrou `FOR UPDATE`) | BC et taux du CRA ; soumissions d'un même BC sérialisées et taux relus sous verrou du contrat, comme l'ancienne action de soumission |
| `timesheet` | `"Signature"` | Clé de la signature courante dans la requête du document, pour un CRA sans signature figée |
| `timesheet` | `"AuditLog"` | Historique du CRA sur la page de revue (décisions, auteurs) ; `audit` n'expose pas de lecture par objet |
| `absence` | `"Freelancer"` | Titulaire de l'absence à annuler (un freelance n'annule que les siennes) |
| `compliance` | `"Freelancer"` | Existence de la fiche avant le dépôt d'une pièce par l'Admin |

`reporting` ne lit que ses vues (V13, V15). Écritures : chaque module dans ses seules tables, sans exception.

## Démarrage local

Ordre : PostgreSQL → migrations Flyway → données de démonstration → backend Spring → interface Next.js. Le backend lit
ses variables dans l'environnement (`backend/.env.example`) ; Next.js lit `.env` (`.env.example`), sans aucune variable
de base. Ne jamais charger les variables du backend dans le terminal de Next.js.

```bash
npm run db:up                                   # PostgreSQL 16 (Docker), port 5433
(cd backend && mvn -q package -DskipTests)      # jar : backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar
cp backend/.env.example backend/.env            # DATABASE_*, AUTH_CODE_SECRET, BACKEND_DEV_TOKEN_SECRET (≥ 32)…
set -a; . backend/.env; set +a                  # variables du backend, dans ce terminal seulement
java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=migrate   # Flyway, puis arrêt
npm run db:seed                                 # seed (mêmes variables DATABASE_* ; base de démo seulement)
java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar                                    # API sur 127.0.0.1:8080
# Autre terminal, sans les variables du backend : .env avec AUTH_SECRET, AUTH_DEV_LOGIN="true",
# BACKEND_URL=http://localhost:8080 et le même BACKEND_DEV_TOKEN_SECRET que le backend.
npm run dev                                     # http://localhost:3000 (127.0.0.1 seulement)
```

Interfaces d'écoute (E8-SEC-15) : hors de l'image Docker, le backend n'écoute que sur 127.0.0.1 (`server.address`,
`SERVER_ADDRESS`) et `npm run dev` lance `next dev -H 127.0.0.1` : ni la connexion de démo ni le backend de
développement ne sont joignables depuis le réseau local. Pour une autre interface : `SERVER_ADDRESS=…` (backend),
`npx next dev -H …` (interface), en connaissance de cause.

Développement du backend sans jar : `mvn spring-boot:run -Dspring-boot.run.profiles=migrate` (migrations), puis
`mvn spring-boot:run` (API), depuis `backend/` avec les mêmes variables.

Le seed (`scripts/seed.ts`, node-postgres) accepte `DATABASE_URL` au format node-postgres
(`postgresql://utilisateur:motdepasse@hôte:port/base`) ou au format du backend (`jdbc:postgresql://hôte:port/base` avec
`DATABASE_USER` et `DATABASE_PASSWORD`). Il vide puis recrée les données de démonstration en une transaction
(idempotent), refuse la production et toute base contenant un compte hors du domaine de démo (`SEED_FORCE=true` pour
forcer), écrit les images de signature dans `STORAGE_DIR` (défaut `storage`, relatif au répertoire courant, comme
Spring) et génère des identifiants UUIDv7 comme `Ids.newId()`. Mêmes données que l'ancien seed Prisma (empreinte de
toutes les colonnes métier identique, hors identifiants et horodatages par défaut, vérifiée sur la base _e2e).

## Commandes

```bash
mvn verify                       # tous les tests (Docker requis pour Testcontainers)
mvn test -Dtest=ModularityTests  # frontières des modules + documentation dans target/spring-modulith-docs
```

Migrations : profil `migrate`, tâche ponctuelle (rôle propriétaire du schéma, jamais `fh_app`) : applique les
migrations Flyway puis arrête le processus (code 0, non nul en cas d'échec ; sans serveur web, sans e-mails). Toujours
sans le profil `prod`, qui refuserait le rôle propriétaire.

```bash
DATABASE_URL=jdbc:postgresql://localhost:5432/freelancehub DATABASE_USER=… DATABASE_PASSWORD=… \
  java -jar freelance-hub-backend.jar --spring.profiles.active=migrate
```

Base vierge : `V1` à `V17` (et suivantes). Base existante issue de Prisma : Flyway pose une référence à la version 11
(les 11 migrations Prisma, copiées en `V1`…`V11`) et n'exécute que les suivantes. Les nouvelles migrations portent le nom
de leur module (`V18__<module>_….sql`), additives seulement. Rôles PostgreSQL : `backend/db/roles.sql` (idempotent, par
un administrateur, après les migrations) ; à rejouer après la première migration Flyway d'une base issue de Prisma
(`flyway_schema_history` créée alors, mise en lecture seule pour `fh_rw`) et après le déploiement d'E8-SEC-04 (journal
d'audit en ajout seul pour `fh_rw`) ; ensuite, les droits par défaut couvrent les nouvelles tables.

Ajouts de l'audit E8 : `V16__identity_sessions_revoked_at.sql` (borne de révocation des jetons Entra, colonne
nullable de `"User"`) ; `V17__audit_log_append_only.sql` (trigger `"AuditLog_append_only"` : ni modification ni
suppression d'une ligne du journal d'audit hors de la transaction de la purge, sur le modèle des verrous des CRA ;
supprimer un compte cité par le journal est donc refusé, les comptes sont anonymisés). Dans `roles.sql`, `fh_rw` n'a
plus que `INSERT` et `SELECT` sur `"AuditLog"` ; `fh_retention` reçoit `UPDATE (payload)` et `DELETE` (anonymisation et
durées de conservation).

Les tâches `migrate` et `retention` exigent TLS vers une base distante (`sslmode=verify-full` ou `require` dans
`DATABASE_URL` et `RETENTION_DATABASE_URL`, E8-SEC-06), comme l'application en production ; hôte local admis.

Purge RGPD (E7, seul outil de purge depuis E8b) : rôle `fh_retention` de `backend/db/roles.sql`, identifiants propres,
jamais ceux de l'application. Simulation par défaut (comptes seulement) ; `--apply` exécute, après simulation et
sauvegarde vérifiée. À lancer depuis le dossier qui contient `STORAGE_DIR` (fichiers orphelins), une fois par mois,
toujours sans le profil `prod` :

```bash
DATABASE_URL=jdbc:postgresql://…/freelancehub RETENTION_DATABASE_USER=fh_retention RETENTION_DATABASE_PASSWORD=… \
  java -jar freelance-hub-backend.jar --spring.profiles.active=retention            # simulation
#   … --spring.profiles.active=retention --apply                                     # exécution
# Développement : mvn spring-boot:run -Dspring-boot.run.profiles=retention [-Dspring-boot.run.arguments=--apply]
```

`FISCAL_YEAR_END_MONTH` (1 à 12, décembre par défaut) ; `RETENTION_DATABASE_URL` si la purge passe par une autre adresse
que l'application. Le processus affiche le tableau des comptes puis s'arrête (code 0 ; 1 si la purge est refusée ou
échoue, transaction annulée, aucun fichier supprimé). Seule la première purge appliquée est un point de non-retour
(2.6 § 7) ; il n'y a plus d'autre outil de purge depuis E8b.

## Image Docker

`backend/Dockerfile` : construction Maven puis JRE 21 Alpine, images de base épinglées par digest, utilisateur non root
(uid 10001), jar en lecture seule, stockage sur le volume `/data/storage` (`STORAGE_DIR`), profil `prod` par défaut,
sonde `/actuator/health`, écoute sur toutes les interfaces du conteneur (`SERVER_ADDRESS=0.0.0.0`), arrêt du processus
si la mémoire est épuisée (`-XX:+ExitOnOutOfMemoryError`, redémarrage par l'orchestrateur). Les tâches remplacent le profil par un argument de ligne de commande (elles s'exécutent donc
sans `prod`) :

```bash
docker build -t freelance-hub-backend backend
docker run -d --env-file backend/.env -v fh-storage:/data/storage -p 8080:8080 freelance-hub-backend          # API
docker run --rm --env-file migrate.env freelance-hub-backend --spring.profiles.active=migrate                  # migrations
docker run --rm --env-file retention.env -v fh-storage:/data/storage freelance-hub-backend \
  --spring.profiles.active=retention                                                                           # purge (simulation)
```

(`migrate.env` : rôle propriétaire du schéma ; `retention.env` : `DATABASE_URL` et identifiants `fh_retention`.)
Système de fichiers en lecture seule possible : `--read-only --tmpfs /tmp` (seuls `/data/storage` et `/tmp` sont
inscrits).

## Golden tests

Les cas de référence ont été produits par l'ancienne implémentation TypeScript (supprimée en E8b avec
`src/__tests__/golden-seal-export.test.ts`, `golden-mail-export.test.ts` et `parity-reporting-gdpr.test.ts`). Ils sont
**figés** : l'implémentation Java est désormais la référence ; ne jamais les régénérer.

- `SealingGoldenTest` : contenu canonique, empreinte SHA-256 et code HMAC identiques octet pour octet aux 10 cas de
  `src/test/resources/golden/seal-cases.json` (les codes déjà émis restent vérifiables). Codes réels : `RealCodesGoldenIT`
  (copie de la base en lecture seule, `GOLDEN_DB_URL` et `GOLDEN_SECRET`).
- `MailTemplatesGoldenTest` : objets et textes des e-mails (et formats de mois, de date, masquage des adresses,
  nettoyage des en-têtes) identiques aux cas de `src/test/resources/golden/mail-cases.json`.

## Conventions de développement (posées par E1)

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

**Persistance.** `JdbcClient` partout (écart à ADR-0015 : pas de JPA ; schéma historique inchangé, noms entre
guillemets). Identifiants : `Ids.newId()` ; `"updatedAt" = now()` à chaque écriture (pas de valeur par défaut en
base). Verrou optimiste : colonne `version` comparée dans le `WHERE`, exposée en `ETag`, exigée en `If-Match`
(412 / 428). Nouvelles migrations : `V18__<module>_<objet>.sql` et suivantes, additives seulement. Journal d'audit :
ajout seul (`AuditJournal`) ; seule la purge (`AuditRetention`, `fh_retention`) modifie ou supprime des lignes.

**Erreurs.** `ApiException.*` (RFC 9457, `application/problem+json`), messages en français affichés tels quels par
l'interface Next.js. Capacité momentanément atteinte : `ApiException.Busy` (503 `/problems/busy`, `Retry-After: 5`).
Paramètres de mois : `Checks.parseMonth` (AAAA-MM strict ; `YearMonth.parse` seul admet `+999999999-12`, hors de la
plage de PostgreSQL : 500 et SQL au journal, E8-SEC-13).

**Audit et sécurité.** Un événement métier `record … implements Auditable` produit sa ligne `AuditLog` (entité,
action, détails) ; `audit` l'écrit dans la transaction. `SecurityEvent` pour les événements de sécurité. E-mails :
`@ApplicationModuleListener` dans `notification`, jamais dans le module émetteur.

**Limites de débit.** `RateLimits.check(Limit.X, sujet)` (table `RateLimit`) ; sujet = identifiant utilisateur ou
`ClientIp.of(request)` (`X-Client-IP` transmis par Next.js, `src/lib/client-ip.ts`).

**Côté Next.js.** Chaque Server Action, page et route appelle `backend()` / `backendFile()`
(`src/lib/backend/client.ts`) après `requireRole()` / `authorize()` et la validation Zod de son entrée ; mêmes valeurs
de retour pour l'interface (`FormState`, objets de page) ; `BackendError` traduit vers les messages affichés.
`revalidatePath` / `refresh()` restent dans Next.js.

**Tests de sortie.** `mvn verify` vert (dont `ModularityTests`), tests `*IT` du module (Testcontainers,
`support/TestTokens`, `support/EntraTestKeys`, `support/Fixtures`), `TableOwnershipTest` ; e2e complets avec Spring
(la mise en place globale migre la base par le jar, lance le seed et démarre le backend sur le port 8181) :

```bash
(cd backend && mvn -q package -DskipTests)
E2E_DATABASE_URL=postgresql://…/freelancehub_e2e npx playwright test     # base dédiée (_e2e ou _test)
```
