/**
 * Parité E7 (plan 2.6) : export RGPD et tableau de bord du pilotage calculés par Next.js (Prisma) et par Spring sur la
 * même base de test. Pour chaque freelance actif (et un export par l'Admin) : contenu identique hors `exportedAt` et
 * lignes RGPD_EXPORT du journal (écrites par l'export précédent), texte de Spring identique à JSON.stringify(…, null, 2),
 * même Content-Disposition. Pour chaque profil de pilotage : objet identique. Ignoré sans E7_PARITY=1.
 *
 *   (cd backend && mvn -q package -DskipTests)   # puis backend démarré sur la base _e2e, port 8181, jeton local des e2e
 *   E7_PARITY=1 DATABASE_URL=…/freelancehub_e2e npx vitest run src/__tests__/parity-reporting-gdpr.test.ts
 *
 * Écrit dans la base de test (lignes RGPD_EXPORT) ; résultats détaillés dans E7_OUT (dossier temporaire par défaut).
 */
import { mkdirSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { SignJWT } from "jose";
import pg from "pg";
import { describe, expect, it, vi } from "vitest";

vi.mock("@/lib/documents/http", () => ({
  authorize: vi.fn(),
  fileName: (...parts: string[]) =>
    parts
      .join("-")
      .normalize("NFD")
      .replace(/[̀-ͯ]/g, "")
      .replace(/[^A-Za-z0-9._-]+/g, "-")
      .replace(/-+/g, "-")
      .replace(/^-|-$/g, ""),
}));
vi.mock("@/lib/rate-limit", () => ({ limited: async () => false, tooManyRequests: () => new Response("", { status: 429 }) }));
vi.mock("@/lib/backend/client", () => ({ backend: vi.fn(), backendFile: vi.fn(), orNull: vi.fn(), BackendError: class extends Error {} }));

const SPRING = process.env.E7_SPRING_URL ?? "http://localhost:8181";
/** Secret des jetons locaux des e2e (e2e/spring.ts), pas un secret de production. */
const DEV_TOKEN_SECRET = "e2e-dev-token-secret-0123456789-abcdefghij";

async function bearer(id: string, sv: number) {
  const jwt = await new SignJWT({ sv })
    .setProtectedHeader({ alg: "HS256" })
    .setIssuer("freelance-hub-next-dev")
    .setAudience("freelance-hub-api")
    .setSubject(id)
    .setIssuedAt()
    .setExpirationTime("60s")
    .sign(new TextEncoder().encode(DEV_TOKEN_SECRET));
  return { Authorization: `Bearer ${jwt}` };
}

type Person = { id: string; name: string; email: string; role: string; sv: number; freelancerId: string | null };

/** Sans l'horodatage de l'export ni les lignes RGPD_EXPORT (chaque export en ajoute une, visible dans le suivant). */
function comparable(text: string): string {
  const json = JSON.parse(text);
  delete json.exportedAt;
  json.data.auditTrail = json.data.auditTrail.filter((e: { action: string }) => e.action !== "RGPD_EXPORT");
  return JSON.stringify(json, null, 2);
}

describe.skipIf(process.env.E7_PARITY !== "1")("parité E7 : export RGPD et pilotage, Next.js et Spring", () => {
  it("mêmes exports et mêmes tableaux de bord sur la même base", async () => {
    const name = new URL(process.env.DATABASE_URL ?? "postgresql://x/none").pathname.replace(/^\//, "");
    expect(name, "base de test dédiée (_e2e ou _test) exigée").toMatch(/(_e2e|_test)$/);
    delete process.env.BACKEND_GDPR;
    delete process.env.BACKEND_REPORTING;
    const out = process.env.E7_OUT ?? path.join(tmpdir(), "e7-parity");
    mkdirSync(out, { recursive: true });

    const client = new pg.Client({ connectionString: process.env.DATABASE_URL });
    await client.connect();
    const people = (
      await client.query<Person>(
        `SELECT u.id, u.name, u.email, u.role::text AS role, u."sessionVersion" AS sv, f.id AS "freelancerId"
           FROM "User" u LEFT JOIN "Freelancer" f ON f."userId" = u.id WHERE u.active ORDER BY u.name`,
      )
    ).rows;
    await client.end();

    const http = await import("@/lib/documents/http");
    const { GET } = await import("@/app/api/rgpd/export/route");
    const { dashboard } = await import("@/lib/queries/referential");
    const { todayIso } = await import("@/lib/domain/calendar");
    const report: { line: string; ok: boolean }[] = [];

    const freelancers = people.filter((p) => p.role === "FREELANCE" && p.freelancerId);
    const admin = people.find((p) => p.role === "ADMIN");
    const exports: [Person, Person][] = freelancers.map((f) => [f, f]);
    if (admin && freelancers[0]) exports.push([admin, freelancers[0]]);
    for (const [actor, subject] of exports) {
      vi.mocked(http.authorize).mockResolvedValue({ id: actor.id, name: actor.name, email: actor.email, role: actor.role } as never);
      const byAdmin = actor.role === "ADMIN";
      const local = await GET(new Request(`http://localhost/api/rgpd/export${byAdmin ? `?freelance=${subject.freelancerId}` : ""}`));
      const localText = await local.text();
      const remote = await fetch(`${SPRING}/api/gdpr/export${byAdmin ? `?freelancerId=${subject.freelancerId}` : ""}`, {
        headers: await bearer(actor.id, actor.sv),
      });
      const remoteText = await remote.text();
      writeFileSync(path.join(out, `export-${actor.role}-${subject.freelancerId}-next.json`), localText);
      writeFileSync(path.join(out, `export-${actor.role}-${subject.freelancerId}-spring.json`), remoteText);
      const ok =
        local.status === 200 &&
        remote.status === 200 &&
        comparable(localText) === comparable(remoteText) &&
        remoteText === JSON.stringify(JSON.parse(remoteText), null, 2) &&
        local.headers.get("content-disposition") === remote.headers.get("content-disposition");
      report.push({ line: `export ${actor.role} → ${subject.name}`, ok });
    }

    const today = todayIso();
    for (const p of people.filter((x) => ["MANAGER", "ADMIN", "FINANCE"].includes(x.role))) {
      const local = JSON.parse(JSON.stringify(await dashboard({ id: p.id, name: p.name, email: p.email, role: p.role } as never, today)));
      for (const alert of local.alerts) alert.href ??= null; // `href` absent côté Next.js, null explicite côté Spring
      const remote = await (await fetch(`${SPRING}/api/reporting/dashboard`, { headers: await bearer(p.id, p.sv) })).json();
      writeFileSync(path.join(out, `dashboard-${p.role}-${p.id}-next.json`), JSON.stringify(local, null, 2));
      writeFileSync(path.join(out, `dashboard-${p.role}-${p.id}-spring.json`), JSON.stringify(remote, null, 2));
      report.push({ line: `dashboard ${p.role} ${p.name} (${local.alerts.length} alertes)`, ok: JSON.stringify(local) === JSON.stringify(remote) });
    }

    writeFileSync(path.join(out, "report.txt"), report.map((r) => `${r.ok ? "OK " : "KO "} ${r.line}`).join("\n") + "\n");
    expect(report.filter((r) => !r.ok).map((r) => r.line)).toEqual([]);
    expect(report.length).toBeGreaterThan(0);
  }, 120_000);
});
