# Rapport d'analyse Semgrep — Freelance Hub

| Fiche | |
|---|---|
| Objet | Analyse statique de sécurité (SAST) par Semgrep, revue de chaque constat et plan de correction |
| Date | 26 novembre 2026 |
| Version analysée | Branche `feat/spring-modulith`, arbre de travail non commité : état après E8 et après les corrections de l'audit E8 (`security/AUDIT_REPORT_E8.md`) |
| Outil | Semgrep Community Edition 1.170.0 (version épinglée dans la CI et dans `security/run.sh`), `--metrics=off` |
| Périmètre | 439 fichiers : backend Spring (129 fichiers Java hors tests), Next.js (99 fichiers TS et TSX hors tests unitaires), scripts, e2e, workflows CI, Dockerfiles, configuration |
| Résultat | **Aucune vulnérabilité confirmée.** Passe 1 (jeux du projet, identiques à la CI) : 0 constat. Passe 2 (21 jeux) : 15 constats, tous des faux positifs après revue du code |
| Rapports bruts | `security/reports/semgrep.json` et `.sarif` (passe 1) ; `security/reports/semgrep-extended.json` et `.sarif` (passe 2), non versionnés |

## 1. Synthèse

- **0 vulnérabilité confirmée.** Les 15 constats de la passe étendue ont été vérifiés un par un dans le code : ce
  sont des faux positifs. 14 étaient déjà connus et justifiés par l'audit E8 ; le 15e vient d'un jeu de règles
  ajouté pour ce rapport (`p/javascript`) et porte sur du code de test e2e.
- **Le code ajouté par les corrections de l'audit E8 ne produit aucun constat** (`ImageSlots`, `TaskDatabaseChecks`,
  `SignIn`, `ProductionChecks`, `JwtConfig`, `production-config.ts`, `auth-error.ts`, migrations V16 et V17).
- **Les 19 tests des règles du projet (`.semgrep/`) passent**, et les invariants de sécurité vérifiés par ces règles
  tiennent (0 constat en passe 1).
- **Plan de correction : 10 actions, environ une journée, aucune urgente.** L'objectif est de ramener la passe
  étendue à 0 constat (deux petits remaniements, des exclusions ligne à ligne justifiées), puis de l'activer en CI :
  aujourd'hui, le job Semgrep de la CI ne couvre le backend Java que par `p/owasp-top-ten` (§ 5).

| Passe | Jeux de règles | Règles exécutées | Fichiers | Constats | Erreurs | Vrais positifs |
|---|---|---|---|---|---|---|
| 1 — projet (= CI) | 6 | 374 | 439 | 0 | 0 | 0 |
| 2 — étendue | 21 | 788 | 439 | 15 (3 ERROR, 12 WARNING, 0 INFO) | 0 | 0 |
| Tests des règles du projet | `.semgrep/` | — | — | 19/19 réussis | — | — |

## 2. Méthode et périmètre

**Passe 1 — jeux du projet** : `bash security/run.sh semgrep`, mêmes jeux que le job `semgrep` de
`.github/workflows/security.yml` : `p/typescript`, `p/nextjs`, `p/react`, `p/secrets`, `p/owasp-top-ten` et les règles
du projet `.semgrep/` (invariants de `CLAUDE.md`). Le script lance d'abord les tests des règles du projet
(`semgrep --test`), puis l'analyse, bloquante sur ERROR et WARNING.

**Passe 2 — jeux étendus**, sans filtre de sévérité (INFO compris) : `p/default`, `p/cwe-top-25`, `p/owasp-top-ten`,
`p/security-audit`, `p/java`, `p/findsecbugs`, `p/jwt`, `p/sql-injection`, `p/insecure-transport`, `p/xss`,
`p/command-injection`, `p/javascript`, `p/typescript`, `p/nodejs`, `p/nextjs`, `p/react`, `p/secrets`,
`p/github-actions`, `p/dockerfile`, `p/docker-compose` et `.semgrep/`. Les règles en double entre jeux ne sont
exécutées qu'une fois (1 423 règles chargées, 788 applicables aux langages présents).

