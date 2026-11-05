#!/usr/bin/env bash
# `semgrep --test` ignore les dossiers cachés : les règles de .semgrep/ sont testées depuis une copie.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
cp -r "$ROOT/.semgrep" "$TMP/rules"
if command -v semgrep >/dev/null 2>&1; then
  semgrep --metrics=off --disable-version-check --test "$TMP/rules"
else
  docker run --rm -v "$TMP/rules:/rules:ro" "${SEMGREP_IMAGE:-semgrep/semgrep:1.170.0}" semgrep --metrics=off --test /rules
fi
