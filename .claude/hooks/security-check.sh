#!/usr/bin/env bash
# Hook PostToolUse (Edit|Write) : contrôle de sécurité rapide du fichier modifié.
# - Semgrep : règles projet (.semgrep/) + p/typescript (copie locale en cache) ;
# - Gitleaks : le fichier modifié + les changements indexés.
# Fichiers .ts/.tsx/.js/.mjs uniquement ; budget < 10 s. Sortie courte (une ligne par constat).
# Code 2 + stderr = constats renvoyés à Claude ; 0 sinon. Un outil absent est ignoré, jamais bloquant.
set -uo pipefail

FILE="$(jq -r '.tool_input.file_path // empty' 2>/dev/null)"
[[ -n "$FILE" && -f "$FILE" ]] || exit 0
case "$FILE" in
  *.ts|*.tsx|*.js|*.mjs) ;;
  *) exit 0 ;;
esac
case "$FILE" in
  */node_modules/*|*/src/generated/*|*/.next/*|*/.semgrep/*) exit 0 ;;
esac

ROOT="${CLAUDE_PROJECT_DIR:-$(git -C "$(dirname "$FILE")" rev-parse --show-toplevel 2>/dev/null)}"
[[ -n "$ROOT" ]] || exit 0
cd "$ROOT" || exit 0

CACHE="security/.cache/p-typescript.yml"
if [[ ! -s "$CACHE" ]]; then
  mkdir -p security/.cache
  curl -fsS --max-time 5 -o "$CACHE" "https://semgrep.dev/c/p/typescript" 2>/dev/null || rm -f "$CACHE"
fi

out=""
if command -v semgrep >/dev/null 2>&1; then
  configs=(--config .semgrep)
  [[ -s "$CACHE" ]] && configs+=(--config "$CACHE")
  sg="$(timeout 8 semgrep scan --metrics=off --disable-version-check --quiet "${configs[@]}" --json "$FILE" 2>/dev/null \
    | jq -r '.results[]? | "semgrep \(.extra.severity) \(.check_id | split(".") | last) \(.path):\(.start.line) — \(.extra.message | split("\n")[0])"' 2>/dev/null)"
  [[ -n "$sg" ]] && out+="$sg"$'\n'
fi

if command -v gitleaks >/dev/null 2>&1; then
  gl="$( { timeout 4 gitleaks dir --no-banner --redact --config .gitleaks.toml --report-format json --report-path - "$FILE" 2>/dev/null;
          timeout 4 gitleaks git --staged --no-banner --redact --config .gitleaks.toml --report-format json --report-path - . 2>/dev/null; } \
    | jq -r '.[]? | "gitleaks \(.RuleID) \(.File):\(.StartLine) (valeur masquée)"' 2>/dev/null | sort -u)"
  [[ -n "$gl" ]] && out+="$gl"$'\n'
fi

if [[ -n "$out" ]]; then
  printf 'Contrôle sécurité — constats sur %s :\n%s\n' "${FILE#"$ROOT"/}" "$(printf '%s' "$out" | head -15)" >&2
  exit 2
fi
exit 0