**Exclusions** (les deux passes) : `node_modules`, `.next`, `backend/target`, `storage`, `security/reports`,
`.semgrep` (les règles elles-mêmes), tests unitaires (`*.test.ts`, `backend/src/test`). Sont aussi écartés : les
fichiers binaires (images, PDF), 3 PDF de plus de 1 Mo (documentation), le module de test `src/test/server-only.ts`
(motifs par défaut de Semgrep) et les liens symboliques `.claude/skills/prisma-*` et `.windsurf/skills/prisma-*`. Tout le
code applicatif est couvert, y compris les fichiers créés aujourd'hui et pas encore suivis par git.

**Triage** : chaque constat est vérifié dans le code (origine des données, chemin jusqu'à l'appel signalé), puis
classé en vrai positif, faux positif ou à surveiller. Les secrets ne sont jamais reproduits dans ce rapport.

**Environnement** : l'installation locale de Semgrep (`~/.local/bin/semgrep`) ne démarre plus : l'environnement
pipx pointe vers Python 3.14 au lieu de 3.12. L'analyse utilise la même version 1.170.0, lancée sous Python 3.12 par
un script d'appel temporaire, avec un `HOME` temporaire. L'installation de l'utilisateur n'a pas été modifiée (action
PC-07).

## 3. Résultats

### 3.1 Passe 1 — jeux du projet (identiques à la CI)

0 constat, 0 erreur, 374 règles sur 439 fichiers. Les tests des règles du projet passent (19/19). Résultat identique à
celui de l'audit E8 : les corrections du 26 novembre n'introduisent aucun constat.

### 3.2 Passe 2 — jeux étendus

| # | Règle | Sév. | Fichier : ligne | Verdict |
|---|---|---|---|---|
| 1 | `find_sec_bugs.IMPROPER_UNICODE-1` | ERROR | `compliance/internal/ComplianceService.java:195` | Faux positif (§ 4.2) |
| 2 | `find_sec_bugs.IMPROPER_UNICODE-1` | ERROR | `documents/internal/Fr.java:72` | Faux positif (§ 4.2) |
| 3 | `find_sec_bugs.IMPROPER_UNICODE-1` | ERROR | `platform/FileResponses.java:19` | Faux positif (§ 4.2) |
| 4 | `find_sec_bugs.CUSTOM_INJECTION-2` | WARNING | `audit/internal/AuditRetention.java:29` | Faux positif (§ 4.1) |
| 5 | `find_sec_bugs.CUSTOM_INJECTION-2` | WARNING | `compliance/internal/ComplianceRetention.java:46` | Faux positif (§ 4.1) |
| 6–7 | `find_sec_bugs.CUSTOM_INJECTION-2` (×2) | WARNING | `compliance/internal/ComplianceRetention.java:67` | Faux positif (§ 4.1) |
| 8 | `find_sec_bugs.XSS_SERVLET_PARAMETER-1` | WARNING | `documents/internal/DocumentsController.java:65` | Faux positif (§ 4.3) |
| 9 | `find_sec_bugs.HARD_CODE_KEY-2` | WARNING | `notification/internal/MailTemplates.java:15` | Faux positif (§ 4.4) |
| 10–11 | `find_sec_bugs.HARD_CODE_KEY-2` (×2) | WARNING | `platform/internal/SecurityConfig.java:57-58` | Faux positif (§ 4.4) |
| 12 | `find_sec_bugs.CUSTOM_INJECTION-2` | WARNING | `referential/internal/ReferentialQueries.java:377` | Faux positif (§ 4.1) |
| 13–14 | `find_sec_bugs.CUSTOM_INJECTION-2` (×2) | WARNING | `reporting/internal/Dashboards.java:123` | Faux positif (§ 4.1) |
| 15 | `javascript…detect-non-literal-regexp` | WARNING | `e2e/helpers.ts:23` | Faux positif, code de test (§ 4.5) |

Chemins Java relatifs à `backend/src/main/java/com/freelancehub/`. Comparaison avec l'audit E8 : constats 1 à 14
identiques (le n° 1 était à la ligne 187 avant la correction E8-SEC-05) ; constat 15 nouveau, dû au jeu
`p/javascript` ajouté pour ce rapport.

## 4. Analyse des constats

### 4.1 Concaténation dans une requête SQL — `CUSTOM_INJECTION-2` (7 constats)

