# Audit de sécurité E8 — Freelance Hub (BFF Next.js + backend Spring Modulith)

- **Date** : 26 novembre 2026.
- **Objet** : critère de sortie de l'étape E8 du plan de migration (`docs/architecture/2.6-plan-migration.md` : « Nouvel audit
  de sécurité, même référentiel que `security/AUDIT_REPORT.md` »). Audit indépendant : les affirmations des étapes E1 à E8b
  ont été revérifiées dans le code, par des tests et par les outils.
- **Périmètre** : branche `feat/spring-modulith`, arbre de travail non commité (HEAD `e30b1f5` + changements E8a/E8b).
  - Next.js 16.4.5 (`src/`), BFF sans accès à la base ;
  - backend Spring Boot 4.1.2 / Spring Modulith 2.1.2 / Spring Security 7.1.2 (`backend/`), migrations Flyway V1–V15,
    `backend/db/roles.sql` ;
  - `Dockerfile`, `backend/Dockerfile`, `.github/workflows/`, outillage (`scripts/seed.ts`, `e2e/`).
- **Instances locales** (toutes liées à 127.0.0.1, lancées pour l'audit puis arrêtées ; base `freelancehub_e2e` seulement,
  remise à l'état du seed en fin d'audit) :
  - Spring :8181 (jetons de développement des e2e), Next.js `next dev` :3301 (connexion de démo) ;
  - Spring :8182 avec un **tenant Entra simulé** (clés RSA locales servies par un JWKS sur :8899, propriété de test
    `freelancehub.auth.entra.jwk-set-uri`) pour éprouver le chemin Entra ;
  - Spring :8183 (profil `prod`), :8184 (tas de 384 Mo), :8185 (SMTP injoignable) pour des essais ponctuels ;
  - image de production Next.js :3302 (`freelance-hub:e8-audit`, construite pour l'audit puis supprimée).
- **Méthode** : revue manuelle de toute la chaîne de sécurité Spring, de chaque contrôleur et du BFF ; tests en boîte grise
  (curl, jetons forgés, SQL sous les rôles PostgreSQL réels) ; scanners (SAST, secrets, dépendances npm et Maven, conteneurs,
  DAST, Nuclei) ; tests du projet rejoués.
- **Hors périmètre** : environnement déployé (aucun), tenant Entra réel, reverse proxy et TLS de production, SMTP réel.

## Synthèse

**Critère E8 « nouvel audit de sécurité » : satisfait.** Aucune vulnérabilité critique, élevée ni moyenne n'a été trouvée
dans la version Spring. Les 19 constats de l'audit précédent restent corrigés : 15 portés tels quels ou inchangés,
SEC-05, SEC-11 et SEC-12 corrigés autrement (par Spring), SEC-07 sans objet en production. Aucun n'a régressé.
L'audit relève **7 constats faibles et 8 informatifs**. Aucun n'est exploitable sans compte authentifié, sans accès au réseau
interne de Spring ou sans erreur de configuration.

À corriger **avant la mise en production** (effort S, sauf E8-SEC-07) : E8-SEC-01, E8-SEC-05, E8-SEC-07 et E8-SEC-11 (ce
dernier bloque le commit E8 et la CI). Le reste peut être planifié. Rappel : l'autre condition d'E8, le rodage de deux
semaines tout à `spring`, n'est pas remplie (décision du propriétaire du 24 nov. 2026) et n'entre pas dans cet audit.

**Les 5 principaux risques**
1. **E8-SEC-01 (Faible, impact critique si la condition survient)** : les jetons HS256 de développement sont activés par la
   seule présence du secret. `ProductionChecks` ne s'exécute que sous le profil `prod`, et **après** l'ouverture du port :
   un jeton ADMIN forgé a obtenu 200 pendant la fenêtre de démarrage d'une configuration refusée.
2. **E8-SEC-05 (Faible)** : un freelance peut épuiser le tas JVM avec quelques dépôts simultanés d'une signature PNG de 69 Ko
   (16 Mpx). `OutOfMemoryError` constatée avec un tas de 384 Mo.
3. **E8-SEC-02 (Faible)** : Spring n'applique pas la révocation (`sessionVersion`) aux jetons Entra. Après une déconnexion,
   le même jeton d'accès reste accepté par l'API ; seule la DAL de Next.js refuse la session.
4. **E8-SEC-03 (Faible)** : à la première liaison Entra, l'e-mail est comparé après `toLowerCase` : une adresse contenant le
   signe kelvin (U+212A) est rattachée au compte ASCII `karim.benali@…`. Le claim `xms_edov` n'est pas exigé.
5. **E8-SEC-04 (Faible)** : le rôle applicatif `fh_app` peut modifier et supprimer le journal d'audit et de sécurité.

**Vérifié et conforme** (preuves en annexe A) :
- Autorisation de chaque endpoint Spring : rôle, périmètre en SQL (404 hors périmètre), matrice de 20 endpoints × 6 comptes.
- Écritures : IDOR, `If-Match` (428 / 412), pas d'affectation de masse.
- Séparation stricte des jetons d'utilisateur et de service, dans les deux sens.
- Validation des jetons Entra (tenant simulé) : émetteur, `tid`, audience, `azp`/`appid`, `scp`, rôle de service, `idtyp`.
  Aucune confusion d'algorithme (HS256 signé avec la clé publique RSA, `alg: none`, `kid` inconnu : 401).
- Connexion Entra : jeton d'identité (audience, `oid`, expiration, signature, invités `idp`).
- Canal service : liste fermée et bornes.
- SQL : uniquement paramétré (fragments constants).
- Fichiers : clés générées, chemin confiné, type réel, réencodage, en-têtes stricts.
- Aucun jeton dans le navigateur ni dans les journaux ; e-mails masqués.
- CSRF des Server Actions ; contrôle intersite des routes.
- Révocation à la déconnexion par l'endpoint Auth.js (SEC-08).
- Limites de débit ; export RGPD sans identité des tiers.
- Modèle de privilèges de la purge (`fh_retention`).
- Connexion de démo absente de l'image de production.
- En-têtes de sécurité ; images non root, épinglées.
- Historique git sans secret (38 commits).

**Non testé ou testé partiellement**
- **Tenant Entra réel (Q-35)** : le chemin Entra a été éprouvé avec un tenant simulé, qui reproduit la forme des jetons
  v2. Le parcours OIDC complet n'a pas été testé (Auth.js ↔ Entra : PKCE, `state`, renouvellement par jeton de
  rafraîchissement). L'API doit émettre des jetons **v2** : un émetteur v1 (`sts.windows.net`) est refusé (401, vérifié).
