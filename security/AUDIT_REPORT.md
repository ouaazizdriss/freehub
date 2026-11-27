# Audit de sécurité — Freelance Hub

- **Date** : 4 novembre 2026 (audit) ; 5 novembre 2026 (corrections, voir « Statut des corrections »)
- **Périmètre** : dépôt `freehub` (commit `c13edce`, plus l'outillage de sécurité non commité), image `freelance-hub:local`, instances locales (`next dev` sur :3000, image de production sur :3100).
- **Méthode** : scanners (SAST, secrets, dépendances, conteneur, DAST), règles Semgrep propres au projet, revue manuelle du code par domaine, tests d'intégration ciblés.
- **Hors périmètre** : environnement déployé (aucun à ce jour), tenant Entra ID réel, infrastructure de production (hébergeur, PostgreSQL managé, SMTP).

## Synthèse

Aucune vulnérabilité critique ni élevée n'est exploitable dans le code applicatif. Les contrôles d'accès (Server Actions, Route Handlers, IDOR), l'intégrité des CRA figés et l'isolement de la connexion de démo ont été **prouvés par des tests**, pas seulement relus. Les risques restants relèvent surtout de la défense en profondeur et de la préparation à la production.

**Les 5 principaux risques**
1. **SEC-01 (Moyen)** : le rate limiter fait confiance au premier `X-Forwarded-For`, fourni par le client. Les limites par IP (connexion, `/verify`) se contournent en changeant d'en-tête.
2. **SEC-02 (Moyen)** : l'application se connecte à PostgreSQL en superutilisateur et propriétaire du schéma. Une compromission permettant du SQL pourrait désactiver les triggers qui verrouillent les CRA, ou activer `app.retention_purge`.
3. **SEC-03 (Moyen)** : une session reste valide tant que l'utilisateur est actif, sans durée absolue. Un compte désactivé dans Entra ID garde son accès tant qu'il n'est pas désactivé dans l'application.
4. **SEC-04 (Moyen)** : la CSP de production autorise `script-src 'unsafe-inline'`, ce qui affaiblit l'atténuation d'une XSS. Compromis documenté, lié au prérendu partiel de Next.
5. **SEC-05 (Faible)** : les exports Excel écrivent des champs saisis par les utilisateurs (noms, PO, mission) sans neutraliser les préfixes de formule (`=`, `+`, `-`, `@`).

**Vérifié et conforme** (preuves en annexe A) :
- Autorisation sur les 12 Server Actions et les 6 Route Handlers protégés.
- Absence d'IDOR sur les CRA, les pièces et l'export RGPD.
- Verrous en base sur les CRA soumis et validés, testés via Prisma et en SQL brut.
- Connexion de démo absente du build de production, prouvé dans le bundle et à l'exécution.
- `sessionVersion` contrôlé à chaque requête : la révocation est immédiate, sans fenêtre.
- Cron en temps constant, fermé si le secret manque.
- `after()` sans lecture de requête.
- Aucun SQL non paramétré dans l'application.
- Uploads re-encodés ou contrôlés sur leurs premiers octets.
- En-têtes de sécurité présents.
- Aucun secret dans l'historique git.

## Statut des corrections (phase 4, 5 novembre 2026)

Les 19 constats sont **corrigés**. Chaque correctif fait l'objet d'un commit `security(<ID>): …` accompagné d'un
test qui échouait avant et passe après (sauf mention). Vérification finale : `security:all` (code 0), 148 tests
unitaires (151 après la revue finale), 34 tests e2e, `tsc` et ESLint propres.

| ID | Statut | Commit(s) | Test de non-régression |
|---|---|---|---|
| SEC-01 | Corrigé | `badff73`, `0cf7095` | `src/lib/__tests__/rate-limit.test.ts` ; règle Semgrep `forwarded-header-read-outside-client-ip` |
| SEC-02 | Corrigé (déploiement : appliquer `prisma/roles.sql`) | `c739509`, `8d97990`, `a21cf4d` | e2e `SEC-02` (rôles `fh_app` / `fh_retention`, vues temporaires masquantes) ; `src/__tests__/instrumentation.test.ts` |
| SEC-03 | Corrigé (10 h, `SESSION_MAX_HOURS`) | `b111bcb` | `src/lib/auth/__tests__/dal.test.ts` |
| SEC-04 | Corrigé | `f3d4f1a`, `1363167` | e2e `SEC-04` (nonce unique, pas de `'unsafe-inline'`, aucune violation) ; vérifié sur l'image de production |
| SEC-05 | Corrigé | `0213ee3` | `src/lib/documents/__tests__/xlsx.test.ts` ; Semgrep `excel-formula-injection` |
| SEC-06 | Corrigé | `5055603` | `security/container-test.sh` (contrôle `npm`) ; Trivy image : 0 HIGH/CRITICAL |
| SEC-07 | Corrigé | `e2356b0` | `src/__tests__/dependencies.test.ts` ; OSV : 0 vulnérabilité ≥ 7 |
| SEC-08 | Corrigé | `401b219` | e2e `SEC-08` (rejeu d'un cookie copié après déconnexion) |
| SEC-09 | Corrigé | `e3cd167` | `src/lib/__tests__/semgrep-invariants.test.ts` |
| SEC-10 | Corrigé (sessions de production fermées au déploiement) | `1e07fac` | `src/lib/auth/__tests__/cookies.test.ts` |
| SEC-11 | Corrigé | `61bb3d2` | `src/__tests__/instrumentation.test.ts` |
| SEC-12 | Corrigé (12 mois, à confirmer par le DPO) | `1e12eee` | e2e `SEC-12` (contenu de l'export ; purge en simulation) |
| SEC-13 | Corrigé (CORP + COEP) | `a2f0a40`, `f38a477` | `src/__tests__/next-config.test.ts` ; ZAP 90004 disparu |
| SEC-14 | Corrigé | `e1fbac9` | `semgrep-invariants.test.ts` |
| SEC-15 | Corrigé | `369b8d5` | `container-test.sh` (contrôle `sourcemaps`) |
| SEC-16 | Corrigé (984 → 221 Mo ; cible `ops` pour migrations et rétention) | `75407a7` | `container-test.sh` (contrôle `standalone` + import réel des bibliothèques natives) |
| SEC-17 | Corrigé | `1dc66bd` | `next-config.test.ts` |
| SEC-18 | Corrigé | `6041b51` | `semgrep-invariants.test.ts` |
| SEC-19 | Corrigé (procédure dans `docs/SECURITE.md`) | `64fdfbd` | `src/lib/auth/__tests__/secret-rotation.test.ts` |

Commits d'accompagnement : `2990a3a` et `9afdb5a` (faux positifs Semgrep annotés `nosemgrep` avec justification),
`6c032e5` (zéro constat Semgrep non justifié dans `src/`), `2ac5d05` (stabilisation de la suite e2e : limite de
connexion remise à zéro entre tests, brouillon choisi dynamiquement), `d29b8af` (seuil OSV local = CI), `5eb7451` (formatage).

**Revue de sécurité du diff final** (`/security-review` indisponible faute de remote `origin` dans le dépôt
local ; revue équivalente par un agent indépendant) : deux constats, corrigés.
- *Moyen, confirmé* — les fonctions de verrouillage s'exécutaient avec le `search_path` de l'appelant : `fh_app`
  pouvait masquer `pg_roles` (ou `"Timesheet"`) par une vue temporaire et lever les verrous. Corrigé par
  `8d97990` (`search_path` fixé, noms qualifiés, TEMP retiré à PUBLIC), test e2e à l'appui.
- *Faible* — le contrôle de rôle au démarrage ignorait les privilèges hérités (membre du propriétaire, d'un
  superutilisateur ou de `fh_retention`). Corrigé par `a21cf4d`.

**Changements de comportement à connaître avant le déploiement**
- **SEC-04** : Cache Components et le prérendu partiel sont désactivés ; toutes les pages sont rendues à la demande.
- **SEC-03 / SEC-10** : les sessions en cours sont fermées au premier déploiement (nouveau nom de cookie, heure d'authentification exigée) ; réauthentification au plus tard toutes les 10 h.
- **SEC-02** : l'application refuse de démarrer si son rôle PostgreSQL est superutilisateur ou propriétaire des tables. Appliquer `prisma/roles.sql` après `prisma migrate deploy`, connecter l'application en `fh_app` et la purge en `fh_retention`.
- **SEC-11** : une base distante exige `sslmode=verify-full` (ou `require`) dans `DATABASE_URL`.
- **SEC-01** : renseigner `TRUSTED_PROXY_HOPS` selon l'infrastructure (1 par défaut).
- **SEC-17** : fournir `APP_URL` au build de l'image (`--build-arg APP_URL=…`).

**Résultats des outils après corrections**

| Outil | Avant | Après |
|---|---|---|
| Semgrep (registre + règles projet, 172 règles) | 15 constats (4 retenus) | 0 |
| Tests des règles Semgrep | 18/18 | 19/19 (nouvelle règle `client-ip`) |
| Gitleaks (historique) | 0 | 0 |
| OSV-Scanner | uuid (7,5), minimatch (6,9) | minimatch (6,9, outillage ESLint, accepté) |
| Trivy fs / config | 3 moyens / 0 | 0 / 0 |
| Trivy image | 6 HIGH (npm) | 0 HIGH/CRITICAL |
| Hadolint | 0 | 0 |
| Tests de l'image | — | 6/6 |
| ZAP baseline (dev) | 0 FAIL, 9 WARN | 0 FAIL, 8 WARN (90004 disparu ; 10055 = `'unsafe-eval'`/`ws:` de développement et `style-src 'unsafe-inline'`) |
| ZAP authentifié | CSP + informatifs | Plan réussi ; uniquement 10055 (dev), 10202 (faux positif connu) et informatifs |
| Nuclei (dont CVE-2025-29927) | 0 | 0 |
| Socket | non exécuté (clé absente) | non exécuté (clé absente) |
| CodeQL | non exécuté | s'exécutera au prochain push |

**Reste ouvert / à surveiller**
- `style-src 'unsafe-inline'` conservé (attributs `style` de React, non couverts par un nonce) : risque faible (pas d'exécution de script).
- ~~`minimatch` (GHSA-g3hv-75wg-m249)~~ : corrigé — override ciblé `minimatch ^11.0.5` sous `@typescript-eslint/typescript-estree` ; OSV ne remonte plus aucune vulnérabilité (test `src/__tests__/dependencies.test.ts`).
- next-auth est en version bêta (`5.0.0-beta.32`) : suivre ses avis de sécurité ; Next.js mis à jour en 16.4.5 (avec `eslint-config-next`) ; suite unitaire, e2e et tests d'image repassés.
- Durée de conservation des événements de sécurité (12 mois) à valider par le DPO.
- Synchronisation des comptes désactivés dans Entra ID (Graph / SCIM) : la durée absolue de session borne le délai à 10 h, sans le supprimer.

## Tableau des constats

Sévérité : Critique / Élevé / Moyen / Faible / Info. Effort : S (< ½ j), M (½–2 j), L (> 2 j).

| ID | Titre | Sév. | Source | Emplacement | Scénario d'exploitation | Correctif recommandé | Effort |
|---|---|---|---|---|---|---|---|
| SEC-01 | Rate limiting par IP contournable (`X-Forwarded-For`) | Moyen | Manuel | `src/lib/rate-limit.ts:23` | Le premier élément de `X-Forwarded-For` est fourni par le client (le proxy ajoute la vraie IP à la fin). En changeant cet en-tête à chaque requête, on contourne les limites `login` (20/5 min) et `verify` (30/min), et on falsifie l'IP journalisée dans les événements de sécurité. | Lire l'IP posée par le proxy de confiance : l'élément situé à `TRUSTED_PROXY_HOPS` depuis la fin, ou l'en-tête de la plateforme. Valeur par défaut sûre : l'adresse de la socket. Test unitaire de `clientIp`. | S |
| SEC-02 | Rôle base de données surprivilégié ; échappatoire des triggers ouverte à toute session | Moyen | Manuel | `docker-compose.yml`, `prisma/migrations/*lot6*`, `fh_retention_purge()` | L'application se connecte avec un rôle superutilisateur et propriétaire. Une injection SQL ou une fuite de `DATABASE_URL` permettrait `ALTER TABLE … DISABLE TRIGGER` ou `SET app.retention_purge = 'on'`, puis la modification de CRA validés. Les codes d'authenticité détecteraient la falsification, sans l'empêcher. | Deux rôles : `fh_migrator` (propriétaire, DDL) pour `migrate deploy`, `fh_app` limité au DML. `fh_retention_purge()` n'honore le réglage que pour un rôle dédié (`current_user = 'fh_retention'`). Documenter dans le README de déploiement ; contrôle au démarrage (rôle non superutilisateur). | M |
| SEC-03 | Pas de durée de session absolue ; désactivation Entra non propagée | Moyen | Manuel | `src/auth.ts:108` | `maxAge` de 2 h glissant, renouvelé toutes les 15 min d'activité : une session active ne meurt jamais. Un salarié désactivé dans Entra ID (départ) garde son accès tant qu'un admin ne le désactive pas dans l'application. Un cookie volé reste utilisable tant qu'il est rafraîchi. | Durée absolue (ex. 10 h depuis `authTime`, posé au login dans le JWT et vérifié par la DAL) pour forcer une réauthentification Entra quotidienne. À terme : synchronisation des comptes désactivés (Graph / SCIM). | S |
| SEC-04 | CSP de production avec `script-src 'unsafe-inline'` | Moyen | ZAP 10055, manuel | `next.config.ts:14` | Si une XSS apparaît (React échappe par défaut, aucun `dangerouslySetInnerHTML` aujourd'hui), la CSP ne bloque pas l'exécution d'un script inline injecté. | CSP à nonce posée dans `proxy.ts`. Coût : toutes les pages deviennent dynamiques (perte du prérendu partiel). Ou, à défaut, hashes des scripts d'hydratation. À arbitrer selon la performance. | L |
| SEC-05 | Injection de formules dans les exports Excel | Faible | Semgrep `excel-formula-injection` | `src/lib/documents/xlsx.ts:41-50, 91-104` | Un gestionnaire saisit un nom de mission ou de société comme `=HYPERLINK("https://…","Ouvrir")`. ExcelJS l'écrit en texte, mais la cellule devient formule si elle est rééditée ou si l'export est converti en CSV par la finance (CWE-1236). | `safeCell()` : préfixer d'une apostrophe les chaînes commençant par `=`, `+`, `-`, `@`, tabulation ou CR ; l'appliquer à toutes les cellules texte. Test unitaire et règle Semgrep. | S |
| SEC-06 | Image : CLI npm embarqué avec vulnérabilités élevées | Faible | Trivy image | `Dockerfile` (stade `runtime`) | 6 CVE élevées (undici, brace-expansion) et 5 moyennes (ip-address) dans `/usr/local/lib/node_modules/npm`, fourni par l'image de base. npm n'est jamais exécuté par l'application, mais une RCE annexe pourrait s'en servir, et la porte de CI sur l'image échoue. | Supprimer npm, npx et corepack du stade d'exécution (`rm -rf /usr/local/lib/node_modules/npm …`). Rescanner. | S |
| SEC-07 | Dépendance `uuid@8.3.2` (via exceljs) : GHSA-w5hq-g745-h8pq | Faible | OSV (CVSS 7,5), Trivy (moyen), npm audit (modéré) | `package-lock.json` | Absence de contrôle de bornes quand un `buf` est passé à v3/v5/v6. ExcelJS n'utilise que `v4()` sans `buf` : non atteignable. Fait toutefois échouer la porte OSV de la CI (CVSS ≥ 7). | `overrides: { "uuid": "^11" }` si compatible avec exceljs (test des exports), sinon entrée `[[IgnoredVulns]]` justifiée avec date de réexamen. | S |
| SEC-08 | La déconnexion par l'endpoint Auth.js ne révoque pas la session | Faible | Manuel | `src/auth.ts:110` | La déconnexion de l'interface incrémente `sessionVersion`, mais `POST /api/auth/signout` (endpoint par défaut d'Auth.js) se contente d'effacer le cookie. Un jeton copié auparavant reste valide jusqu'à expiration. | Incrémenter `sessionVersion` dans `events.signOut`. | S |
| SEC-09 | Code d'authenticité comparé avec `===` | Faible | Semgrep `timing-unsafe-secret-comparison` | `src/lib/documents/content.ts:241` | Comparaison non constante du code recalculé. Impact négligeable : la ligne est déjà sélectionnée par le code, le HMAC n'est pas devinable par cette voie. Incohérent avec `sameCode()`. | Utiliser `sameCode()`. | S |
| SEC-10 | Cookie de session sans préfixe `__Host-` | Faible | Manuel | `src/auth.ts`, `src/proxy.ts:7` | Auth.js utilise `__Secure-authjs.session-token`. Sans `__Host-`, un sous-domaine compromis du même site pourrait poser un cookie de même nom (session fixation entre sous-domaines). | Configurer `cookies.sessionToken.name = "__Host-authjs.session-token"` (`Path=/`, sans `Domain`, `Secure`) et mettre à jour `proxy.ts`. | S |
| SEC-11 | TLS non imposé vers une base distante | Faible | Manuel | `src/lib/db.ts:8`, `src/instrumentation.ts` | En production, une `DATABASE_URL` sans `sslmode=verify-full` (ou `require`) vers un hôte non local enverrait identifiants et données en clair sur le réseau. | Contrôle au démarrage : refuser une URL non locale sans `sslmode=verify-full` ou `require`. | S |
| SEC-12 | RGPD : journaux de sécurité (IP) conservés 10 ans ; export incomplet | Faible | Manuel | `scripts/retention.ts:30`, `src/app/api/rgpd/export/route.ts:79` | Les événements `Security` (IP, e-mail masqué) suivent la durée de l'audit des CRA (10 ans), sans finalité justifiant cette durée. L'export d'accès omet les entrées d'audit dont la personne est le sujet (décisions sur ses CRA) et les payloads (IP). | Rétention dédiée aux événements `Security` (ex. 12 mois) ; inclure dans l'export les entrées où `entityId` désigne ses objets, ainsi que les payloads. Faire valider par le DPO. | S |
| SEC-13 | Isolation inter-origines incomplète (Spectre) | Info | ZAP 90004 | `next.config.ts` | Absence de `Cross-Origin-Resource-Policy` et de `Cross-Origin-Embedder-Policy`. Risque théorique faible (aucune donnée sensible dans les assets statiques). | Ajouter `Cross-Origin-Resource-Policy: same-origin`. | S |
| SEC-14 | Action de déconnexion sans revérification de session | Info | Semgrep `server-action-missing-authz` | `src/components/shell/sidebar.tsx:17` | L'identité vient de la fermeture (chiffrée et signée par Next.js) : non falsifiable. Rejouer l'action ne fait que déconnecter le même utilisateur. | Ajouter `await requireUser()` dans l'action, par cohérence avec la règle. | S |
| SEC-15 | Cartes de sources du serveur présentes dans l'image | Info | Manuel | `Dockerfile` | 197 fichiers `.map` dans `.next/server` : non servis, mais le code source complet accompagne l'image (en cas de fuite d'image). | Supprimer `.next/**/*.map` au stade d'exécution. | S |
| SEC-16 | Image lourde (1,05 Go), outillage de build embarqué | Info | Manuel | `Dockerfile`, `next.config.ts` | Surface d'attaque et temps de déploiement accrus (CLI Prisma, dépendances non tracées). | `output: "standalone"` et copie du seul `.next/standalone`. | M |
| SEC-17 | Server Actions : `allowedOrigins` non configuré | Info | Manuel | `next.config.ts` | Next.js compare `Origin` et `Host` (protection CSRF). Derrière un proxy qui réécrit `Host`, les actions échoueraient, et la tentation serait de désactiver la vérification. | Documenter : le proxy doit transmettre `Host` / `X-Forwarded-Host` ; sinon renseigner `experimental.serverActions.allowedOrigins` avec le domaine public. | S |
| SEC-18 | Validation Zod absente sur `uploadSignature` | Info | Semgrep `server-action-input-not-validated` | `src/app/(app)/cra/signature-actions.ts:20` | Contrôles manuels équivalents (`instanceof File`, taille, format réel par sharp) : pas de faille, mais écart à l'invariant n° 3. | `z.instanceof(File).refine(…)` pour homogénéité. | S |
| SEC-19 | Rotation des secrets non outillée | Info | Manuel | `src/auth.ts`, `docs/SECURITE.md` | Changer `AUTH_SECRET` déconnecte tout le monde, et changer `AUTH_CODE_SECRET` invalide tous les codes émis. Aucune procédure. | Auth.js accepte un tableau de secrets (rotation douce). Pour le code d'authenticité, ajouter un identifiant de clé dans le code ou vérifier avec l'ancienne clé. Procédure dans `docs/SECURITE.md`. | M |

## Faux positifs confirmés

| Outil / règle | Emplacement | Raison |
|---|---|---|
| Semgrep `server-action-missing-authz` | `src/app/login/page.tsx:32, 36` | Actions de connexion : publiques par nature (c'est l'entrée de l'authentification). |
| Semgrep `server-action-missing-authz` et `server-action-input-not-validated` | `src/app/verify/page.tsx:3` | Vérification publique d'un document, par conception. La saisie est encodée (`encodeURIComponent`) et validée par `AUTH_CODE_PATTERN` sur `/verify/[code]`, avec une limite par IP. |
| Semgrep `server-action-input-not-validated` | `src/app/login/page.tsx:36` | L'e-mail est validé par Zod dans `Credentials.authorize` (`src/auth.ts:95`). |
| Semgrep `no-unsafe-raw-sql` | `prisma/seed.ts:126` | `TRUNCATE` constant, sans aucune donnée interpolée ; script de seed réservé aux bases de démo (refus si des comptes réels existent). |
| Semgrep `fs-outside-storage-module` | `prisma/seed.ts:90-91`, `scripts/retention.ts:152, 171, 173` | Chemins construits sous la racine de stockage à partir de clés générées (seed) ou de noms de fichiers listés puis validés par `isStorageKey()` avant suppression (rétention). |
| Gitleaks (arbre de travail) | `.env`, `.next/**` | Fichiers ignorés par git, jamais commités (historique vérifié : 0 fuite). `.env` contient les secrets locaux, `.next/` des clés de prévisualisation générées en local. |
| Gitleaks `generic-api-key` | `backend/src/test/resources/golden/seal-cases.json:2`, `backend/src/test/resources/application.yml:11` ; `src/__tests__/golden-seal-export.test.ts:12` (commit E0–E8a seulement : fichier supprimé par E8b) | Clés HMAC synthétiques des tests (cas golden du code d'authenticité, configuration des tests Spring), absentes de tout `.env` et de tout code applicatif (vérifié le 27 novembre 2026, E8-SEC-11). Entrées de chemin commentées dans `.gitleaks.toml` ; `gitleaks:allow` sur la ligne du test supprimé, que le job CI relit avec tout l'historique. |
| ZAP 10202 « Absence of Anti-CSRF Tokens » | formulaires de Server Actions | CSRF couvert par la vérification `Origin`/`Host` de Next.js pour les Server Actions et par les cookies `SameSite=Lax` ; Auth.js utilise son propre jeton CSRF (double cookie). |
| ZAP 10055 `unsafe-eval`, joker `connect-src` | instance de dev uniquement | `'unsafe-eval'` et `ws:`/`wss:` ne sont ajoutés qu'en développement (rafraîchissement à chaud). Absents de la CSP de production (scan :3100). |
| ZAP 10019 « Content-Type Header Missing » | `/` (redirection 307) | Redirection sans corps vers `/login`. |
| ZAP 10027, 10109, 10110 | `/_next/static/chunks/*` | Commentaires et fonctions du framework dans les bundles minifiés ; détection d'application moderne (informatif). |
| ZAP 10049 « Non-Storable Content » | pages et téléchargements | `Cache-Control: private, no-store` voulu pour des données personnelles. |
| Trivy / npm audit : minimatch, glob, brace-expansion (lockfile) | chaîne ESLint, archiver (exceljs) | Outillage de développement, ou motifs de fichiers fournis par le code d'exceljs, jamais par un utilisateur. Accepté (réexamen au prochain audit). |

## Annexe A — Preuves des contrôles vérifiés

- **Connexion de démo en production.**
  - Bundle : dans l'image `freelance-hub:local`, aucun fichier JS de `.next/server` ne contient la définition du provider (`credentials:{email`), `devLoginEnabled` ni `AUTH_DEV_LOGIN`. Le compilateur remplace `process.env.NODE_ENV` par `"production"` et élimine le bloc. Seules les cartes `.map` (cf. SEC-15) gardent le source.
  - Exécution : l'image a été lancée avec `NODE_ENV=development` et `AUTH_DEV_LOGIN=true` forcés à l'exécution.
    - Sans configuration de production, le démarrage échoue : `instrumentation.ts`, compilé en mode production, refuse la configuration.
    - Avec une configuration de production complète mais factice :
      - `GET /api/auth/providers` ne renvoie que `["microsoft-entra-id"]` ;
      - `POST /api/auth/callback/dev` renvoie 302 vers `/login?error=Configuration`, sans cookie de session ;
      - `/login` n'affiche aucun compte de démo.
- **IDOR, verrous, cron.** Tests `e2e/security.spec.ts` (Playwright, base `freelancehub_e2e`) — résultats en annexe B.
- **Révocation des sessions.** `getCurrentUser()` (`src/lib/auth/dal.ts:17`) relit l'utilisateur et compare `sessionVersion` à chaque appel. Toutes les pages, Server Actions et Route Handlers passent par lui : la fenêtre de révocation est **nulle** pour la validation, l'export et le dépôt de signature (le rafraîchissement de 15 min ne concerne que le JWT, pas l'autorisation). Le proxy ne fait qu'un contrôle optimiste de présence du cookie.
- **Contournement du proxy (classe CVE-2025-29927).**
  - Nuclei : modèle CVE-2025-29927 communautaire et modèle projet (`security/nuclei/nextjs-middleware-bypass.yaml`), 0 constat en dev et en production.
  - Contrôle positif du modèle projet : il détecte bien un serveur simulé vulnérable.
  - Par conception, la DAL ne dépend pas du proxy.
- **Entra ID.**
  - `trustedIdentity()` exige un `tid` égal au tenant attendu et un `oid` au format GUID.
  - La liaison au premier login se fait par e-mail, une seule fois (`updateMany … entraOid: null`), puis toujours par `oid`.
  - Les invités, identifiés par le claim `idp`, sont refusés.
  - Un émetteur multi-tenant fait échouer le démarrage.
  - Limite : cf. SEC-03.
- **JWT et cookies.** Défauts Auth.js : `HttpOnly`, `SameSite=Lax`, `Secure` et préfixe `__Secure-` en HTTPS (cf. SEC-10). `AUTH_SECRET` de 32 caractères minimum, exigé au démarrage (rotation : SEC-19).
- **Concurrence.**
  - Ordre des verrous : soumission PO → Contrat → CRA ; modification de contrat : verrou consultatif → Contrat ; validation : CRA.
  - Aucun cycle n'est possible, donc pas d'interblocage.
  - Toutes les écritures contrôlées se font dans `$transaction` (READ COMMITTED + `FOR UPDATE` sur les lignes relues).
- **Cron et `ReminderLog`.**
  - `timingSafeEqual` après contrôle de longueur ; secret absent ou de moins de 16 caractères → 401 (fermé) ; 32 caractères minimum imposés en production ; pas de handler GET (405).
  - La relance est réservée par contrainte d'unicité avant l'envoi : deux exécutions concurrentes n'envoient qu'une fois.
  - Pas de limite de débit sur le cron (Info : le secret de 32 caractères rend la force brute impraticable).
- **Fichiers.**
  - sharp : `limitInputPixels: 16 000 000`, `failOn: "error"`, formats PNG ou JPEG détectés sur le contenu, sortie forcée en PNG (métadonnées EXIF supprimées).
  - Pièces : type détecté sur les premiers octets, 4 Mo maximum, servies en `attachment` avec `Content-Security-Policy: default-src 'none'; sandbox` et `nosniff`.
  - `bodySizeLimit` : 4,2 Mo.
- **Code d'authenticité.**
  - HMAC-SHA256 avec `AUTH_CODE_SECRET`, distinct de `AUTH_SECRET` (imposé au démarrage).
  - Il signe `id | statut | SHA-256(contenu canonique)`, où le contenu est un JSON à ordre de clés fixe, construit à partir de valeurs figées.
  - La vérification recalcule depuis la base sans faire confiance au code stocké.
- **E-mail.**
  - Seuls l'hôte, le port et les identifiants de `SMTP_URL` sont lus : aucun paramètre d'URL ne peut désactiver TLS.
  - `requireTLS` sur le port de soumission ; vérification du certificat par défaut de nodemailer.
  - Sujet et destinataire nettoyés des CR/LF.
- **Rate limiter.** Clé par utilisateur pour les téléchargements et exports, par IP pour la connexion et `/verify` (cf. SEC-01). Fermé en cas d'erreur base : l'exception remonte, la requête échoue.
- **Infrastructure locale.** PostgreSQL publié sur `127.0.0.1:5433` uniquement. Conteneur applicatif : utilisateur `node` (non root), base épinglée par digest, aucun secret dans les couches (Hadolint et Trivy config : 0 constat). Le système de fichiers peut passer en lecture seule avec un `tmpfs` pour `.next/cache` et un volume pour `STORAGE_DIR`.
- **Rétention.**
  - Simulation par défaut ; `--apply` est le seul chemin qui modifie (non exécuté pendant l'audit).
  - L'anonymisation remplace nom, e-mail, `entraOid`, société, SIRET, commentaires et signature, et révoque les sessions.
  - Les instantanés des CRA conservés gardent les noms (obligation comptable de 10 ans), conformément à `docs/RGPD.md` (cf. SEC-12).
- **Export RGPD.**
  - Autorisé au freelance (ses données uniquement : le paramètre `?freelance=` est ignoré, ce qui est testé) et à l'admin.
  - Ne contient ni données d'autres freelances, ni secrets (pas de `sessionVersion`, `entraOid` ni clés de stockage).
  - Limité à 5 exports par heure.

## Annexe B — Résultats des outils

| Outil | Cible | Résultat | Constats retenus |
|---|---|---|---|
| Semgrep, règles projet (`--test`) | `.semgrep/` | 18/18 tests de règles OK | — |
| Semgrep : p/typescript, p/nextjs, p/react, p/secrets, p/owasp-top-ten | 131 fichiers | **0 constat** | — |
| Semgrep, règles projet | code | 15 constats | SEC-05, SEC-09, SEC-14, SEC-18 ; 11 faux positifs (voir plus haut) |
| Gitleaks | historique (3 commits) | **0 fuite** | — |
| Gitleaks | arbre de travail (fichiers suivis) | 0 fuite | 13 occurrences dans des fichiers ignorés (faux positifs) |
| OSV-Scanner | `package-lock.json` (757 paquets) | 2 groupes : uuid 8.3.2 (CVSS 7,5), minimatch 10.2.6 (6,9) | SEC-07 ; minimatch accepté |
| Socket | — | non exécuté (pas de clé API) | — |
| Trivy fs | dépôt | 3 vulnérabilités moyennes (uuid, minimatch ×2) ; 0 mauvaise configuration ; 0 secret | SEC-07 |
| Trivy config | Dockerfile, docker-compose | **0 constat** | — |
| Trivy image | `freelance-hub:local` | 6 élevées, 15 moyennes, 1 faible, toutes dans le CLI npm de l'image de base ou dans le lockfile déjà couvert | SEC-06, SEC-07 |
| Hadolint | Dockerfile | **0 constat** | — |
| ZAP baseline | dev (:3000) | 0 FAIL, 9 WARN, 57 PASS | SEC-04, SEC-13 ; reste : faux positifs ou dev uniquement |
| ZAP baseline | production (:3100) | 0 FAIL, 8 WARN, 59 PASS | SEC-04, SEC-13 |
| ZAP authentifié (spider + scan actif, compte admin de démo) | dev (:3000), 36 URL dont `/freelances`, `/validation`, `/pilotage`, `/api/rgpd/export` | aucune injection, XSS ni traversée détectée ; CSP et informatifs | SEC-04 |
| Nuclei : modèle projet + CVE-2025-29927 + tags nextjs/nodejs/exposure/misconfig | dev et production | **0 constat** (contrôle positif du modèle projet OK) | — |
| npm audit | dépendances | 0 élevée/critique ; 24 modérées (chaîne ESLint, exceljs) | SEC-07 |
| Playwright `e2e/security.spec.ts` | base `freelancehub_e2e` | **8/8 OK** : IDOR (freelance ↔ freelance, manager hors périmètre, brouillon, intersite), verrous en SQL brut et via Prisma, cron | — |
| Tests existants | — | 91 tests unitaires OK, typecheck et lint OK | — |

**Note sur l'outillage.** Semgrep 1.170 plante silencieusement (« String.sub ») avec `metavariable-pattern` sur les fichiers UTF-8 accentués : le fichier entier sort alors du scan. Les règles projet sont écrites sans ce mécanisme, et la sortie JSON du scan doit avoir `errors: []` (vérifié). `semgrep --test` ignore les dossiers cachés : les tests passent par `security/semgrep-test.sh`.

## Annexe C — Versions et commandes

| Outil | Version | Commande |
|---|---|---|
| Semgrep CE | 1.170.0 (local ; image `semgrep/semgrep:1.170.0` en CI) | `npm run security:semgrep` : `semgrep --test` des règles projet, puis `semgrep scan --metrics=off --config p/typescript --config p/nextjs --config p/react --config p/secrets --config p/owasp-top-ten --config .semgrep --exclude src/generated --exclude .semgrep --exclude "*.test.ts" --json-output … --sarif-output … .` |
| Gitleaks | 8.30.1 | `npm run security:secrets` : `gitleaks git --redact --config .gitleaks.toml .` (historique), puis `gitleaks dir` sur les fichiers suivis |
| OSV-Scanner | 2.2.3 (Docker) | `npm run security:deps` : `osv-scanner scan source --config=osv-scanner.toml --lockfile=package-lock.json --format=json` |
| Socket CLI | 1.8.4 | **Non exécuté** : pas de `SOCKET_SECURITY_API_KEY` |
| Trivy | 0.71.2 | `npm run security:container` : `trivy fs --scanners vuln,misconfig,secret …`, `trivy config .`, `trivy image freelance-hub:local` |
| Hadolint | 2.14.0 (Docker) | `hadolint - < Dockerfile` (`failure-threshold: warning`) |
| OWASP ZAP | 2.16.1 (Docker) | `zap-baseline.py -t http://localhost:3000` et `-t http://localhost:3100` (prod) ; scan authentifié : `bash security/zap/auth-scan.sh` (plan `security/zap/af-auth.yaml`) |
| Nuclei | 3.4.10, 14 433 modèles | modèles projet `-t security/nuclei`, `-id CVE-2025-29927`, `-tags nextjs,nodejs,node,exposure,misconfig -severity low,medium,high,critical`, sur :3000 et :3100 |
| npm audit | npm 11.16.0 | `npm audit --json` (comparaison) |
| CodeQL | workflow `codeql.yml` (`security-extended`) | S'exécute sur GitHub au prochain push ; non exécuté localement |
| Playwright | config du projet | `E2E_DATABASE_URL=…/freelancehub_e2e npx playwright test e2e/security.spec.ts` |