La règle signale toute chaîne non littérale passée à une méthode qui exécute du SQL. Dans les 5 emplacements, la
partie variable est un **fragment SQL constant, écrit dans le code**, choisi selon le rôle ou l'appelant. Aucune valeur
venant d'une requête HTTP, de la base ou d'un utilisateur n'est concaténée : toutes passent en paramètres liés
(`:scopeUser`, `:scopeSince`, `:cutoff`, `:id`…).

- `Dashboards.java:123` et `ReferentialQueries.java:377` : fragment de périmètre renvoyé par `missionScope(user)` ou
  `Scope.freelancer(viewer, "f")`, c'est-à-dire `"TRUE"`, `"FALSE"` ou `m.manager_id = :scopeUser`. L'alias (`"f"`,
  `"m"`, `"sm"`) est une constante du code.
- `ComplianceRetention.java:46, 67` : constante `EXPIRED_DOCUMENTS` (`static final`).
- `AuditRetention.java:29` : paramètre `where` d'une méthode privée, appelée trois fois avec des littéraux
  (lignes 38, 40 et 42).

```java
// Dashboards.java : le fragment ne dépend que du rôle, la valeur est liée
if (user.role() == Role.MANAGER) return "m.manager_id = :scopeUser";
if (user.is(Role.ADMIN, Role.FINANCE)) return "TRUE";
return "FALSE";
```

**Verdict : faux positif.** L'invariant 4 de `CLAUDE.md` (SQL constant, paramètres liés) est respecté. À conserver :
la règle reste utile pour signaler toute concaténation future ; l'exclusion doit donc être faite ligne à ligne
(PC-03), pas en retirant la règle.

### 4.2 Normalisation Unicode — `IMPROPER_UNICODE-1` (3 constats, sévérité ERROR)

La règle signale tout appel à `Normalizer.normalize`, parce qu'une normalisation faite **après** un contrôle peut le
contourner : par exemple un caractère pleine chasse qui devient `/` après la vérification d'un chemin. Ici, la
normalisation est toujours faite **avant** le filtrage, ou sert seulement à l'affichage.

- `FileResponses.fileName` (`:19`) : NFD, suppression des accents, puis liste blanche `[A-Za-z0-9._-]` : le nom de
  fichier de `Content-Disposition` est de l'ASCII sûr.
- `ComplianceService.safeName` (`:195`) : NFC, puis remplacement de tout caractère hors lettres, chiffres et
  ` ._()-`, puis troncature à 120 caractères. Ce nom n'est qu'un libellé : les fichiers sont stockés sous une clé
  générée par le serveur (invariant 9).
- `Fr.java:72` : translittération des caractères absents des polices du PDF (WinAnsi) ; sortie vers le texte du PDF,
  sans contrôle de sécurité en aval.

**Verdict : faux positif.** Le vrai risque Unicode du projet, la liaison de compte par un e-mail contenant des
caractères proches de l'ASCII (E8-SEC-03), est corrigé ailleurs (`SignIn.linkableEmail`, ASCII seul). Ces trois
constats sont de sévérité ERROR : ils bloqueraient la CI si `p/findsecbugs` y était ajouté sans exclusion (PC-04).

### 4.3 Paramètre de servlet — `XSS_SERVLET_PARAMETER-1` (1 constat)

`DocumentsController.wantsDownload` lit `getParameterMap()` et `getQueryString()` seulement pour savoir si
`?download` est présent. Le résultat est un booléen qui choisit `attachment` ou `inline`. Rien de la requête n'est
renvoyé dans la réponse.

**Verdict : faux positif.** Remaniement simple qui fait disparaître le constat et l'usage direct de l'API servlet :
un paramètre `@RequestParam(name = "download", required = false)` (PC-01).

### 4.4 Clé codée en dur — `HARD_CODE_KEY-2` (3 constats)

La règle se fonde sur le nom des constantes. `SIGN_IN_PATH` (chemin `/api/identity/sign-in/entra`), `ENTRA_SIGN_IN`
(nom de l'autorité Spring Security qui ouvre l'endpoint de connexion) et `SIGNATURE` (signature des e-mails, « — Freelance Hub ») ne sont pas des clés.

