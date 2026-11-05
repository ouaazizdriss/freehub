# Outillage sécurité

Toutes les commandes passent par `security/run.sh`. Chaque outil utilise le binaire local s'il est
installé (Semgrep, Gitleaks, Trivy), sinon son image Docker officielle à version épinglée. Les rapports
JSON/SARIF sont écrits dans `security/reports/` (non versionné).

| Script npm | Outils | Cible |
|---|---|---|
| `security:semgrep` | Semgrep CE : `--test` des règles `.semgrep/`, puis p/typescript, p/nextjs, p/react, p/secrets, p/owasp-top-ten et `.semgrep/` | code source |
| `security:secrets` | Gitleaks : historique git complet + arbre de travail (fichiers suivis et nouveaux) | dépôt |
| `security:secrets:staged` | Gitleaks : changements indexés (identique au pre-commit) | index git |
| `security:deps` | OSV-Scanner (lockfile) + Socket (chaîne d'approvisionnement, si `SOCKET_SECURITY_API_KEY`) | dépendances |
| `security:container` | Hadolint (Dockerfile), Trivy fs / config / image (`freelance-hub:local`, construite) | conteneur |
| `security:dast` | OWASP ZAP baseline + scan authentifié (connexion de démo), Nuclei | **localhost uniquement** |
| `security:all` | tout ce qui précède (DAST ignoré avec `SKIP_DAST=1`) | — |
| `security:hooks` | active le pre-commit Gitleaks (`core.hooksPath=.githooks`) | — |

Prérequis du DAST : instance locale lancée (`npm run dev`) avec `AUTH_DEV_LOGIN=true` et la base de démo
seedée. Cible modifiable avec `DAST_TARGET` (refusée si ce n'est pas `localhost` / `127.0.0.1`). Le compte
du scan authentifié est `ZAP_USER_EMAIL` (par défaut l'admin de démo).

## Intégrations

- **Pre-commit** (`.githooks/pre-commit`) : `gitleaks git --staged` (équivalent v8.19+ de
  `gitleaks protect --staged`). Activation : `npm run security:hooks`.
- **Hook Claude Code** (`.claude/settings.json` → `.claude/hooks/security-check.sh`) : après chaque
  `Edit`/`Write` d'un fichier TS/JS, Semgrep (règles projet + copie locale de p/typescript dans
  `security/.cache/`) et Gitleaks (fichier + index). Environ 3 s.
- **CI** (`.github/workflows/security.yml`) : Semgrep, Gitleaks, OSV-Scanner, Trivy sur chaque PR ;
  échec sur les constats élevés/critiques. **CodeQL** (`codeql.yml`) : `javascript-typescript`,
  suite `security-extended`, résultats dans l'onglet Security du dépôt.

## Supprimer un faux positif confirmé

Toujours avec une justification écrite à côté de l'exception, et une trace dans
`security/AUDIT_REPORT.md` (section « Faux positifs confirmés »). Ne jamais désactiver un job ni utiliser
`git commit --no-verify`.

| Outil | Mécanisme |
|---|---|
| Semgrep | commentaire sur la ligne : `// nosemgrep: <rule-id> -- <raison>` |
| Gitleaks | entrée commentée dans `.gitleaks.toml` (`[allowlist]`, chemin ou regex précise), ou `gitleaks:allow` en fin de ligne |
| OSV-Scanner | bloc `[[IgnoredVulns]]` dans `osv-scanner.toml` avec `reason` et `ignoreUntil` |
| Trivy | identifiant dans `.trivyignore`, précédé d'un commentaire (raison, date de réexamen) |
| Hadolint | `# hadolint ignore=DLxxxx` au-dessus de l'instruction, ou `ignored:` dans `.hadolint.yaml` |
| ZAP | règle passée en `IGNORE` dans `security/zap/baseline.conf` |

Un vrai secret détecté n'est jamais mis en liste d'autorisation : il est **révoqué**, puis retiré de
l'historique.
