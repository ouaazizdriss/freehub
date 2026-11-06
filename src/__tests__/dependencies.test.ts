import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

/** Versions installées (package-lock.json) d'un paquet, toutes profondeurs confondues. */
function installed(name: string): string[] {
  const lock = JSON.parse(readFileSync("package-lock.json", "utf8")) as { packages: Record<string, { version?: string }> };
  return Object.entries(lock.packages)
    .filter(([path]) => path === `node_modules/${name}` || path.endsWith(`/node_modules/${name}`))
    .map(([, pkg]) => pkg.version ?? "?");
}

const [major, minor, patch] = [0, 1, 2];
const parts = (v: string) => v.split(".").map(Number);
const atLeast = (v: string, min: string) => {
  const a = parts(v);
  const b = parts(min);
  return a[major] !== b[major] ? a[major] > b[major] : a[minor] !== b[minor] ? a[minor] > b[minor] : a[patch] >= b[patch];
};

describe("SEC-07 : dépendances transitives vulnérables", () => {
  it("uuid ≥ 11.1.1 partout (GHSA-w5hq-g745-h8pq)", () => {
    const versions = installed("uuid");
    expect(versions.length).toBeGreaterThan(0);
    for (const v of versions) expect(atLeast(v, "11.1.1"), `uuid@${v}`).toBe(true);
  });
});

describe("Dépendances à jour de sécurité", () => {
  it("minimatch hors de la plage vulnérable 7.0.0–11.0.0 (GHSA-g3hv-75wg-m249)", () => {
    for (const v of installed("minimatch")) {
      const vulnerable = atLeast(v, "7.0.0") && !atLeast(v, "11.0.1");
      expect(vulnerable, `minimatch@${v}`).toBe(false);
    }
  });

  it("next ≥ 16.4.5 (version corrective)", () => {
    for (const v of installed("next")) expect(atLeast(v, "16.4.5"), `next@${v}`).toBe(true);
  });
});
