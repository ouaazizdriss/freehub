import { beforeEach, describe, expect, it, vi } from "vitest";

type FakeSession = { user: { id: string }; sv: number; at?: number } | null;
let session: FakeSession = null;
const user = { id: "u1", name: "Camille Rey", email: "camille@example.com", role: "FREELANCE", sessionVersion: 3 };

vi.mock("react", () => ({ cache: <T>(fn: T) => fn }));
vi.mock("next/server", () => ({ connection: async () => {} }));
vi.mock("next/navigation", () => ({ redirect: vi.fn() }));
vi.mock("@/auth", () => ({ auth: async () => session }));
vi.mock("@/lib/security-log", () => ({ securityEvent: vi.fn() }));
const backend = vi.fn();
class BackendError extends Error {
  constructor(readonly status: number) {
    super(String(status));
  }
}
vi.mock("@/lib/backend/client", () => ({ backend, BackendError }));

const { getCurrentUser } = await import("../dal");
const { BackendAuthError } = await import("@/lib/backend/auth-error");
const { forgetFailedRevocations, rememberFailedRevocation } = await import("../revocation");
const HOUR = 3600;
const now = () => Math.floor(Date.now() / 1000);

describe("SEC-03 : durée de session absolue", () => {
  beforeEach(() => {
    vi.unstubAllEnvs();
    backend.mockReset();
    backend.mockResolvedValue({ data: user });
  });

  it("session ouverte il y a 1 h : acceptée, compte relu par Spring", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    expect(await getCurrentUser()).toEqual({ id: "u1", name: "Camille Rey", email: "camille@example.com", role: "FREELANCE" });
    expect(backend).toHaveBeenCalledWith("/api/identity/me", { actor: { id: "u1", sessionVersion: 3 } });
  });

  it("session ouverte il y a 11 h, même rafraîchie depuis : refusée (réauthentification Entra)", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() - 11 * HOUR };
    expect(await getCurrentUser()).toBeNull();
  });

  it("jeton sans heure d'authentification (émis avant la correction) : refusé", async () => {
    session = { user: { id: "u1" }, sv: 3 };
    expect(await getCurrentUser()).toBeNull();
  });

  it("durée configurable par SESSION_MAX_HOURS", async () => {
    vi.stubEnv("SESSION_MAX_HOURS", "4");
    session = { user: { id: "u1" }, sv: 3, at: now() - 5 * HOUR };
    expect(await getCurrentUser()).toBeNull();
  });

  it("heure d'authentification dans le futur : refusée", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() + HOUR };
    expect(await getCurrentUser()).toBeNull();
  });
});

describe("SEC-08 : session révoquée ou compte désactivé", () => {
  beforeEach(() => backend.mockReset());

  it("version de session différente de celle relue par Spring : refusée", async () => {
    backend.mockResolvedValue({ data: { ...user, sessionVersion: 4 } });
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    expect(await getCurrentUser()).toBeNull();
  });

  it("compte désactivé ou session révoquée (401 / 403 de Spring) : refusée ; autre erreur propagée", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    for (const status of [401, 403]) {
      backend.mockRejectedValueOnce(new BackendError(status));
      expect(await getCurrentUser()).toBeNull();
    }
    backend.mockRejectedValueOnce(new BackendError(500));
    await expect(getCurrentUser()).rejects.toThrow("500");
  });

  it("E8-SEC-13 : jeton d'accès expiré et non renouvelable (BackendAuthError) : session expirée, pas d'erreur 500", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    for (const reason of [
      "Renouvellement du jeton d'accès refusé",
      "Jeton d'accès expiré",
      "Session sans jeton d'accès à l'API",
    ]) {
      backend.mockRejectedValueOnce(new BackendAuthError(reason));
      expect(await getCurrentUser()).toBeNull();
    }
    backend.mockRejectedValueOnce(new Error("réseau"));
    await expect(getCurrentUser()).rejects.toThrow("réseau");
  });
});

describe("ADR-0030 : déconnexion que Spring n'a pas pu enregistrer", () => {
  beforeEach(() => {
    vi.unstubAllEnvs();
    forgetFailedRevocations();
    backend.mockReset();
  });

  it("la session déconnectée est refusée sur cette instance, sans appel à Spring", async () => {
    backend.mockResolvedValue({ data: user });
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    expect(await getCurrentUser()).toMatchObject({ id: "u1" });
    rememberFailedRevocation("u1", 3);
    expect(await getCurrentUser()).toBeNull();
    expect(backend).toHaveBeenCalledTimes(1);
    // Nouvelle connexion, après la déconnexion : acceptée.
    session = { user: { id: "u1" }, sv: 3, at: now() + 1 };
    expect(await getCurrentUser()).toMatchObject({ id: "u1" });
  });
});
