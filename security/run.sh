#!/usr/bin/env bash
# Point d'entrée unique de l'outillage sécurité (appelé par les scripts npm `security:*`).
# Chaque outil préfère un binaire local s'il est installé, sinon l'image Docker officielle,
# à version épinglée. Les rapports sont écrits dans security/reports/ (non versionné).
#
#   bash security/run.sh semgrep|secrets|secrets-history|deps|supply-chain|container|dast|nuclei|all
#
# Le DAST (ZAP, Nuclei) ne vise QUE localhost : la cible est refusée si ce n'est pas le cas.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
REPORTS="security/reports"
mkdir -p "$REPORTS"

SEMGREP_IMAGE="semgrep/semgrep:1.170.0"
GITLEAKS_IMAGE="zricethezav/gitleaks:v8.30.1"
OSV_IMAGE="ghcr.io/google/osv-scanner:v2.2.3"
TRIVY_IMAGE="aquasec/trivy:0.71.2"
HADOLINT_IMAGE="hadolint/hadolint:v2.14.0"
ZAP_IMAGE="zaproxy/zap-stable:2.16.1"
NUCLEI_IMAGE="projectdiscovery/nuclei:v3.4.10"
SOCKET_CLI="@socketsecurity/cli@1.8.4"
APP_IMAGE="freelance-hub:local"
TARGET="${DAST_TARGET:-http://localhost:3000}"

SEMGREP_RULESETS=(--config p/typescript --config p/nextjs --config p/react --config p/secrets --config p/owasp-top-ten --config .semgrep)
SEMGREP_EXCLUDES=(--exclude node_modules --exclude .next --exclude "security/reports" --exclude ".semgrep" --exclude "*.test.ts")

have() { command -v "$1" >/dev/null 2>&1; }
dock() { docker run --rm -v "$ROOT:/src" -w /src "$@"; }
section() { printf '\n\033[1m== %s ==\033[0m\n' "$1"; }

