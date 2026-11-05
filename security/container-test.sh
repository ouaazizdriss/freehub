#!/usr/bin/env bash
# Tests de l'image de production : bash security/container-test.sh [image] [contrôles…]
# Contrôles : npm (SEC-06), sourcemaps (SEC-15), standalone (SEC-16), runtime (toujours exécuté).
set -uo pipefail
IMAGE="${1:-freelance-hub:local}"
shift || true
CHECKS="${*:-npm sourcemaps standalone}"
fail=0
ok() { printf '  \033[32m✓\033[0m %s\n' "$1"; }
ko() { printf '  \033[31m✗\033[0m %s\n' "$1"; fail=1; }
run() { docker run --rm --entrypoint sh "$IMAGE" -c "$1"; }

echo "Image $IMAGE"
# Toujours : utilisateur non root, dépendances natives et polices PDF chargeables.
[[ "$(docker image inspect -f '{{.Config.User}}' "$IMAGE")" == "node" ]] && ok "utilisateur non root" || ko "utilisateur non root"
# Charge les bibliothèques natives et lit leurs fichiers de données comme l'application (polices AFM
# de pdfkit, encodeurs bwip-js, sharp, exceljs) : un fichier oublié par le traçage standalone échoue ici.
if docker run --rm -i --entrypoint node -w /app "$IMAGE" --input-type=module - >/dev/null 2>&1 <<'JS'
// Import ESM, comme le serveur (Turbopack charge ces paquets externes par import()).
const { default: PDF } = await import("pdfkit");
const doc = new PDF();
for (const f of ["Helvetica", "Helvetica-Bold", "Courier", "Courier-Bold"]) doc.font(f).text("ok");
doc.end();
const { default: bwip } = await import("bwip-js/node");
await bwip.toBuffer({ bcid: "code128", text: "CRA-TEST", scale: 2, height: 10 });
const { default: sharp } = await import("sharp");
await sharp({ create: { width: 2, height: 2, channels: 3, background: "#fff" } }).png().toBuffer();
const { default: ExcelJS } = await import("exceljs");
const book = new ExcelJS.Workbook();
book.addWorksheet("t").addRow(["ok"]);
await book.xlsx.writeBuffer();
await import("nodemailer");
await import("pg");
JS
then ok "pdfkit (polices), bwip-js, sharp et exceljs fonctionnels"; else ko "pdfkit / bwip-js / sharp / exceljs en échec"; fi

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
