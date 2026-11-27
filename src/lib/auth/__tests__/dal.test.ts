import { beforeEach, describe, expect, it, vi } from "vitest";

type FakeSession = { user: { id: string }; sv: number; at?: number } | null;
let session: FakeSession = null;
const user = { id: "u1", name: "Camille Rey", email: "camille@example.com", role: "FREELANCE", active: true, sessionVersion: 3 };

vi.mock("react", () => ({ cache: <T>(fn: T) => fn }));
vi.mock("next/server", () => ({ connection: async () => {} }));
vi.mock("next/navigation", () => ({ redirect: vi.fn() }));
vi.mock("@/auth", () => ({ auth: async () => session }));
vi.mock("@/lib/db", () => ({ db: { user: { findUnique: async () => user } } }));
vi.mock("@/lib/security-log", () => ({ securityEvent: vi.fn() }));
const backend = vi.fn();
vi.mock("@/lib/backend/client", () => ({ backend, BackendError: class extends Error {} }));

const { getCurrentUser } = await import("../dal");
const { forgetFailedRevocations, rememberFailedRevocation } = await import("../revocation");
const HOUR = 3600;
const now = () => Math.floor(Date.now() / 1000);

describe("SEC-03 : durée de session absolue", () => {
  beforeEach(() => vi.unstubAllEnvs());

  it("session ouverte il y a 1 h : acceptée", async () => {
    session = { user: { id: "u1" }, sv: 3, at: now() - HOUR };
    expect(await getCurrentUser()).toMatchObject({ id: "u1" });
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

describe("ADR-0030 : déconnexion que Spring n'a pas pu enregistrer", () => {
  beforeEach(() => {
    vi.unstubAllEnvs();
    forgetFailedRevocations();
    backend.mockReset();
  });

  it("module identity sur Spring : la session déconnectée est refusée sur cette instance, sans appel à Spring", async () => {
    vi.stubEnv("BACKEND_IDENTITY", "spring");
    backend.mockResolvedValue({ data: { ...user, sessionVersion: 3 } });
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