require_local_target() {
  if ! [[ "$TARGET" =~ ^https?://(localhost|127\.0\.0\.1)(:[0-9]+)?(/|$) ]]; then
    echo "DAST refusé : la cible doit être localhost (reçu : $TARGET)" >&2
    exit 2
  fi
  curl -fsS -o /dev/null --max-time 10 "$TARGET/verify" || { echo "Instance locale injoignable : $TARGET (lancer npm run dev)" >&2; exit 2; }
}

semgrep_scan() {
  section "Semgrep (registre + règles projet)"
  local args=(scan --metrics=off "${SEMGREP_RULESETS[@]}" "${SEMGREP_EXCLUDES[@]}"
    --json-output="$REPORTS/semgrep.json" --sarif-output="$REPORTS/semgrep.sarif" --error --severity ERROR --severity WARNING)
  if have semgrep; then semgrep "${args[@]}" .; else dock "$SEMGREP_IMAGE" semgrep "${args[@]}" .; fi
}

semgrep_test() {
  section "Semgrep — tests des règles projet"
  SEMGREP_IMAGE="$SEMGREP_IMAGE" bash security/semgrep-test.sh
}

gitleaks_run() { if have gitleaks; then gitleaks "$@"; else dock "$GITLEAKS_IMAGE" "$@"; fi; }

secrets_staged() {
  section "Gitleaks — changements indexés"
  gitleaks_run git --staged --redact --no-banner --config .gitleaks.toml .
}

secrets_history() {
  section "Gitleaks — historique git complet"
  gitleaks_run git --redact --no-banner --config .gitleaks.toml \
    --report-format sarif --report-path "$REPORTS/gitleaks.sarif" .
  # Arbre de travail : fichiers suivis + nouveaux fichiers non ignorés (pas .env, .next, node_modules :
  # ignorés par git, ils ne peuvent pas être commités ; .env est contrôlé par le pre-commit s'il est forcé).
  local snap; snap="$(mktemp -d)"
  git ls-files -co --exclude-standard -z | xargs -0 tar -cf - 2>/dev/null | tar -xf - -C "$snap"
  ( cd "$snap" && gitleaks_run dir --redact --no-banner --config "$ROOT/.gitleaks.toml" \
      --report-format json --report-path "$ROOT/$REPORTS/gitleaks-worktree.json" . ) || { rm -rf "$snap"; return 1; }
  rm -rf "$snap"
}

deps_scan() {
  section "OSV-Scanner (package-lock.json)"
  local args=(scan source --config=osv-scanner.toml --lockfile=package-lock.json)
  # Rapport JSON complet et sortie lisible ; échec si une vulnérabilité atteint CVSS 7 (même seuil que la CI).
  dock "$OSV_IMAGE" "${args[@]}" --format=json > "$REPORTS/osv.json" || true
  dock "$OSV_IMAGE" "${args[@]}" --format=table || true
  local high
  high=$(jq '[.results[]?.packages[]?.groups[]? | select((.max_severity // "0" | tonumber) >= 7)] | length' "$REPORTS/osv.json")
  if [[ "$high" -gt 0 ]]; then echo "OSV : $high vulnérabilité(s) de CVSS ≥ 7" >&2; return 1; fi
}

supply_chain() {
  section "Socket — chaîne d'approvisionnement"
  if [[ -z "${SOCKET_SECURITY_API_KEY:-${SOCKET_CLI_API_TOKEN:-}}" ]]; then
    echo "SOCKET_SECURITY_API_KEY absent : Socket ignoré (jeton gratuit sur socket.dev)." >&2
    return 0
  fi
  npx --yes "$SOCKET_CLI" scan create --json --report --no-interactive . > "$REPORTS/socket.json"
}

trivy_run() {
  if have trivy; then trivy "$@"; else docker run --rm -v "$ROOT:/src" -w /src -v /var/run/docker.sock:/var/run/docker.sock "$TRIVY_IMAGE" "$@"; fi
}

container_scan() {
  section "Hadolint (Dockerfile, backend/Dockerfile)"
  docker run --rm -i -v "$ROOT/.hadolint.yaml:/.config/hadolint.yaml:ro" "$HADOLINT_IMAGE" hadolint - < Dockerfile
  docker run --rm -i -v "$ROOT/.hadolint.yaml:/.config/hadolint.yaml:ro" "$HADOLINT_IMAGE" hadolint - < backend/Dockerfile
  section "Trivy fs (vulnérabilités, mauvaise configuration, secrets)"
  trivy_run fs --scanners vuln,misconfig,secret --skip-dirs node_modules --skip-dirs .next \
    --skip-dirs storage --skip-dirs security/reports --ignorefile .trivyignore \
    --format json --output "$REPORTS/trivy-fs.json" .
  trivy_run fs --scanners vuln,misconfig,secret --skip-dirs node_modules --skip-dirs .next \
    --skip-dirs storage --skip-dirs security/reports --ignorefile .trivyignore --severity HIGH,CRITICAL --exit-code 1 .
  section "Trivy config (Dockerfile, docker-compose)"
  trivy_run config --ignorefile .trivyignore --format json --output "$REPORTS/trivy-config.json" .
  trivy_run config --ignorefile .trivyignore --severity HIGH,CRITICAL --exit-code 1 .
  section "Trivy image ($APP_IMAGE)"
  if [[ "${SKIP_IMAGE_BUILD:-}" != "1" ]]; then docker build -t "$APP_IMAGE" .; fi
  trivy_run image --ignorefile .trivyignore --format json --output "$REPORTS/trivy-image.json" "$APP_IMAGE"
  trivy_run image --ignorefile .trivyignore --severity HIGH,CRITICAL --exit-code 1 "$APP_IMAGE"
  section "Tests de l'image ($APP_IMAGE)"
  bash security/container-test.sh "$APP_IMAGE" npm sourcemaps standalone
}

dast_scan() {
  require_local_target
  section "OWASP ZAP — baseline (non authentifié)"
  docker run --rm --network host -v "$ROOT/security/zap:/zap/wrk:rw" -u "$(id -u):$(id -g)" "$ZAP_IMAGE" \
    zap-baseline.py -t "$TARGET" -c baseline.conf -J reports/zap-baseline.json -r reports/zap-baseline.html -I
  section "OWASP ZAP — scan authentifié (connexion de démo)"
  bash security/zap/auth-scan.sh "$TARGET" "$ZAP_IMAGE"
}

nuclei_scan() {
  require_local_target
  section "Nuclei (Next.js / Node, contournement du proxy)"
  # Modèles communautaires conservés dans un volume nommé (téléchargés au premier lancement).
  local nuclei=(docker run --rm --network host -v nuclei-templates:/root/nuclei-templates
    -v "$ROOT/security/nuclei:/custom:ro" -v "$ROOT/$REPORTS:/out" "$NUCLEI_IMAGE" -u "$TARGET" -disable-update-check -silent)
  : > "$REPORTS/nuclei.jsonl"
  # 1. Modèles projet (contournement du proxy, classe x-middleware-subrequest)
  "${nuclei[@]}" -t /custom -jsonl -o /out/nuclei-custom.jsonl || true
  # 2. Modèles communautaires Next.js / Node, dont CVE-2025-29927
  "${nuclei[@]}" -tags nextjs,nodejs,node,exposure,misconfig -severity low,medium,high,critical -jsonl -o /out/nuclei-community.jsonl || true
  "${nuclei[@]}" -id CVE-2025-29927 -jsonl -o /out/nuclei-cve.jsonl || true
  cat "$REPORTS"/nuclei-{custom,community,cve}.jsonl > "$REPORTS/nuclei.jsonl" 2>/dev/null || true
  section "Nuclei — résultats"
  if [[ -s "$REPORTS/nuclei.jsonl" ]]; then jq -r '"\(.info.severity)\t\(."template-id")\t\(."matched-at")"' "$REPORTS/nuclei.jsonl"; else echo "Aucun constat."; fi
}

case "${1:-}" in
  semgrep) semgrep_test; semgrep_scan ;;
  secrets) secrets_staged ;;
  secrets-history) secrets_history ;;
  deps) deps_scan ;;
  supply-chain) supply_chain ;;
  container) container_scan ;;
  dast) dast_scan; nuclei_scan ;;
  nuclei) nuclei_scan ;;
  all)
    # Chaque outil s'exécute même si un précédent échoue ; code de sortie global = échec si l'un échoue.
    status=0
    for step in semgrep_test semgrep_scan secrets_history deps_scan supply_chain container_scan; do "$step" || status=1; done
    if [[ "${SKIP_DAST:-}" != "1" ]]; then dast_scan || status=1; nuclei_scan || status=1; fi
    exit "$status" ;;
  *) echo "usage: $0 semgrep|secrets|secrets-history|deps|supply-chain|container|dast|nuclei|all" >&2; exit 2 ;;
esac
