#!/usr/bin/env bash
# Tests de l'image de production : bash security/container-test.sh [image] [contrôles…]
# Contrôles : npm (SEC-06), sourcemaps (SEC-15), standalone (SEC-16), runtime (toujours exécuté).
set -uo pipefail
IMAGE="${1:-freelance-hub:local}"
shift || true
CHECKS="${*:-npm sourcemaps}"
fail=0
ok() { printf '  \033[32m✓\033[0m %s\n' "$1"; }
ko() { printf '  \033[31m✗\033[0m %s\n' "$1"; fail=1; }
run() { docker run --rm --entrypoint sh "$IMAGE" -c "$1"; }

echo "Image $IMAGE"
# Toujours : utilisateur non root, dépendances natives et polices PDF chargeables.
[[ "$(docker image inspect -f '{{.Config.User}}' "$IMAGE")" == "node" ]] && ok "utilisateur non root" || ko "utilisateur non root"
if run 'cd /app && node -e "
  const PDF = require(require.resolve(\"pdfkit\", { paths: [process.cwd()] }));
  const doc = new PDF(); doc.font(\"Helvetica-Bold\").text(\"ok\"); doc.end();
  require(require.resolve(\"sharp\", { paths: [process.cwd()] }));
  require(require.resolve(\"exceljs\", { paths: [process.cwd()] }));
"' >/dev/null 2>&1; then ok "pdfkit (polices AFM), sharp et exceljs chargés"; else ko "pdfkit / sharp / exceljs non chargeables"; fi

for check in $CHECKS; do
  case "$check" in
    npm)
      out="$(run 'ls -d /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack 2>/dev/null')"
      [[ -z "$out" ]] && ok "SEC-06 : ni npm, ni npx, ni corepack" || ko "SEC-06 : présents : $(echo $out)" ;;
    sourcemaps)
      n="$(run 'find /app -path /app/node_modules -prune -o -name "*.map" -print | wc -l')"
      [[ "$n" -eq 0 ]] && ok "SEC-15 : aucune carte de sources dans /app" || ko "SEC-15 : $n fichiers .map dans /app" ;;
    standalone)
      size=$(docker image inspect -f '{{.Size}}' "$IMAGE")
      mb=$((size / 1024 / 1024))
      [[ $mb -lt 450 ]] && ok "SEC-16 : image de ${mb} Mo (< 450)" || ko "SEC-16 : image de ${mb} Mo (≥ 450)"
      out="$(run 'ls -d /app/server.js 2>/dev/null; ls -d /app/node_modules/prisma /app/node_modules/typescript /app/node_modules/.bin 2>/dev/null')"
      [[ "$out" == "/app/server.js" ]] && ok "SEC-16 : sortie standalone, sans CLI Prisma ni outillage" || ko "SEC-16 : $(echo $out)" ;;
    *) echo "contrôle inconnu : $check" >&2; exit 2 ;;
  esac
done
exit $fail