- **Chemin de `BackendAuthError`** (renouvellement Entra refusé) : lecture du code seulement (E8-SEC-13).
- **Production réelle** : reverse proxy (`X-Forwarded-For`, `TRUSTED_PROXY_HOPS`), TLS Next.js → Spring, mémoire réelle des
  conteneurs (simulée par `-Xmx384m`), déploiement multi-instances (le refus local d'ADR-0030 est par instance).
- **Outils** : Socket (pas de `SOCKET_SECURITY_API_KEY`) ; CodeQL (exécuté seulement sur GitHub) ; OSV-Scanner directement
  sur `backend/pom.xml` (résolution transitive impossible, voir annexe B ; remplacé par l'analyse du jar).

## Statut des corrections (26 et 27 novembre 2026)

Corrections faites sur la branche `feat/spring-modulith`, commitées le 27 novembre 2026 (E8-SEC-11 corrigé ce jour-là,
avec l'accord du propriétaire). Chaque constat corrigé a un test
qui échoue sur la version auditée et passe après : les nouveaux tests d'intégration du backend, rejoués sur une copie
non corrigée du backend, échouent tous (16 cas dans 7 classes, aucun autre test touché) ; les tests unitaires des
nouvelles classes et ceux de Next.js portent sur du code nouveau. Les reproductions du rapport ont été rejouées sur des
instances locales liées à 127.0.0.1 (base `freelancehub_e2e`, tenant Entra simulé avec les clés de test de l'audit),
puis arrêtées.

| ID | Statut | Correctif (fichiers) | Test de non-régression | Reproduction rejouée |
|---|---|---|---|---|
| E8-SEC-01 | Corrigé | `platform/internal/ProductionChecks.java` : configuration vérifiée en post-traitement de la fabrique de beans, donc avant la création de tout bean, toute connexion à la base et l'ouverture du port ; rôle de connexion vérifié par `ProductionChecks.DatabaseRole` (`InitializingBean`, pendant le rafraîchissement du contexte), base injoignable = refus. `JwtConfig.java` : le décodeur HS256 n'est jamais construit sous le profil `prod`, même si le secret est posé. | `StartupChecksTest` (configuration refusée, secret de développement, base injoignable : démarrage refusé, aucun événement de démarrage du serveur web, aucune connexion TCP acceptée par une sonde pendant toute la tentative) ; `EntraValidatorTest.dev_token_decoder_is_refused_under_prod_even_with_its_secret` ; `ProductionChecksTest.unreachable_database_refuses_startup_without_naming_the_database` | Jar en `prod` avec le secret des e2e, jeton ADMIN forgé en boucle : 81 requêtes pendant la tentative, toutes refusées au niveau TCP, aucune réponse HTTP ; sortie 1, Tomcat jamais créé. Configuration valide et base injoignable : sortie 1 (« base injoignable au démarrage »), Tomcat jamais démarré. Hors correctif : un déploiement qui remplace le profil `prod` garde les jetons locaux si le secret est posé (la tâche demandait le refus sous `prod`). |
| E8-SEC-02 | Corrigé | Migration `V16__identity_sessions_revoked_at.sql` (colonne nullable `"User"."sessionsRevokedAt"`), posée avec `sessionVersion` + 1 par `AccountRepository.revoke` (déconnexion, canal service) et `setActive`, et par `AccountRetention.anonymize` ; `BearerUserConverter` refuse un jeton d'accès Entra dont `iat` précède la borne ; `SignIn` : tolérance d'horloge de 5 minutes à la seule connexion (jeton admis et borne ramenée à son `iat`, les jetons antérieurs restent refusés), au-delà `LOGIN_DENIED`. Jetons locaux : contrôle `sv` inchangé. Next.js (`src/lib/backend/token.ts`) : cache des jetons renouvelés propre à chaque session. ADR-0025 : section « Mise en œuvre » et « Conséquences » (décision inchangée). | `ServiceChannelIT` : `logout_refuses_copies_of_the_entra_access_token`, `a_new_sign_in_after_logout_works_and_tokens_from_before_stay_refused`, `sign_in_with_an_access_token_issued_well_before_the_revocation_is_refused`, `deactivation_then_reactivation_keeps_older_entra_tokens_refused` ; `src/lib/backend/__tests__/token.test.ts` | Tenant simulé : jeton de Karim, `POST /api/identity/logout` 204 (`sessionVersion` 0 → 1, borne posée), puis le **même** jeton : `GET /api/identity/me` **401**, `GET /api/gdpr/export` **401** (avant : 200). Nouvelle connexion : 200, nouveau jeton 200, ancien jeton toujours 401. Restent : jeton de rafraîchissement copié (révocation côté Entra, Graph `revokeSignInSessions`) ; tolérance de 5 minutes à confirmer sur le vrai tenant (Q-35). |
| E8-SEC-03 | Corrigé | `SignIn.linkableEmail` : claim rogné puis refusé s'il contient un caractère hors de l'ASCII imprimable ; minuscules des seules lettres ASCII ; comparaison exacte en base. | `ServiceChannelIT.first_link_refuses_a_non_ascii_email_even_if_it_folds_to_an_existing_account` (U+212A, `ı`, `ſ`, chiffre pleine largeur ; l'adresse ASCII lie toujours le compte) | Tenant simulé, e-mail `\u212Aarim.benali@demo.freelancehub.local` : **403** `/problems/sign-in-denied`, compte non lié, `LOGIN_DENIED` journalisé (avant : 200 et liaison). Non fait : `xms_edov` ou liste de domaines (recommandation de l'audit, hors demande). |
| E8-SEC-04 | Corrigé | `backend/db/roles.sql` : `REVOKE UPDATE, DELETE, TRUNCATE ON "AuditLog" FROM fh_rw, fh_app` ; `GRANT UPDATE (payload), DELETE ON "AuditLog" TO fh_retention`. Migration `V17__audit_log_append_only.sql` : trigger `"AuditLog_append_only"` (`fh_lock_audit_log`, modèle des verrous des CRA) qui refuse modification et suppression hors de la transaction de la purge (`fh_retention_purge()`). Écritures de l'application vérifiées : `AuditJournal` (INSERT seulement), `AuditRetention` (purge en `fh_retention`), aucune autre. | `GdprIT.audit_log_is_append_only_outside_the_retention_purge` ; `GdprIT.purge_simulates_then_applies_like_retention_ts` (purge appliquée en `fh_retention` : anonymisation et suppressions du journal toujours faites) ; e2e `security.spec.ts` « E8-SEC-04 : journal d'audit en ajout seul pour fh_app, purge réservée à fh_retention » | `fh_app` : `DELETE FROM "AuditLog" …` → **permission denied** (avant : `DELETE 1`) ; `UPDATE` → permission denied ; `INSERT` admis. Propriétaire du schéma : « Journal d'audit : suppression interdite » (trigger). Déploiement : rejouer `roles.sql` après les migrations. |
| E8-SEC-05 | Corrigé | `compliance/internal/SignatureImages.java` : dimensions lues dans l'en-tête et refusées au-delà de 4 Mpx avant tout décodage (signature réduite à 600 × 240, affichée à ~227 × 74 pt dans le PDF) ; plus de copie ARGB pleine taille (rognage ligne à ligne sur l'image décodée, seule l'image réduite est copiée) ; flux en mémoire. `ImageSlots.java` : 2 décodages simultanés par instance, 2 s d'attente, sinon 503 `/problems/busy` (`ApiException.Busy`, `Retry-After: 5`). `ComplianceService` : décodage hors transaction. `signature-actions.ts` : 429 et 503 affichés. Image backend : `-XX:+ExitOnOutOfMemoryError`. | `SignatureImagesTest` (PNG de l'audit refusé dès l'en-tête ; 100 000 × 100 000 aux données illisibles refusé sans décodage ; budget exact admis ; saturation → 503) ; `ComplianceIT.signature_beyond_the_pixel_budget_is_refused_before_decoding` ; `ProblemHandlerTest` | `-Xmx384m` : 4 dépôts simultanés du PNG 4000 × 4000 de 68 909 octets → **400 ×4** « Image trop grande » (avant : 500 500 200 200 et `OutOfMemoryError`) ; 4 dépôts simultanés d'un PNG 2000 × 2000 (budget maximal) → 200 ×4 ; 0 `OutOfMemoryError`. |
| E8-SEC-06 | Corrigé | `platform/internal/TaskDatabaseChecks.java` (post-traitement de la fabrique de beans, profils `migrate` et `retention`) : règle `sslmode` de `ProductionChecks` appliquée à `DATABASE_URL` et à `RETENTION_DATABASE_URL`, avant toute connexion ; hôte local admis ; `FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT=true` pour un réseau privé de confiance. | `StartupChecksTest.migrate_task_refuses_a_remote_database_without_tls_before_connecting`, `retention_task_refuses_a_remote_purge_database_without_tls`, `task_database_rule_matches_production` | `migrate` vers un hôte distant sans `sslmode` : sortie 1, 0 tentative de connexion ; `retention` avec `RETENTION_DATABASE_URL` en `sslmode=disable` : sortie 1 ; avec `verify-full` : règle franchie. Image : migration vers un hôte du réseau Docker refusée sans l'échappatoire, faite avec (17 migrations). |
| E8-SEC-07 | Corrigé (première exécution sur GitHub à vérifier) | `.github/workflows/codeql.yml` : matrice `javascript-typescript` (`build-mode: none`) et `java-kotlin` (`build-mode: manual` : JDK 21 par `setup-java`, `mvn -DskipTests compile`). `.github/workflows/security.yml` : `osv-scanner-backend` (OSV-Scanner 2.2.3 sur `backend/pom.xml`, résolution transitive par le dépôt Maven local rempli par `dependency:go-offline` et servi sur 127.0.0.1, échec si OSV retombe sur l'extraction hors ligne, seuil CVSS ≥ 7), `hadolint` (2.14.0, les deux Dockerfiles), `trivy-image` (construction des deux images, Trivy 0.71.2, `HIGH,CRITICAL`, `--exit-code 1`). Actions épinglées par SHA de commit, `permissions` minimales (`contents: read` ; `security-events: write` pour CodeQL seulement). | Validation locale : actionlint 1.7.7 (avec shellcheck) : 0 erreur ; Hadolint (commande de la CI) : 0 ; OSV sur `backend/pom.xml` avec le dépôt local : 183 paquets résolus, 0 vulnérabilité (sans lui : 429 de Maven Central, 21 paquets sur 29 non analysés, ce que le job refuse) ; Trivy (commande de la CI) sur l'image backend : 0 élevée ou critique | Non exécuté sur GitHub (pas de dépôt distant). Non faits (recommandations de l'audit hors des quatre points demandés) : Semgrep `p/java`/`p/findsecbugs` en CI, Dependabot, SBOM au build, images d'outils épinglées par digest. |
| E8-SEC-08 | Corrigé | `JwtConfig.java` : `exp` exigé par les quatre validateurs (API Entra, connexion Entra, jeton d'identité, jetons locaux) ; `iat` exigé des jetons d'accès Entra ; conversion des claims sans l'`iat` que Spring déduit de `exp` (`claimsAsIssued`). | `EntraValidatorTest` (`entra_tokens_without_expiry_or_issue_time_are_refused`, `a_missing_issue_time_is_never_deduced_from_the_expiry`, `dev_tokens_without_expiry_are_refused`) ; `IdentityIT.no_token_or_foreign_token_is_rejected_as_problem_json` ; `ServiceChannelIT.entra_access_tokens_without_expiry_or_issue_time_are_refused` | Jeton HS256 de dev sans `exp` : **401** (avec : 200) ; jeton RS256 du tenant simulé sans `exp` : **401**, sans `iat` : **401** (avant : 200). |
| E8-SEC-09 | Non corrigé | — | — | Risque accepté (ADR-0030), hors de cette passe. |
| E8-SEC-10 | Non corrigé | — | — | Question ouverte Q-42 : décision du propriétaire. |
| E8-SEC-11 | Corrigé le 27 novembre 2026 (accord du propriétaire) | `.gitleaks.toml` : entrées de chemin commentées pour `backend/src/test/resources/golden/seal-cases.json` et `backend/src/test/resources/application.yml`, entrée obsolète `src/generated/` retirée (jamais présente dans l'historique). `gitleaks:allow` sur la ligne de la clé de `src/__tests__/golden-seal-export.test.ts`, présent seulement dans le commit E0–E8a (fichier supprimé par E8b). Index nettoyé par le commit (suppressions enregistrées). Trace dans `security/AUDIT_REPORT.md` (faux positifs confirmés). | Hook pre-commit (`gitleaks git --staged`) passé sur les deux commits de la branche. | `gitleaks git` sur tout l'historique de la branche, comme le job CI : aucune détection. Les trois clés sont absentes de tout `.env` et de tout code applicatif. |
| E8-SEC-12 | Non corrigé | Images de base inchangées (consigne). | — | Pas de digest corrigé disponible le 26 novembre 2026 (Trivy 0.71.2) : `node:24-alpine` courant `sha256:116b800c3754b440ee0aa3ed2f20f5bf3d99a554bfd9adeea09ea8017f6e85f5` (Alpine 3.24.4) garde `libssl3`/`libcrypto3` 3.5.9-r0 et zlib 1.3.2-r1 (mêmes CVE) ; `eclipse-temurin:21-jre-alpine` courant = digest épinglé `sha256:5d7689f4…` (libexpat 2.10.0-r0, zlib 1.3.2-r1) ; `maven:3.9.14-eclipse-temurin-21-alpine` (construction seulement) inchangé. À reprendre à la publication des correctifs. |
| E8-SEC-13 | Corrigé | 1. `shared/Checks.parseMonth` (AAAA-MM strict) dans `CalendarController` et `AbsenceController` (même défaut). 2. `src/app/api/documents/[id]/route.ts` : identifiant UUID ou cuid exigé (`isRecordId`, 400), statuts 400, 401, 403, 404 et 429 de Spring traduits. 3. `src/lib/auth/dal.ts` : `BackendAuthError` (déplacée dans `src/lib/backend/auth-error.ts`) = session expirée, retour à `/login`. 4. `src/instrumentation.ts` : `register()` arrête le processus (code 1) sur une configuration refusée (contrôles dans `src/lib/production-config.ts`, importé seulement pour le runtime Node.js : pas d'avertissement Edge au build). | `CalendarIT.out_of_range_months_are_bad_requests_without_error_log` ; `AbsenceIT.board_refuses_out_of_range_months` ; `src/app/api/documents/[id]/__tests__/route.test.ts` (13 cas) ; `dal.test.ts` (BackendAuthError) ; `instrumentation.test.ts` (arrêt, sans valeurs) | 1. `month=%2B999999999-12` : **400**, 0 ligne ERROR, aucun SQL au journal (avant : 500, trace et SQL). 2. `GET /api/documents/..%2F..%2Fgdpr%2Fexport` : **400** (avant : 500) ; `/api/documents/mine` : **400** (avant : relais de la liste JSON). 3. Non reproduit en instance (chemin Entra réel requis, comme à l'audit) : test unitaire. 4. Serveur standalone de production, `BACKEND_URL` http distante : arrêt (code 1) dès le démarrage, aucune requête servie (avant : 500 sur toutes les routes) ; configuration valide : 200. |
| E8-SEC-14 | Non corrigé | — | — | Par conception (ADR-0030). |
| E8-SEC-15 | Corrigé | `package.json` : `next dev -H 127.0.0.1` ; `playwright.config.ts` : `next dev -p 3300 -H 127.0.0.1` ; `application.yml` : `server.address: ${SERVER_ADDRESS:127.0.0.1}` ; `backend/Dockerfile` : `SERVER_ADDRESS=0.0.0.0` (le conteneur écoute toujours sur toutes ses interfaces). | e2e 37/37 avec `next dev` et Spring liés à 127.0.0.1 | `npm run dev -- -p 3301` : « Network: http://127.0.0.1:3301 », écoute sur 127.0.0.1 seulement (avant : adresse du réseau local) ; jar sans `--server.address` : 127.0.0.1 ; image backend : écoute sur toutes les interfaces du conteneur, `/actuator/health` 200 par le port publié. |

**Changements de comportement à connaître avant le déploiement**
- Migrations `V16` et `V17` (tâche `migrate`), puis **rejouer `backend/db/roles.sql`** : `fh_rw` perd `UPDATE` et
  `DELETE` sur `"AuditLog"`, `fh_retention` reçoit `UPDATE (payload)` et `DELETE`. Supprimer un compte cité par le
  journal est désormais refusé (les comptes sont anonymisés, jamais supprimés).
- Production : l'application refuse de démarrer si la base est injoignable (redémarrage par l'orchestrateur), et
  aucun port n'est ouvert tant que les contrôles n'ont pas abouti.
- Tâches `migrate` et `retention` : `sslmode=verify-full` (ou `require`) exigé vers une base distante
  (`FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT=true` sur un réseau privé de confiance, comme le réseau Docker local).
- Entra : après une déconnexion, une désactivation ou une révocation par le canal service, Spring refuse les jetons
  d'accès émis avant ; la reconnexion fonctionne (tolérance de 5 minutes à la connexion, à confirmer sur le vrai
  tenant, Q-35). Jetons sans `exp` (ou, pour Entra, sans `iat`) refusés.
- Signature : image de plus de 4 Mpx refusée (« recadrez la signature ») ; 503 à réessayer si plus de 2 décodages
  sont en cours sur l'instance. Image backend : arrêt du processus en cas de mémoire épuisée.
- Next.js en production : une configuration refusée arrête le processus (code 1) au lieu de répondre 500.
- Développement : `npm run dev` et le backend hors de l'image n'écoutent que sur 127.0.0.1 (`SERVER_ADDRESS`,
  `next dev -H` pour une autre interface).

**Résultats après corrections**

| Vérification | Résultat |
|---|---|
| `mvn verify` (backend, Testcontainers) | 164 tests, 0 échec, 1 ignoré (`RealCodesGoldenIT`, base réelle requise), dont `ModularityTests` 2/2, `TableOwnershipTest` 4/4, `StartupChecksTest` 6/6, `ServiceChannelIT` 18/18, `GdprIT` 7/7 (avant : 137) |
| Vitest (`npm test`, Semgrep de secours) | 187/187 (23 fichiers), dont `semgrep-invariants.test.ts` 4/4 |
| `npx tsc --noEmit`, `npm run lint` | 0 erreur, 0 avertissement |
| `security/run.sh semgrep` | Tests des règles 19/19 ; 374 règles, 439 fichiers : **0 constat** |
| Semgrep, jeux ajoutés de l'audit (Java, CI, Dockerfile…) | Les 14 faux positifs déjà justifiés, aucun nouveau |
| e2e (`npx playwright test`, Spring seul) | 37/37 |
| `next build` | Réussi, sans avertissement |
| actionlint 1.7.7 ; Hadolint 2.14.0 | 0 ; 0 |
| OSV-Scanner `backend/pom.xml` (dépôt Maven local) | 183 paquets, 0 vulnérabilité |
| Trivy image backend (commande de la CI) | 0 élevée ou critique |

**Mises à jour de documentation** : faites dans `backend/README.md`, ADR-0025 (« Mise en œuvre », « Conséquences » ;
PDF du registre 2.2 régénéré), 2.3 (V16, V17, droits, version 0.4, PDF régénéré) et 2.7 (Flyway V1–V17, version 2.1,
PDF régénéré). Restent à faire : 2.4 (type de problème `/problems/busy`, 503 ; 400 de `/api/documents/[id]`),
`docs/SECURITE.md` (rejouer `roles.sql` au déploiement, `SERVER_ADDRESS`, refus de démarrer sur base injoignable),
`README.md` (`npm run dev` lié à 127.0.0.1), CLAUDE.md (invariant 6 : le décodeur des jetons locaux est refusé à sa
construction sous `prod`, à formuler par le propriétaire).

## Statut des constats SEC-01 à SEC-19

Légende : **Corrigé** (porté tel quel ou inchangé), **Corrigé autrement** (nouvelle implémentation, Spring), **Sans objet**,
**Régressé** (aucun).

| ID | Statut E8 | Implémentation actuelle | Preuve (E8) |
|---|---|---|---|
| SEC-01 | Corrigé (même condition de déploiement) | Next.js lit `X-Forwarded-For` au rang `TRUSTED_PROXY_HOPS` depuis la fin (`src/lib/client-ip.ts:11-18`) et transmet `X-Client-IP`. Spring utilise `X-Client-IP`, sinon l'adresse de la socket (`platform/ClientIp.java:13-17`). | Spring direct : `X-Client-IP` fixe → 429 à la 31e vérification. Via Next.js **sans proxy** : `X-Forwarded-For` tournant → aucune limite. C'est attendu : le proxy doit ajouter l'adresse vue, condition documentée et inchangée. Spring croit tout appelant sur `X-Client-IP` (réseau interne). Test `client-ip.test.ts` vert. |
| SEC-02 | Corrigé (porté) ; voir E8-SEC-01 et E8-SEC-04 | `backend/db/roles.sql`, `V10`/`V11` (`fh_retention_purge()` à `search_path` fixe), `ProductionChecks.verifyDatabaseRole()` (`ProductionChecks.java:139-169`), refus symétrique dans la commande de purge (`RetentionPurge.java:97-107`). | Connexion réelle `fh_app` : `SET ROLE fh_retention` refusé, `fh_retention_purge()` faux même avec `app.retention_purge=on`. Aussi refusés : objet temporaire, `CREATE` dans `public`, `TRUNCATE`, `DISABLE TRIGGER`, `COPY … PROGRAM`, écriture de `flyway_schema_history`. Purge (simulation) : refusée en superutilisateur et en `fh_app`, acceptée en `fh_retention`. Résidus : rôle non vérifié si la base est injoignable au démarrage (`ProductionChecks.java:154-156`) ; `AuditLog` modifiable (E8-SEC-04). |
| SEC-03 | Corrigé | Durée absolue `SESSION_MAX_HOURS` (10 h) dans la DAL (`src/lib/auth/dal.ts:29, 45-55`). Rôle et `active` relus par Spring à chaque requête (`BearerUserConverter.java:38`). | `dal.test.ts` vert. Un compte désactivé dans l'application est refusé à la requête suivante (`active`). La désactivation dans Entra seule ne prend effet qu'à l'expiration du jeton d'accès (60 à 90 min), quand son renouvellement échoue (voir E8-SEC-13), ou à l'échéance de 10 h. |
| SEC-04 | Corrigé | CSP à nonce (`src/proxy.ts`, `src/lib/security/csp.ts`). | Image de production : `script-src 'self' 'nonce-…' 'strict-dynamic'`, sans `'unsafe-inline'`. ZAP (production) : seul `style-src 'unsafe-inline'` (accepté). |
| SEC-05 | Corrigé autrement (Java) | `Fr.safeCell` (`documents/internal/Fr.java:81-84`) appliqué à chaque chaîne saisie (`Workbooks.java:150-189`). | `DocumentsIT.excel_is_typed_frozen_and_formula_safe` vert (`'=1+1 Zoé L'Hôte`). Revue de `Workbooks.java` : chaque chaîne saisie (nom, mission, BC, devise, code) passe par `safeCell` ; les autres cellules sont des constantes, des nombres ou des dates. |
| SEC-06 | Corrigé | npm, npx et corepack retirés de l'image Next.js. L'image backend (JRE Alpine) ne contient aucun paquet Node.js : Trivy n'y voit que des paquets Alpine et Java. | `container-test.sh` 6/6. Trivy image : 0 vulnérabilité élevée ou critique dans les deux images (moyennes : E8-SEC-12). |
| SEC-07 | Sans objet en production | exceljs n'est plus qu'une dépendance de développement (seed, tests) ; l'override `uuid ^11.1.1` est conservé. | OSV `package-lock.json` : 0 vulnérabilité. |
| SEC-08 | Corrigé (porté) ; voir E8-SEC-02 et E8-SEC-09 | `events.signOut` → `revokeWithSpring()` (`src/auth.ts:138-157, 187-194`) : jeton de l'utilisateur, sinon canal service, sinon refus local. | Copie du cookie, puis `POST /api/auth/signout` : `sessionVersion` 0 → 1. Rejeu de la copie : route → 401, page → redirection `/login` sans données. |
| SEC-09 | Corrigé (porté) | `AuthCodes.isValid` compare à temps constant avec chaque secret (`AuthCodes.java:65-67`, `Secrets.java:25`). | `SealingGoldenTest` 12/12. |
| SEC-10 | Corrigé | `__Host-authjs.session-token` en production (`src/lib/auth/cookies.ts:10`). | `cookies.test.ts` vert. En local (HTTP), noms sans préfixe comme prévu. |
| SEC-11 | Corrigé autrement ; voir E8-SEC-06 | Spring : `sslmode` exigé vers une base distante (`ProductionChecks.java:100-124`). Next.js : HTTPS exigé vers un backend distant (`src/instrumentation.ts:30-42`). | `ProductionChecksTest` 6/6. Image Next.js avec `BACKEND_URL=http://backend.internal:8080` : configuration refusée (« jetons transmis en clair »), toutes les routes en 500. Résidus : `require` admis (pas de vérification du certificat) ; tâches `migrate` et `retention` non contrôlées (E8-SEC-06). |
| SEC-12 | Corrigé autrement (Spring) | Journaux de sécurité conservés 12 mois (`AuditRetention.java:19`). Export d'accès composé par les modules (`PersonalDataExport`), sans identité des tiers. | Export de Karim : 3 `XLSX_DOWNLOAD` faits par l'admin, la finance et le manager, avec `byYou=false`, sans identifiant, nom ni e-mail du tiers. `GdprIT` 6/6. Purge simulée en `fh_retention`. |
| SEC-13 | Corrigé | CORP `same-origin`, COEP `require-corp`, COOP (`next.config.ts:14-16`). | En-têtes présents sur l'image de production (pages et API). |
| SEC-14 | Corrigé | `await requireUser()` dans l'action de déconnexion (`src/components/shell/sidebar.tsx:19`). | Revue de code ; Semgrep (règles projet) : 0 constat. |
| SEC-15 | Corrigé | `.map` supprimés au build (`Dockerfile:21-22`). | `container-test.sh` : aucune carte de sources dans `/app`. |
| SEC-16 | Corrigé | Sortie `standalone`. | Image de 202 Mo, sans outillage (`container-test.sh`). |
| SEC-17 | Corrigé | `serverActions.allowedOrigins` = hôte d'`APP_URL` (`next.config.ts:50`). | Server Action rejouée avec `Origin: http://evil.example` : « Invalid Server Actions request », session intacte. |
| SEC-18 | Corrigé | Zod sur `uploadSignature` (`src/app/(app)/cra/signature-actions.ts:12, 26`). | `semgrep-invariants.test.ts` vert. |
| SEC-19 | Corrigé (porté) | `AUTH_SECRET_PREVIOUS` (`src/lib/auth/secrets.ts:7-20`) ; `AUTH_CODE_SECRET_PREVIOUS` (`Secrets.previous`, `Secrets.java:16`) ; procédure à jour dans `docs/SECURITE.md` (secret client Entra, mots de passe `fh_app` / `fh_retention`, `SMTP_URL`). | `secret-rotation.test.ts` vert ; `SealingGoldenTest` (secrets précédents). |

## Tableau des nouveaux constats

Sévérité : Critique / Élevé / Moyen / Faible / Info (même échelle que `AUDIT_REPORT.md`). Confirmation : **CONFIRMÉ**
(reproduit localement), **PLAUSIBLE** (chemin de code établi, non reproduit). Effort : S (< ½ j), M (½–2 j), L (> 2 j).

| ID | Titre | Sév. | Confirmation | Composant | Emplacement | Preuve et scénario | Correctif recommandé | Effort |
|---|---|---|---|---|---|---|---|---|
| E8-SEC-01 | Jetons de développement activés par la seule présence du secret ; contrôles de production après l'ouverture du port | Faible | CONFIRMÉ | Spring `platform` | `JwtConfig.java:51` ; `AuthProperties.java:50` ; `ProductionChecks.java:28-29, 51, 86-87, 154-156` ; secret e2e public `e2e/spring.ts:13` | Jar lancé en profil `prod` avec `BACKEND_DEV_TOKEN_SECRET` (secret e2e). Tomcat sert à 10:04:28.471, `ProductionChecks` (`ApplicationRunner`) arrête l'application à 10:04:28.577. Dans cette fenêtre, `GET /api/identity/me` avec un jeton HS256 ADMIN forgé → **200**. Si le profil `prod` est remplacé par erreur, aucun contrôle ne s'exécute et le décodeur HS256 reste actif en permanence. Si la base est injoignable au démarrage, la vérification du rôle est sautée sans nouvelle tentative. Scénario : secret de dev en production (par exemple celui, public, des e2e) + accès réseau à Spring → usurpation de n'importe quel compte, à chaque redémarrage ou en continu. Équivalent Spring de F7 (connexion de démo conditionnée au seul `NODE_ENV`). | Refuser la création du décodeur HS256 si le profil `prod` est actif ou si `entra.tenant-id` est renseigné ; l'activer seulement sur opt-in (profil `dev`/`e2e`). Exécuter les contrôles **avant** le démarrage du serveur web (`InitializingBean` / `SmartInitializingSingleton`) et échouer si la base est injoignable. Liste de refus des secrets de test connus. Test : démarrage `prod` + secret = échec avant toute réponse HTTP. | S |
| E8-SEC-02 | Révocation (`sessionVersion`) non appliquée par Spring aux jetons Entra | Faible | CONFIRMÉ (tenant simulé) | Spring `identity` | `BearerUserConverter.java:45-51` (chemin Entra : `oid` seul) ; `IdentityController.java:44-49` (« y compris des copies du jeton ») ; contrôle uniquement dans `src/lib/auth/dal.ts:33-37` | Jeton d'accès délégué de Karim → `POST /api/identity/logout` 204 (`sessionVersion` 0 → 1). Le **même** jeton reste accepté : `GET /api/identity/me` 200 et `GET /api/gdpr/export` 200. Un jeton de dev est, lui, refusé (claim `sv`). Scénario : un jeton Entra copié (journal, outil de débogage, Next.js compromis) reste utilisable directement contre Spring jusqu'à son expiration (60–90 min) malgré la déconnexion ou un changement de droits enregistré par révocation. | Horodater la révocation (`User.sessionsRevokedAt`, posé par `revoke` et `setActive`) et refuser dans `BearerUserConverter` les jetons Entra dont `iat` est antérieur. Corriger le commentaire. À la désactivation, révoquer aussi les jetons de rafraîchissement côté Entra (Graph `revokeSignInSessions`). | S |
| E8-SEC-03 | Première liaison Entra par l'e-mail : rabattement Unicode, domaine non vérifié | Faible | CONFIRMÉ techniquement ; exploitabilité PLAUSIBLE | Spring `identity` | `SignIn.java:76-79` (`jsTrim(email).toLowerCase(Locale.ROOT)`) ; `AccountRepository.java:65` | Tenant simulé : jeton d'identité dont l'`email` vaut `\u212Aarim.benali@demo.freelancehub.local` (caractère U+212A, signe kelvin, à la place du K ASCII ; JSON échappé) → 200, compte `karim.benali@…` lié au nouvel `oid`, `SSO_LINK` + `LOGIN` journalisés. Les autres contrôles tiennent (invité `idp`, mauvaise audience, `oid` différent, jeton expiré ou d'une autre clé, `preferred_username` seul : 403). Scénario : une personne qui peut fixer l'attribut `mail` dans le tenant (administrateur) attribue une adresse Unicode équivalente à celle d'un compte applicatif jamais lié. L'unicité Entra/Exchange ne la détecte pas, et le compte applicatif, même ADMIN, est pris à la première connexion. Le titulaire reçoit l'e-mail `AccountLinked`. | À la liaison, refuser toute adresse non ASCII (ou dont la forme NFKC + minuscules diffère de la forme brute). Exiger `xms_edov = true` (claim optionnel) ou un domaine de la liste blanche. Pour les comptes privilégiés, pré-provisionner `entraOid` (administrateur ou lien d'invitation) plutôt que lier par e-mail. | S |
| E8-SEC-04 | Journal d'audit et de sécurité modifiable par le rôle applicatif | Faible | CONFIRMÉ | Base (`roles.sql`) | `backend/db/roles.sql:39, 53` (DML complet de `fh_rw`, y compris sur `"AuditLog"`) ; seules écritures légitimes : `AuditRetention.java:48, 59` (rôle `fh_retention`) | Connexion réelle `fh_app` : `UPDATE "AuditLog" …` et `DELETE FROM "AuditLog" …` acceptés (transactions annulées). Aucun code de l'application web ne modifie ni ne supprime le journal. Scénario : une injection SQL ou la fuite des identifiants `fh_app` permet d'effacer les traces (`LOGIN`, `ACCESS_DENIED`, décisions sur les CRA), alors que les CRA figés sont protégés par triggers. | `REVOKE UPDATE, DELETE, TRUNCATE ON "AuditLog" FROM fh_rw; GRANT UPDATE, DELETE ON "AuditLog" TO fh_retention;` dans `roles.sql`. Étendre le test e2e SEC-02. | S |
| E8-SEC-05 | Épuisement de la mémoire par le dépôt de signature | Faible | CONFIRMÉ | Spring `compliance` | `SignatureImages.java:23` (16 Mpx), `:45-46` (décodage complet), `:54` (copie ARGB pleine taille) ; `ComplianceService.java:88-94` ; `application.yml:4-6` (threads virtuels, aucune borne de concurrence) | PNG uni de 69 Ko = 4000 × 4000 px, accepté. Instance avec `-Xmx384m` (≈ conteneur de 512 Mo avec le `MaxRAMPercentage=75` de l'image) : un dépôt prend 0,49 s, après quoi le tas occupé atteint ~225 Mo (sur 265 Mo engagés) ; 4 dépôts simultanés → 2 réponses 500 `OutOfMemoryError: Java heap space` (`SignatureImages.java:54`). La limite de 10 dépôts par heure compte les requêtes sans borner leur concurrence : un seul freelance peut envoyer ses 10 dépôts en même temps. Scénario : OOM répétés, échecs des requêtes des autres utilisateurs, état dégradé possible de la JVM (tâches planifiées, pool de connexions). | Plafonner à la taille utile (≈ 4 Mpx). Décoder en sous-échantillonnant (`ImageReadParam.setSourceSubsampling`) vers ≤ 1200 × 480. Rogner et réduire avant toute copie pleine taille. Sérialiser le traitement d'image (sémaphore de 2, comme `Mailer`). Ajouter `-XX:+ExitOnOutOfMemoryError` à l'image. | S |
| E8-SEC-06 | Tâches d'exploitation (`migrate`, `retention`) sans exigence TLS vers la base | Faible | CONFIRMÉ (lecture du code ; « à surveiller » dans ADR-0031) | Spring `gdpr`, profil `migrate` | `RetentionConfiguration.java:38-48` (URL utilisée telle quelle) ; `application-migrate.yml` ; `ProductionChecks.java:28` (contrôle `sslmode` limité au profil `prod`, que ces tâches remplacent) | Les identifiants du propriétaire du schéma (`migrate`) et de `fh_retention`, seul rôle capable de lever les verrous des CRA, partent en clair vers une base distante si `sslmode` est omis. | Appliquer `databaseTransportProblem` aux profils `migrate` et `retention` (`DATABASE_URL` et `RETENTION_DATABASE_URL`), avec la même échappatoire `FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT`. Préférer `verify-full`. | S |
| E8-SEC-07 | Chaîne de sécurité de la CI incomplète pour le backend Java et les images | Faible | CONFIRMÉ | CI | `.github/workflows/codeql.yml:23` (`javascript-typescript` seul) ; `security.yml:29` (jeux Semgrep TypeScript ; Java seulement via `p/owasp-top-ten`) ; `security.yml:56-58` (OSV sur `package-lock.json` seul) ; aucun job Hadolint ni Trivy image | OSV-Scanner sur `backend/pom.xml` : résolution transitive en échec (429 de Maven Central, versions gérées par le BOM), 21 paquets sur 29 non analysables. Seule l'analyse du jar (118 paquets) est fiable. En CI, Trivy fs résout le pom en ligne : c'est le seul garde-fou Maven. Les images ne sont scannées qu'en local (`security/run.sh container`). | CodeQL `java-kotlin` ; Semgrep `p/java` et `p/findsecbugs` sur `backend/` ; SBOM produit au build (`cyclonedx-maven-plugin`) analysé par OSV ou Trivy ; jobs Hadolint et Trivy image pour les deux Dockerfiles ; Dependabot (npm, maven, docker, github-actions) ; images d'outils épinglées par digest. | M |
| E8-SEC-08 | Jetons sans `exp` acceptés | Info | CONFIRMÉ | Spring `platform` | `JwtConfig.java:99, 131, 144` (`JwtValidators.createDefaultWithIssuer` : `exp` vérifié s'il est présent, non exigé) | Jeton HS256 de dev sans `exp` → 200. Jeton RS256 du tenant simulé sans `exp` → 200. Impact nul tant que les clés ne fuient pas (Entra émet toujours `exp`), mais un jeton de dev sans expiration resterait valable indéfiniment. | Ajouter `new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull)` aux trois validateurs. | S |
| E8-SEC-09 | Déconnexion pendant une indisponibilité de Spring : refus local, perdu au redémarrage | Info (risque accepté, ADR-0030) | CONFIRMÉ | Next.js | `src/auth.ts:154-156` ; `src/lib/auth/revocation.ts` | Copie du cookie de Thomas ; Spring arrêté ; `POST /api/auth/signout` → révocation impossible. `LOGOUT_REVOCATION_FAILED` est écrit sur stderr seulement, pas dans `AuditLog` (`SECURITY_EVENT_NOT_RECORDED`). Spring relancé : la copie est refusée (401) par la même instance. Next.js relancé : la copie est **acceptée (200)**, `sessionVersion` toujours à 0. | Rejouer la révocation par le canal service jusqu'au succès (file en mémoire + nouvelle tentative périodique), puis journaliser `LOGOUT`. En multi-instances, stockage partagé des révocations en attente. | M |
| E8-SEC-10 | Données personnelles au repos dans les publications d'événements en échec | Info | CONFIRMÉ | Spring `absence`, `notification` | `AbsenceEvents.java:19, 24` (nom et e-mail des managers, nom du freelance, type d'absence) ; `TimesheetEvents` (motif de rejet) ; `PublicationRetry.java:38` (reprises sans fin) ; aucun `Purgeable` pour `event_publication` | SMTP coupé (instance :8185), puis déclaration d'un arrêt maladie : une ligne `event_publication` `FAILED` contient en clair le nom du freelance, le type `SICK`, le nom et l'e-mail du manager. Elle reste tant que l'envoi échoue, hors purge RGPD et hors export d'accès. | Événements minimaux (identifiants ; destinataires relus au traitement comme les autres écouteurs). Alerte puis abandon ou archivage au-delà d'un délai (ex. 7 jours). Purge par la commande `retention`. | S |
| E8-SEC-11 | Fixtures de test détectées par Gitleaks : pre-commit et CI bloqués | Info | CONFIRMÉ | Dépôt / CI | Index git : `backend/src/test/resources/application.yml:11`, `backend/src/test/resources/golden/seal-cases.json:2`, `src/__tests__/golden-seal-export.test.ts:12` (fichier supprimé de l'arbre mais encore indexé, statut `AD`, comme `src/lib/backend/modules.ts`) | `gitleaks git --staged` : 3 détections `generic-api-key`, toutes des secrets de test (même empreinte que le cas golden). `core.hooksPath=.githooks` est actif : le commit E8 sera refusé et le job `gitleaks` de `security.yml` échouera. Pour la même raison (fichiers indexés mais absents de l'arbre), la partie arbre de travail de `security/run.sh secrets-history` s'arrête en erreur (code 123), sans rien analyser. | Vérifier qu'aucun de ces secrets n'est utilisé ailleurs, puis ajouter une entrée justifiée dans `.gitleaks.toml` (procédure de `security/README.md`) ou `gitleaks:allow`. Retirer de l'index les fichiers supprimés. | S |
| E8-SEC-12 | Images de base : vulnérabilités moyennes du système | Info | CONFIRMÉ | Conteneurs | `Dockerfile:9` ; `backend/Dockerfile:14-15` (digests épinglés) | Trivy image, Next.js (Alpine 3.24.3) : 0 élevée ou critique, 7 moyennes, 4 faibles (`libssl3`/`libcrypto3` 3.5.9-r0, corrigé en r1 : CVE-2026-107496, -95691, -95692 ; zlib CVE-2026-4738). Backend (Alpine 3.24.4) : 0 élevée ou critique, 4 moyennes (libexpat 2.10.0, corrigé en 2.11.0 : CVE-2026-124317, -128241, -134703 ; zlib CVE-2026-4738). | Mettre à jour les digests (`docker buildx imagetools inspect`), chaque mois. Envisager un JRE distroless (sans `nc` ni `wget`). | S |
| E8-SEC-13 | Robustesse : erreurs non traitées (500) | Info | voir détail | Spring `calendar` ; Next.js | `CalendarController.java:29` ; `src/app/api/documents/[id]/route.ts:15` ; `src/lib/auth/dal.ts:39-40` ; `src/instrumentation.ts:20` | 1. `GET /api/calendar/holidays?country=MA&month=%2B999999999-12`, public et sans jeton : 500 et trace ERROR (avec le SQL) dans le journal — CONFIRMÉ. 2. `GET /api/documents/..%2F..%2Fgdpr%2Fexport` (Next.js) : 500, car le 400 de Tomcat n'est pas traduit ; `/api/documents/mine` relaie la liste JSON des pièces de l'utilisateur (confusion de route, sans fuite) — CONFIRMÉ. 3. `BackendAuthError` (jeton Entra expiré et non renouvelable) n'est pas intercepté par la DAL : page d'erreur au lieu de `/login` — PLAUSIBLE. 4. Image Next.js avec une configuration de production invalide : le processus ne s'arrête pas et toutes les routes répondent 500 (fermé, mais la documentation annonce un refus de démarrer) — CONFIRMÉ. | Valider la plage du mois (`^\d{4}-(0[1-9]\|1[0-2])$`). Dans les routes de fichiers, traduire les 400 et valider le format des identifiants (UUID). Traiter `BackendAuthError` comme une session expirée. Arrêter le processus (`process.exit(1)`) si `register()` échoue. | S |
| E8-SEC-14 | Canal service : intégrité des événements transmis par Next.js | Info (par conception, ADR-0030) | CONFIRMÉ | Spring `audit` | `SecurityEventsController.java:70` (tout `actorId` existant admis) ; `:43` (`***@` suivi de n'importe quel domaine de ≤ 253 caractères admis comme « e-mail masqué ») | `ACCESS_DENIED` attribué à un autre utilisateur → 204. `"email":"***@camille.rey.demo.freelancehub.local"` → 204. CR/LF stockés échappés en jsonb, sans ligne de journal Spring : pas d'injection de journal. Liste fermée, clés, types, tailles et `NUL` : tous refusés (400). Si Next.js est compromis : faux événements au nom de n'importe quel compte et révocation de toute session (déni de service), mais aucune API métier ni identité d'utilisateur (jeton Entra requis). | Refuser un `actorId` pour les actions sans compte (`LOGIN_DENIED`, `CROSS_SITE_REQUEST_BLOCKED`). Quota par action. Masque plus strict (une lettre + `***@` + domaine). | S |
| E8-SEC-15 | Environnement de développement exposé sur le réseau local | Info | CONFIRMÉ | Outillage | `package.json:6` (`next dev` écoute sur toutes les interfaces ; « Network: http://&lt;adresse du réseau local&gt;:3301 » observé au premier lancement) ; backend sans `server.address` (0.0.0.0) ; `e2e/spring.ts:13-14` (secrets e2e publics) | Sur un réseau partagé, la connexion de démo sans mot de passe (`AUTH_DEV_LOGIN=true`) et le backend de développement, s'il réutilise le secret e2e, sont joignables par les voisins. | `next dev -H 127.0.0.1` ; `server.address=127.0.0.1` dans un profil de développement ; rappel dans le README. | S |

### Détails de reproduction (constats faibles)

- **E8-SEC-01** — Variables du backend des e2e (`e2e/spring.ts`, sans `DATABASE_*` de production), puis :
  ```bash
  BACKEND_DEV_TOKEN_SECRET="$E2E_DEV_TOKEN_SECRET" java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar \
    --spring.profiles.active=prod --server.port=8183 --server.address=127.0.0.1 &
  # boucle : curl -H "Authorization: Bearer <HS256 sub=<id admin> sv=0 iss=freelance-hub-next-dev aud=freelance-hub-api>" \
  #   http://127.0.0.1:8183/api/identity/me   → une réponse 200, puis « Configuration de production invalide », sortie 1
  ```
- **E8-SEC-02** — Instance avec tenant simulé (:8182) : `POST /api/identity/logout` avec le jeton d'accès RS256, puis
  `GET /api/identity/me` et `GET /api/gdpr/export` avec le même jeton → 200.
- **E8-SEC-03** — Même instance : `POST /api/identity/sign-in/entra` (Bearer = jeton délégué `oid` neuf, `azp` = application
  web) avec `{"idToken": <jeton d'identité, "email": "\u212Aarim.benali@demo.freelancehub.local">}` → 200, liaison.
- **E8-SEC-04** — `psql -U fh_app` (mot de passe local jetable des e2e) : `BEGIN; DELETE FROM "AuditLog" WHERE id = (SELECT id
  FROM "AuditLog" LIMIT 1); ROLLBACK;` → `DELETE 1`.
- **E8-SEC-05** — `java -Xmx384m -jar … --server.port=8184` ; PNG 4000 × 4000 généré (69 Ko) ; 4 × `curl -X PUT -F
  signature=@bomb.png http://127.0.0.1:8184/api/compliance/signature` simultanés (4 freelances) → `500 500 200 200`, 2 ×
  `OutOfMemoryError` dans le journal.

## Faux positifs confirmés

| Outil / règle | Emplacement | Raison |
|---|---|---|
| Semgrep findsecbugs `CUSTOM_INJECTION-2` (×7) | `Dashboards.java:123` ; `ComplianceRetention.java:46, 67` ; `ReferentialQueries.java:377` ; `AuditRetention.java:29` | Concaténation de **fragments constants** choisis par rôle (`missionScope`, `Scope.freelancer`, `EXPIRED_DOCUMENTS`, `where` des appels internes). Les valeurs passent toutes en paramètres nommés. Même constat pour `timesheetScope` / `documentScope` (`TimesheetQueries.java:59-62`, `Sealer.java:252-256`). |
| Semgrep `XSS_SERVLET_PARAMETER-1` | `DocumentsController.java:65` | `getQueryString()` sert seulement à détecter `download` (booléen) ; rien n'est réécrit dans la réponse. |
| Semgrep `HARD_CODE_KEY-2` (×3) | `SecurityConfig.java:57-58` ; `MailTemplates.java:15` | Constantes de chemin, d'autorité et de signature d'e-mail : pas des clés. |
| Semgrep `IMPROPER_UNICODE-1` (×3) | `FileResponses.java:19` ; `Fr.java:72` ; `ComplianceService.java:187` | Normalisation **avant** le filtrage par liste blanche (noms de fichier) ou translittération pour les polices PDF : pas de contournement possible. Le risque Unicode réel est ailleurs (E8-SEC-03). |
| Gitleaks `generic-api-key` (3 dans l'index, 2 dans l'arbre de travail) | fixtures de test (E8-SEC-11) | Secret du golden test et configuration de test, sans usage hors des tests. Le constat porte sur le processus (commit et CI bloqués). |
| ZAP 10202 « Absence of Anti-CSRF Tokens » | formulaires de Server Actions | Contrôle `Origin`/hôte de Next.js, vérifié (refus d'une origine étrangère) ; Auth.js a son propre jeton CSRF. |
| ZAP 10055 (`unsafe-eval`, joker `ws:`) | instance de développement (:3301) | Ajouts de développement seulement, absents de l'image de production (:3302). `style-src 'unsafe-inline'` est accepté (SEC-04). |
| ZAP 10019, 10027, 10049, 10096, 10104, 10109, 10110, 10116 | pages, `_next/static` | Redirections sans corps, commentaires et fonctions des bundles du framework, `no-store` voulu, fuzzing d'agent utilisateur (informatif), version de ZAP. |
| Nuclei `http-missing-security-headers` (×5, info) | Spring :8181 (API JSON) | API JSON privée, non affichée par un navigateur. Spring envoie déjà CSP, `X-Frame-Options`, `nosniff`, `Referrer-Policy` et `Permissions-Policy`. |
| Hypothèse « l'image de production signerait des jetons de dev si `NODE_ENV` ≠ `production` à l'exécution » | `src/lib/backend/token.ts:18-20`, `service.ts:68` | Écartée : `server.js` (standalone) force `process.env.NODE_ENV = 'production'` (ligne 5). Vérifié sur un réseau Docker isolé : aucun appel n'est émis vers le récepteur, avec `NODE_ENV=development` comme `production`. |
| Hypothèse « traversée de chemin Next.js → Spring » | routes `src/app/api/**` | Écartée : `encodeURIComponent` partout ; `..` normalisé par Next.js (308) ; `%2F` refusé par Tomcat (400) ; les suffixes `.pdf`/`.xlsx` empêchent la sortie du segment. |
| Hypothèse « confusion d'algorithme ou de chaîne de sécurité » | `JwtConfig`, `SecurityConfig` | Écartée : HS256 signé avec la clé publique RSA, `alg: none`, HS512 et `kid`/`jku` injectés → 401 ou en-têtes ignorés. Variantes de `/api/identity/sign-in/entra` (barre finale, `;`, double barre, `%65`) → 401 ou 404, la logique de connexion n'est jamais atteinte. |
| Hypothèse « injection d'en-tête Host / redirection ouverte » | `src/proxy.ts`, Auth.js | Écartée : `Host` et `X-Forwarded-Host` falsifiés → redirection vers l'hôte configuré ; `callbackUrl=https://evil.example` → URL de l'application. |
| SQL interpolé dans l'outillage | `e2e/security.spec.ts:29` (`ALTER ROLE ${role} PASSWORD …`) | Valeurs constantes de test, base locale `_e2e`. `scripts/seed.ts` n'utilise que des requêtes paramétrées (`$1…`). |

## Annexe A — Preuves des contrôles vérifiés

**1. Matrice d'autorisation de Spring** (extrait des 20 endpoints testés ; `:8181`, jetons HS256 de dev aux comptes du
seed ; codes HTTP).
CAM = freelance Camille (mission de MGR1), KAR = freelance Karim (mission de MGR2), MGR1 / MGR2 = managers, FIN = finance.

| Endpoint | CAM | KAR | MGR1 | MGR2 | FIN | ADMIN |
|---|---|---|---|---|---|---|
| `GET /api/documents/timesheets/{CRA validé de CAM}.pdf` | 200 | 404 | 200 | 404 | 200 | 200 |
| `… {brouillon de CAM}.pdf` | 200 | 404 | 404 | 404 | 404 | 404 |
| `… {CRA validé de KAR}.xlsx` | 404 | 200 | 404 | 200 | 200 | 200 |
| `GET /api/documents/monthly?month=2026-10` | 403 | 403 | 200 | 200 | 200 | 200 |
| `GET /api/timesheets/{CRA soumis de Léa}/review` (MGR1) | 403 | 403 | 200 | 404 | 200 | 200 |
| `GET /api/timesheets/{brouillon}/review` | 403 | 403 | 404 | 404 | 404 | 404 |
| `GET /api/timesheets/queue?filter=ALL` | 403 | 403 | 200 | 200 | 200 | 200 |
| `GET /api/timesheets/editor?month=2026-11` | 200 | 200 | 403 | 403 | 403 | 403 |
| `GET /api/referential/freelancers` | 403 | 403 | 200 | 200 | 200 | 200 |
| `GET /api/referential/freelancers/{KAR}` | 403 | 403 | 404 | 200 | 200 | 200 |
| `GET /api/referential/freelancers/{CAM}` | 403 | 403 | 200 | 404 | 200 | 200 |
| `GET /api/referential/managers` | 403 | 403 | 403 | 403 | 403 | 200 |
| `GET /api/reporting/dashboard` | 403 | 403 | 200 | 200 | 200 | 200 |
| `GET /api/absences/board?month=2026-11` | 200 (soi) | 200 (soi) | 200 | 200 | 403 | 200 |
| `GET /api/gdpr/export?freelancerId={KAR}` | 200 (**ses** données) | 200 | 403 | 403 | 403 | 200 |
| `GET /api/compliance/documents/{pièce de CAM}` | 200 | 404 | 200 | 404 | 403 | 200 |

- **Écritures.**
  - Décision sur le CRA de Léa : CAM 403, FIN 403, MGR2 404 (hors périmètre). MGR1 sans `If-Match` → 428 ;
    version périmée → 412 ; `If-Match: *` → 412. Motif trop court → 400 ; `kind` inconnu → 400.
  - KAR sur le brouillon de CAM : `PUT …/days` → 404, `POST …/submit` → 404.
  - CAM : annulation de l'absence de Sofia → 400 « Absence introuvable » ; MGR1 → 403.
  - Dépôt par CAM avec `freelancerId` de KAR : rattaché à CAM ; nom `../../evil.pdf` stocké `.._.._evil.pdf` ;
    téléchargement en `attachment` avec `CSP: default-src 'none'; sandbox`.
  - Affectation de masse : création d'un freelance avec `role: ADMIN`, `active: false`, `sessionVersion: 99`, `entraOid`
    → compte FREELANCE actif, version 0, sans `entraOid`.
- **Endpoints publics.**
  - `/actuator/health`, `/liveness`, `/readiness` : 200, sans détail. `/actuator`, `/info`, `/env`, `/heapdump`,
    `/mappings`, `/error`, `/`, `/v3/api-docs` → 401.
  - `/api/verify/*` : 404 pour un code inconnu ou mal formé (pas d'oracle) ; `POST`/`PUT` → 404.
  - `GET /api/calendar/holidays` public, `POST` → 401.
  - Pas d'en-tête CORS (préflight → 401) ; `TRACE` → 401.
- **Jetons de développement.**
  - Refusés (401) : `alg: none`, HS512, mauvais secret, expiré, `nbf` futur, mauvais `aud`/`iss`, `aud` absent,
    `sv` différent ou chaîne, `sv` absent, sujet inconnu, `svc: "true"` (chaîne), `svc` avec un autre sujet.
  - Acceptés (200, information) : jeton sans `exp` (E8-SEC-08) ; `sv` 0,5 ou 2³² (troncature `intValue()`, sans effet
    pour qui ne détient pas le secret).
- **Séparation des jetons.**
  - Utilisateur ADMIN → `/api/internal/**` et `GET /api/identity/sign-in/dev` : 403 et `ACCESS_DENIED` journalisé.
  - Service → API métier : 403 ; service de dev → `sign-in/dev` : 200 ; service Entra → `sign-in/dev` : 403.
  - Révocation d'un identifiant inconnu → 404 ; identifiant avec `%2F` → 400.
- **Tenant Entra simulé** (:8182, `tid` / `aud` / application web fictifs).
  - Chaîne principale : jeton délégué lié → 200 ; `appid` seul (sans `azp`) → 200 ; autre `azp` ou aucun → 401 ;
    `scp` + rôle de service → traité comme un utilisateur ; confusion HS256 → 401.
  - Connexion : sans `scp`, autre `azp`, autre audience, autre `tid` ou autre émetteur, émetteur v1, `alg: none`,
    `kid` inconnu, HS256 sur la clé publique, `oid` non GUID → 401. Invité (`idp` dans l'un ou l'autre jeton),
    jeton d'identité d'une autre audience, d'un autre `oid`, expiré, signé par une autre clé ou sans `email` → 403 ;
    même e-mail déjà lié à un autre `oid` → 403.
  - Jeton d'application : rôle `FreelanceHub.Service` + `azp` web (avec ou sans `idtyp=app`) → 204 sur `/api/internal/**` ;
    sans le rôle, avec `idtyp=user` ou avec un autre `azp` → 401.
- **Canal service** (`POST /api/internal/security-events`) :
  - refusés (400) : action hors liste (`LOGIN`, `SSO_LINK`), clé en trop, objet imbriqué, nombre, chaîne de
    257 caractères, liste de 11 éléments, e-mail non masqué, `NUL`, `actorId` inconnu ou mal formé, corps vide ou
    JSON invalide, corps de 6,3 Mo (400 en 0,12 s) ;
  - acceptés : voir E8-SEC-14 ; un jeton d'utilisateur → 403.
- **BFF Next.js** (:3301 en développement, :3302 image de production).
  - Routes de fichiers : sans session → 401 ; `Sec-Fetch-Site: cross-site` ou `same-site` → 403 et
    `CROSS_SITE_REQUEST_BLOCKED` ; IDOR (pièce de CAM demandée par KAR) → 404 ; `?freelance=` ignoré pour un freelance ;
    export mensuel refusé à un freelance (403) ; `mois` injecté → 400.
  - Pages interdites (freelance sur `/validation`, `/freelances`, `/pilotage`) : redirection streamée vers `/forbidden`,
    aucune donnée d'autrui dans le HTML.
  - Jetons absents du navigateur : `/api/auth/session` = `{user{name,email,id}, expires, sv, at}`, sans jeton ; 12 pages
    (freelance et admin) et la charge utile RSC sans `eyJhbGciOi` ni secret de dev.
  - Server Action rejouée avec une origine étrangère → refusée.
  - Image de production : `GET /api/auth/providers` = `["microsoft-entra-id"]` ; `POST /api/auth/callback/dev` →
    `/login?error=Configuration`, sans cookie de session ; page de connexion sans compte de démo ; contournement du
    proxy (`x-middleware-subrequest`) → 307 vers `/login`.
  - En-têtes : CSP à nonce, HSTS, COOP/COEP/CORP, `X-Frame-Options: DENY`, `nosniff` ; API :
    `default-src 'none'`.
  - Erreur backend en production : page sans adresse ni pile (digest seulement).
- **Limites de débit.**
  - `verify` : 30/min par `X-Client-IP` (31e → 429) ; `login` : 20/5 min (21e → 429) ; `pdf` : 60/10 min par utilisateur.
  - `rgpdExport` : 5/h. Fenêtre fixe : rafale possible à la frontière (constaté : 29 + 3 sur deux fenêtres).
- **Fichiers.**
  - Clés `^(signatures|documents)/[0-9a-f-]{36}\.(png|pdf|jpg)$`, résolues sous la racine (`FileStorage.java:17-20`,
    `LocalFileStorage.java:39`), fichiers en 0600.
  - Type réel lu sur les premiers octets (`ComplianceService.java:118`), signature réencodée en PNG, 4001 × 4000 px
    refusé.
  - Noms nettoyés (`safeName`, `FileResponses.fileName`) ; `untrusted()` : `attachment` + `sandbox`
    (`FileResponses.java:33-39`).
- **Journaux et données personnelles.**
  - Journaux Spring et Next.js de l'audit (7 fichiers) : 0 e-mail non masqué, 0 JWT. Ligne de sécurité Spring en JSON
    (CR/LF échappés).
  - Export RGPD de Karim : tiers anonymisés (`byYou=false`), ni `entraOid`, ni `sessionVersion`, ni `fileKey`.
- **Commande de purge** (simulation seulement, jamais `--apply`) : superutilisateur → « Purge refusée » (code 1) ;
  `fh_app` → refusée ; `fh_retention` → simulation, « rien n'a été modifié ».
- **Configuration.**
  - Actuator limité à `health` (`application.yml:40`).
  - `ProductionChecks` : profil `prod` avec un secret de dev → arrêt (après ouverture du port, E8-SEC-01).
  - Next.js `register()` : `BACKEND_URL` http distante, `BACKEND_API_SCOPE` vide, `AUTH_SECRET` court ou `APP_URL` http
    → « Configuration de production invalide », toutes les routes en 500 (E8-SEC-13).
- **Conteneurs.**
  - Next.js : utilisateur `node`, pas de pilote de base, de client SMTP ni de générateur de documents, pas de npm ni de
    `.map`, 202 Mo (`container-test.sh` 6/6).
  - Backend : uid 10001 `app`, jar en lecture seule (root), `/data/storage` en 0700, profil `prod` par défaut,
    `-XX:MaxRAMPercentage=75`, bases épinglées par digest.
  - Hadolint et Trivy config : 0.
- **Tests du projet rejoués.**
  - Vitest : 169/169 (21 fichiers), avec le Semgrep de secours ; avec `~/.local/bin/semgrep` cassé,
    `semgrep-invariants.test.ts` échoue pour une raison d'environnement seulement.
  - Maven (Testcontainers) : 72/72 sur 11 classes (`ServiceChannelIT`, `IdentityIT`, `EntraValidatorTest`,
    `ProductionChecksTest`, `ServiceTokensTest`, `TableOwnershipTest`, `ModularityTests`, `SealingGoldenTest`,
    `ComplianceIT`, `DocumentsIT`, `GdprIT`).

## Annexe B — Résultats des outils

| Outil | Cible | Résultat | Constats retenus |
|---|---|---|---|
| Semgrep, règles projet (`--test`) | `.semgrep/` | **19/19** tests de règles | — |
| Semgrep, jeux du projet (p/typescript, p/nextjs, p/react, p/secrets, p/owasp-top-ten, `.semgrep`) | dépôt (431 fichiers, dont 127 Java) | **0 constat**, 374 règles, `errors: []` | — |
| Semgrep, jeux ajoutés (p/java, p/findsecbugs, p/jwt, p/security-audit, p/sql-injection, p/insecure-transport, p/github-actions, p/dockerfile, p/secrets) | `backend/`, `.github/`, `Dockerfile`, `scripts/`, `e2e/` (165 fichiers) | 14 constats, 296 règles, `errors: []` | 0 (14 faux positifs, voir plus haut) |
| Gitleaks | historique (38 commits) | **0 fuite** | — |
| Gitleaks | changements indexés | 3 (`generic-api-key`, fixtures) | E8-SEC-11 |
| Gitleaks | arbre de travail (540 fichiers suivis et nouveaux) | 2 (fixtures) | E8-SEC-11 |
| OSV-Scanner | `package-lock.json` | **0 vulnérabilité** | — |
| OSV-Scanner | `backend/pom.xml` | non concluant : résolution transitive en échec (429 de Maven Central, versions du BOM), 21/29 paquets non analysables | E8-SEC-07 |
| OSV-Scanner | SBOM CycloneDX du jar backend (118 paquets) | **0 vulnérabilité** | — |
| Trivy rootfs | jar backend (118 paquets Java, base Java du 26/11/2026) | **0 vulnérabilité** | — |
| Trivy fs | dépôt (`backend/pom.xml` 125 paquets, `package-lock.json` 69, 2 Dockerfiles) | **0** vulnérabilité, 0 mauvaise configuration, 0 secret | — |
| Trivy config | `Dockerfile`, `backend/Dockerfile` | **0 échec** (27 contrôles réussis chacun) | — |
| Trivy image | `freelance-hub:e8-audit` (Alpine 3.24.3) | 0 critique, 0 élevée, 7 moyennes, 4 faibles (OpenSSL, zlib) | E8-SEC-12 |
| Trivy image | `freelance-hub-backend:e8-audit` (Alpine 3.24.4) | 0 critique, 0 élevée, 4 moyennes (libexpat, zlib) | E8-SEC-12 |
| Hadolint | `Dockerfile`, `backend/Dockerfile` | **0 / 0** | — |
| `container-test.sh` | image Next.js | **6/6** | — |
| ZAP baseline | Next.js dev (:3301) | 0 FAIL, 8 WARN, 1 INFO, 58 PASS | faux positifs ou développement seulement |
| ZAP baseline | image de production (:3302) | 0 FAIL, 7 WARN, 60 PASS (CSP : `style-src 'unsafe-inline'` seulement) | — |
| ZAP authentifié (admin de démo ; araignée + scan actif) | Next.js dev, 36 URL | aucune injection, XSS ni traversée ; 10055 (dev), 10202, informatifs | — |
| ZAP actif ciblé (13 URL paramétrées : routes de fichiers, `/verify/[code]`, `?mois=`, `?statut=&cra=`, fiche) | Next.js dev | aucune injection, XSS ni traversée | — |
| ZAP actif ciblé (15 URL paramétrées, jeton admin injecté) | API Spring (:8181) | **aucune alerte** (hors 10116, version de ZAP) ; aucune erreur 500 dans le journal | — |
| Nuclei : modèle projet + tags nextjs/nodejs/node/exposure/misconfig + CVE-2025-29927 | Next.js dev | **0 constat** | — |
| Nuclei : modèle projet + CVE-2025-29927 | image de production | **0 constat** | — |
| Nuclei : tags spring/springboot/actuator/java/tomcat/exposure/misconfig/jwt | API Spring | 5 « info » (en-têtes) | faux positifs |
| Socket | — | non exécuté (pas de clé API) | — |
| CodeQL | — | non exécuté localement (GitHub seulement, JS/TS) | E8-SEC-07 |
| Tests ciblés (curl, jetons forgés, SQL sous les rôles réels) | Spring :8181–8185, Next.js :3301/:3302, base `_e2e` | voir annexe A | E8-SEC-01 à E8-SEC-06, E8-SEC-08 à E8-SEC-10, E8-SEC-13 à E8-SEC-15 |

Rapports bruts (non versionnés) dans `security/reports/` :
- Semgrep : `semgrep.json`, `semgrep.sarif`, `semgrep-backend.json` ;
- Gitleaks : `gitleaks.sarif`, `gitleaks-worktree.json` (valeurs masquées) ;
- OSV : `osv.json`, `osv-backend.json`, `osv-backend-sbom.json` ; SBOM : `backend-sbom.cdx.json` ;
- Trivy : `trivy-fs.json`, `trivy-config.json`, `trivy-backend-jar.json`, `trivy-image-freelance-hub_e8-audit.json`,
  `trivy-image-freelance-hub-backend_e8-audit.json` ;
- Hadolint et images : `hadolint.txt`, `container-test.txt` ;
- ZAP : `e8-zap-*.json`, `e8-zap-baseline-*.log` ;
- Nuclei : `nuclei-*-next.jsonl`, `nuclei-prod.jsonl`, `nuclei-spring.jsonl`.

Aucun cookie, jeton ni secret n'y figure (vérifié par recherche).

## Annexe C — Versions et commandes

| Composant / outil | Version | Commande |
|---|---|---|
| Semgrep CE | 1.170.0 (venv pipx Python 3.12 via un wrapper, `HOME` temporaire ; installation de l'utilisateur non modifiée) | `PATH=<wrapper>:$PATH HOME=<tmp> TMPDIR=<tmp> bash security/run.sh semgrep` ; puis `semgrep scan --metrics=off --config p/java --config p/findsecbugs --config p/jwt --config p/security-audit --config p/sql-injection --config p/insecure-transport --config p/github-actions --config p/dockerfile --config p/secrets --exclude backend/target --exclude backend/storage --json-output=security/reports/semgrep-backend.json backend .github Dockerfile scripts e2e` |
| Gitleaks | 8.30.1 (local) | `bash security/run.sh secrets-history` (historique ; la partie arbre de travail du script échoue, code 123, car l'index contient des fichiers supprimés) ; arbre de travail : copie des fichiers existants de `git ls-files -co --exclude-standard`, puis `gitleaks dir --redact --config .gitleaks.toml --report-format json` ; `gitleaks git --staged --redact --config .gitleaks.toml --report-format json` |
| OSV-Scanner | 2.2.3 (Docker) | `bash security/run.sh deps` ; `docker run … osv-scanner:v2.2.3 scan source -L pom.xml --format=json` (dans `backend/`) ; SBOM : `trivy rootfs --format cyclonedx <dossier du jar>` (version de spécification ramenée à 1.5), puis `osv-scanner scan source -L bom.cdx.json` |
| Trivy | 0.71.2 (local) ; base de vulnérabilités et base Java du 26/11/2026 | `trivy rootfs --scanners vuln <dossier du jar>` ; `trivy fs --scanners vuln,misconfig,secret --skip-dirs node_modules,.next,storage,security/reports,backend/target,backend/storage,test-results --ignorefile .trivyignore .` ; `trivy config --ignorefile .trivyignore .` ; `trivy image freelance-hub:e8-audit` et `freelance-hub-backend:e8-audit` |
| Hadolint | 2.14.0 (Docker) | `docker run -i -v .hadolint.yaml:/.config/hadolint.yaml hadolint/hadolint:v2.14.0 hadolint - < Dockerfile` (puis `backend/Dockerfile`) |
| Images | — | `docker build --build-arg APP_URL=https://freelancehub.example.test -t freelance-hub:e8-audit .` ; `docker build -t freelance-hub-backend:e8-audit backend` (tags propres à l'audit, supprimés ensuite ; `freelance-hub:local` non touché) ; `bash security/container-test.sh freelance-hub:e8-audit npm sourcemaps standalone` |
| OWASP ZAP | 2.16.1 (Docker, `--network host`) | `zap-baseline.py -t http://127.0.0.1:3301 -c baseline.conf -J … -I`, puis sur :3302 ; scan authentifié : copie de `security/zap/auth-scan.sh` et `af-auth.yaml` (sorties dans le scratchpad) ; plans ciblés `af-deep-next.yaml` (cookie admin injecté) et `af-spring.yaml` (en-tête `Authorization` injecté) |
| Nuclei | 3.4.10 (Docker), modèles du volume `nuclei-templates` | `DAST_TARGET=http://127.0.0.1:3301 bash security/run.sh nuclei` ; `nuclei -u http://127.0.0.1:8181 -tags spring,springboot,actuator,java,tomcat,exposure,misconfig,jwt -severity info,low,medium,high,critical` ; `nuclei -u http://127.0.0.1:3302 -t /custom -id CVE-2025-29927` |
| Base et backend | PostgreSQL 16.15 ; JDK Corretto 21.0.10 ; Maven 3.9.14 ; Spring Boot 4.1.2, Spring Security 7.1.2, Nimbus JOSE 10.9.1, Tomcat 11.0.27, PDFBox 3.0.8, POI 6.0.0 | `java -jar backend/target/freelance-hub-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=migrate` (base `_e2e`) ; `STORAGE_DIR=<tmp> DATABASE_URL=<_e2e> npx tsx scripts/seed.ts` ; API : `java -jar … --server.port=8181 --server.address=127.0.0.1 --freelancehub.mail.enabled=false --freelancehub.notification.reminders.enabled=false` (variables de `e2e/spring.ts`) ; tenant simulé : idem sur :8182 avec `BACKEND_ENTRA_TENANT_ID`, `BACKEND_ENTRA_AUDIENCE`, `BACKEND_ENTRA_WEB_CLIENT_ID` fictifs et `--freelancehub.auth.entra.jwk-set-uri=http://127.0.0.1:8899/keys.json` ; purge : `RETENTION_DATABASE_USER=<rôle> java -jar … --spring.profiles.active=retention` (simulation) |
| Next.js | 16.4.5 ; next-auth 5.0.0-beta.32 ; jose 6.2.15 ; zod 4.6.7 ; Node 24.18.0 | `DATABASE_URL= E2E_DATABASE_URL= AUTH_DEV_LOGIN=true BACKEND_URL=http://localhost:8181 BACKEND_DEV_TOKEN_SECRET=<e2e> APP_URL=http://localhost:3301 npx next dev -p 3301 -H 127.0.0.1` ; image : `docker run --no-healthcheck --network host --read-only --env-file <configuration factice> freelance-hub:e8-audit` (port 3302) |
| Tests | Vitest 5.1.0 ; Maven Surefire (Testcontainers) | `npx vitest run` ; `mvn -o test -Dtest='ServiceChannelIT,IdentityIT,EntraValidatorTest,ProductionChecksTest,ServiceTokensTest,TableOwnershipTest,ModularityTests,SealingGoldenTest,ComplianceIT,DocumentsIT,GdprIT'` (fichiers écrits par les tests dans `backend/storage/` supprimés ensuite) |

**Précautions de l'audit.**
- Aucune modification du code, de la configuration ni des tests.
- Fichiers du dépôt : seuls `security/AUDIT_REPORT_E8.md` et `security/reports/` sont écrits (plus le scratchpad).
  Effets de bord hors suivi git : base `freelancehub_e2e` (données de test, remise à l'état du seed), sorties de build
  ignorées (`backend/target/`, cache `.next/` de `next dev`), 7 fichiers écrits dans `backend/storage/` par les tests
  Maven (supprimés).
- Bases `freelancehub` et `freelancehub_demo` jamais touchées ; `--apply` jamais exécuté.
- Port 3000 jamais scanné. Les premières instances de l'image de production, lancées en réseau hôte sans
  `--no-healthcheck`, ont laissé la sonde `HEALTHCHECK` de l'image (`wget http://127.0.0.1:3000/verify`, une requête GET
  toutes les 30 s) atteindre l'application du port 3000 pendant quelques minutes au total. Elles ont été supprimées dès
  que l'erreur a été constatée, puis relancées avec `--no-healthcheck`.
- Aucune valeur de secret dans ce rapport.
