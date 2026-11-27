import { beforeEach, describe, expect, it, vi } from "vitest";

/**
 * E8-SEC-13 : téléchargement d'une pièce par Next.js. Identifiant vérifié avant l'appel à Spring (ni chemin encodé,
 * ni autre route de Spring sous le même préfixe), statuts de Spring traduits : jamais de 500 pour une requête invalide.
 */
const h = vi.hoisted(() => {
  class BackendError extends Error {
    constructor(
      readonly status: number,
      readonly detail = "",
    ) {
      super(String(status));
    }
  }
  return { backendFile: vi.fn(), BackendError };
});

vi.mock("@/lib/auth/dal", () => ({
  getCurrentUser: async () => ({ id: "u1", name: "Camille Rey", email: "camille@example.com", role: "FREELANCE" }),
}));
vi.mock("@/lib/security-log", () => ({ securityEvent: vi.fn() }));
vi.mock("@/lib/backend/client", () => ({ backendFile: h.backendFile, BackendError: h.BackendError }));

const { GET } = await import("../route");
const UUID = "019a1b2c-3d4e-7f80-9123-456789abcdef";

async function get(id: string) {
  const request = new Request(`http://localhost:3300/api/documents/${encodeURIComponent(id)}`, {
    headers: { "sec-fetch-site": "same-origin" },
  });
  return GET(request, { params: Promise.resolve({ id }) });
}

describe("E8-SEC-13 : /api/documents/[id]", () => {
  beforeEach(() => h.backendFile.mockReset());

  it("identifiant UUID ou cuid : relayé à Spring", async () => {
    h.backendFile.mockResolvedValue(new Response("%PDF-1.7", { status: 200 }));
    expect((await get(UUID)).status).toBe(200);
    expect((await get("cl9ebqhxk00003b600tymydho")).status).toBe(200);
    expect(h.backendFile).toHaveBeenNthCalledWith(1, `/api/compliance/documents/${UUID}`);
  });

  it.each(["../../gdpr/export", "..%2F..%2Fgdpr%2Fexport", "mine", "", "x".repeat(200), `${UUID}/../mine`])(
    "identifiant invalide %j : 400, sans appel à Spring",
    async (id) => {
      const res = await get(id);
      expect(res.status).toBe(400);
      expect(h.backendFile).not.toHaveBeenCalled();
    },
  );

  it.each([
    [400, 400],
    [401, 401],
    [403, 403],
    [404, 404],
    [429, 429],
  ])("statut %i de Spring traduit en %i (plus de 500)", async (spring, expected) => {
    h.backendFile.mockRejectedValueOnce(new h.BackendError(spring, "Requête invalide"));
    expect((await get(UUID)).status).toBe(expected);
  });

  it("autre erreur de Spring : propagée (500 de Next.js)", async () => {
    h.backendFile.mockRejectedValueOnce(new h.BackendError(500));
    await expect(get(UUID)).rejects.toThrow("500");
  });
});
