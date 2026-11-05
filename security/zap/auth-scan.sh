#!/usr/bin/env bash
# Scan ZAP authentifié contre l'instance LOCALE, via la connexion de démo (provider Auth.js « dev »).
#   bash security/zap/auth-scan.sh [cible] [image]
# 1. récupère un jeton CSRF Auth.js, ouvre une session avec ZAP_USER_EMAIL (admin de démo par défaut) ;
# 2. lance le plan d'automatisation af-auth.yaml, qui injecte le cookie de session dans chaque requête.
# Le cookie n'est jamais affiché ; il ne transite que par l'environnement du conteneur.
set -euo pipefail

TARGET="${1:-http://localhost:3000}"
ZAP_IMAGE="${2:-zaproxy/zap-stable:2.16.1}"
EMAIL="${ZAP_USER_EMAIL:-admin@demo.freelancehub.local}"
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

[[ "$TARGET" =~ ^https?://(localhost|127\.0\.0\.1)(:[0-9]+)?$ ]] || { echo "Cible non locale refusée : $TARGET" >&2; exit 2; }

JAR="$(mktemp)"
trap 'rm -f "$JAR"' EXIT
CSRF="$(curl -fsS -c "$JAR" -b "$JAR" "$TARGET/api/auth/csrf" | jq -r .csrfToken)"
curl -fsS -o /dev/null -c "$JAR" -b "$JAR" -X POST "$TARGET/api/auth/callback/dev" \
  --data-urlencode "csrfToken=$CSRF" --data-urlencode "email=$EMAIL" --data-urlencode "callbackUrl=$TARGET/"
SESSION="$(awk '$6 ~ /session-token$/ {print $6"="$7}' "$JAR" | head -1)"
[[ -n "$SESSION" ]] || { echo "Connexion de démo impossible (AUTH_DEV_LOGIN=true ? compte $EMAIL seedé ?)" >&2; exit 2; }
echo "Session ouverte pour $EMAIL (cookie non affiché)."

mkdir -p "$DIR/reports"
docker run --rm --network host -u "$(id -u):$(id -g)" \
  -e ZAP_TARGET="$TARGET" -e ZAP_AUTH_COOKIE="$SESSION" \
  -v "$DIR:/zap/wrk:rw" "$ZAP_IMAGE" zap.sh -cmd -port "${ZAP_PORT:-8091}" -autorun /zap/wrk/af-auth.yaml
