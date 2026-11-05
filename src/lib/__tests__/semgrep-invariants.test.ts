import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import { homedir } from "node:os";
import path from "node:path";
import { beforeAll, describe, expect, it } from "vitest";

/**
 * Non-régression des invariants de sécurité vérifiés statiquement par les règles `.semgrep/`.
 * Ignoré si Semgrep n'est pas installé (la CI l'exécute dans son propre job).
 */
const SEMGREP = [path.join(homedir(), ".local/bin/semgrep"), "/usr/local/bin/semgrep", "/usr/bin/semgrep"].find(existsSync);

type Finding = { rule: string; path: string; line: number };
let findings: Finding[] = [];

function findingsIn(file: string, rule: string): string[] {
  return findings.filter((f) => f.path === file && f.rule === rule).map((f) => `${f.path}:${f.line}`);
}

describe.skipIf(!SEMGREP)("invariants Semgrep", () => {
  beforeAll(() => {
    const out = execFileSync(
      SEMGREP!,
      [
        "scan",
        "--config",
        ".semgrep",
        "--metrics=off",
        "--quiet",
        "--json",
        "--exclude",
        "src/generated",
        "--exclude",
        "*.test.ts",
        "src",
      ],
      { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 },
    );
    const json = JSON.parse(out) as { results: { check_id: string; path: string; start: { line: number } }[] };
    findings = json.results.map((r) => ({ rule: r.check_id.split(".").at(-1)!, path: r.path, line: r.start.line }));
  }, 120_000);

  it("faux positifs confirmés : actions publiques de connexion et de vérification annotées", () => {
    expect(findings.filter((f) => /^src\/app\/(login|verify)\//.test(f.path))).toEqual([]);
  });

  it("SEC-09 : le code d'authenticité est comparé en temps constant", () => {
    expect(findingsIn("src/lib/documents/content.ts", "timing-unsafe-secret-comparison")).toEqual([]);
  });

  it("SEC-14 : l'action de déconnexion revérifie la session", () => {
    expect(findingsIn("src/components/shell/sidebar.tsx", "server-action-missing-authz")).toEqual([]);
  });

  it("SEC-18 : le dépôt de signature valide son entrée avec Zod", () => {
    expect(findingsIn("src/app/(app)/cra/signature-actions.ts", "server-action-input-not-validated")).toEqual([]);
  });

  it("SEC-05 : les exports Excel neutralisent les formules", () => {
    expect(findingsIn("src/lib/documents/xlsx.ts", "excel-formula-injection")).toEqual([]);
  });

  it("aucun constat Semgrep non justifié dans src/", () => {
    expect(findings.map((f) => `${f.rule} ${f.path}:${f.line}`)).toEqual([]);
  });
});