**Verdict : faux positif.** Les secrets sont contrôlés par `p/secrets`, Gitleaks (pre-commit et CI) et
`ProductionChecks` ; aucun secret n'est dans le code applicatif (PC-05).

### 4.5 Expression régulière non littérale — `detect-non-literal-regexp` (1 constat)

`e2e/helpers.ts:23` construit `new RegExp(name)` pour cliquer sur le bouton d'un compte de démonstration. `name` vient
du code des tests (noms des comptes de démonstration), jamais d'un utilisateur : pas de déni de service par
expression régulière possible.

**Verdict : faux positif, code de test.** Correction triviale qui rend aussi le test plus robuste (un nom contenant
une parenthèse casserait l'expression) : `getByRole("button", { name })`, qui cherche déjà une sous-chaîne (PC-02).

## 5. Plan de correction

Aucun constat ne demande de correction de sécurité. Le plan vise trois buts : (1) ramener la passe étendue à
0 constat, sans masquer de futurs vrais positifs ; (2) l'activer en CI, où le backend Java n'est couvert aujourd'hui
que par `p/owasp-top-ten` ; (3) remettre en état l'outillage local.

| ID | Action | N° | Prio | Effort | Vérification |
|---|---|---|---|---|---|
| PC-01 | `DocumentsController` : `wantsDownload(request)` remplacé par `@RequestParam(name = "download", required = false) String download` ; `?download` avec ou sans valeur = pièce jointe, comme aujourd'hui | 8 | P1 | XS (< 1 h) | `DocumentsIT` (aperçu `inline`, `?download` en pièce jointe, ligne 140) ; e2e |
| PC-02 | `e2e/helpers.ts` : `getByRole("button", { name })` au lieu de `new RegExp(name)` | 15 | P2 | XS | e2e 37/37 |
| PC-03 | Fragments SQL constants : commentaire `nosemgrep: gitlab.find_sec_bugs.CUSTOM_INJECTION-2` avec justification sur les 5 lignes ; la règle reste active pour tout nouveau code | 4–7, 12–14 | P1 | XS | Passe 2 : constats absents ; revue de chaque justification |
| PC-04 | Normalisation Unicode : `nosemgrep: gitlab.find_sec_bugs.IMPROPER_UNICODE-1` justifié (normalisation avant liste blanche ; translittération pour le PDF) | 1–3 | P1 | XS | Passe 2 : constats absents |
| PC-05 | Fausses clés : `nosemgrep: gitlab.find_sec_bugs.HARD_CODE_KEY-2` justifié sur les 3 constantes. Autre option : exclure la règle en CI (`--exclude-rule`), puisque Gitleaks et `p/secrets` couvrent les secrets | 9–11 | P1 | XS | Passe 2 : constats absents |
| PC-06 | CI : ajouter au job `semgrep` de `security.yml`, et à `security/run.sh`, les jeux `p/java`, `p/findsecbugs`, `p/jwt`, `p/security-audit`, `p/sql-injection`, `p/insecure-transport`, `p/javascript`, `p/nodejs`, `p/github-actions`, `p/dockerfile` ; bloquant sur ERROR **et** WARNING (comme `run.sh`) ; après PC-01 à PC-05 | — | P1 | S (½ j) | Job `semgrep` vert sur la PR ; SARIF publié dans GitHub |
| PC-07 | Poste local : réparer Semgrep (`pipx reinstall semgrep --python python3.12`) pour `npm run security:semgrep` et `semgrep-invariants.test.ts` | — | P2 | XS | `semgrep --version` ; `npm test` sans contournement |
| PC-08 | `security/run.sh` : la cible DAST par défaut est `http://localhost:3000`, port occupé sur ce poste par une autre application ; exiger `DAST_TARGET` ou viser par défaut l'instance de test (3300). Constat hors Semgrep, relevé pendant l'analyse | — | P2 | XS | `run.sh dast` sans `DAST_TARGET` : refus explicite |
| PC-09 | Monter Semgrep de 1.170.0 à la version courante, ensemble dans la CI, `run.sh` et le poste ; rejouer les deux passes et mettre à jour ce rapport | — | P3 | S | Deux passes à 0 constat |
| PC-10 | Hygiène du dépôt au prochain commit : 31 fichiers supprimés de l'arbre de travail mais encore présents dans l'index ; un fichier `.pyc` commité par erreur dans `e30b1f5` (supprimé, `__pycache__/` et `*.pyc` ajoutés à `.gitignore` le 26 novembre) | — | P1 | XS | `git status` propre ; Gitleaks sans fichier fantôme |

Responsable : l'équipe de développement, sauf PC-07 (propriétaire du poste) et PC-10 (propriétaire du dépôt).

**Séquencement.**

- **Lot A (une PR, environ ½ journée)** : PC-01 à PC-05. Critère : passe 2 rejouée à 0 constat et 0 erreur ;
  chaque `nosemgrep` cite l'identifiant de la règle et sa justification ; `mvn verify`, `npm test` et e2e verts.
- **Lot B** : PC-06, dans la même PR ou juste après ; la CI devient le garde-fou permanent.
- **Lot C** : PC-07 et PC-08 (outillage), PC-10 avec le commit de la branche (lui-même en attente de la décision sur
  Gitleaks, E8-SEC-11).
- **Lot D** : PC-09 après le premier passage de la CI sur GitHub.

**Critères d'acceptation** : passe 1 et passe 2 à 0 constat ; tests des règles du projet 19/19 ; job `semgrep` de la
CI vert avec les jeux étendus ; aucun `nosemgrep` sans justification. Une revue trimestrielle des exclusions est
recommandée.

## 6. Limites et recommandations

- **Semgrep CE analyse fichier par fichier.** Il ne suit pas une donnée d'un fichier à l'autre (pas d'analyse de
  propagation inter-fichiers sans Semgrep Pro). Une passe à 0 constat ne prouve donc pas l'absence de vulnérabilité.
  Compléments déjà en place ou prévus :
  - **CodeQL** : analyse inter-procédurale de TypeScript, et de Java depuis la correction E8-SEC-07 ; premiers
    résultats Java à examiner après le premier push ;
  - **tests d'architecture** : `ModularityTests`, `TableOwnershipTest` ;
  - **tests d'intégration** des contrôles d'accès (`*IT`) ;
  - **revue manuelle** de l'audit E8.
- **Les règles du projet (`.semgrep/`) ne couvrent que Next.js.** Côté Spring, les invariants sont tenus par les tests
  (invariant 4 : `TableOwnershipTest` ; contrôles d'accès : `*IT`). Une règle projet Java qui interdirait toute
  concaténation non constante dans `JdbcClient.sql(...)` est possible, mais difficile à écrire sans faux positifs ;
  la règle `CUSTOM_INJECTION-2`, active en CI avec exclusions ligne à ligne (PC-03, PC-06), joue ce rôle.
- **Secrets.** `p/secrets` ne trouve rien dans le code analysé. Les deux secrets synthétiques des données de test
  restent signalés par Gitleaks et attendent la décision du propriétaire (E8-SEC-11).

## 7. Reproduire l'analyse

```bash
# Passe 1 (identique à la CI) : tests des règles du projet puis analyse
bash security/run.sh semgrep

# Passe 2 (jeux étendus, toutes sévérités)
semgrep scan --metrics=off \
  --config p/default --config p/cwe-top-25 --config p/owasp-top-ten --config p/security-audit \
  --config p/java --config p/findsecbugs --config p/jwt --config p/sql-injection --config p/insecure-transport \
  --config p/xss --config p/command-injection --config p/javascript --config p/typescript --config p/nodejs \
  --config p/nextjs --config p/react --config p/secrets --config p/github-actions --config p/dockerfile \
  --config p/docker-compose --config .semgrep \
  --exclude node_modules --exclude .next --exclude security/reports --exclude .semgrep --exclude '*.test.ts' \
  --exclude backend/src/test --exclude backend/target --exclude storage \
  --json-output=security/reports/semgrep-extended.json --sarif-output=security/reports/semgrep-extended.sarif .
```

## 8. Historique

| Version | Date | Auteur | Modification |
|---|---|---|---|
| 1.0 | 2026-11-26 | Sécurité applicative | Première analyse : deux passes, triage des 15 constats, plan de correction PC-01 à PC-10 |
