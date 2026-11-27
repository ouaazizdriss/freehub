/**
 * ADR-0030 : connexion et déconnexion par Spring (module identity basculé), sans Prisma.
 * NextAuth est remplacé par un double qui capture la configuration : les rappels de src/auth.ts sont appelés comme le
 * fait @auth/core (lib/actions/callback/index.js) — mêmes objets `account` et `user` passés à signIn puis à jwt.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

type Config = {
  providers: { id?: string; authorize?: (raw: unknown) => Promise<unknown> }[];
  callbacks: {
    signIn: (p: {
      user: Record<string, unknown>;
      account: Record<string, unknown> | null;
      profile?: unknown;
    }) => Promise<boolean>;
    jwt: (p: {
      token: Record<string, unknown>;
      user?: unknown;
      account?: Record<string, unknown> | null;
      profile?: unknown;
    }) => Promise<Record<string, unknown>>;
  };
  events: { signOut: (m: { token: Record<string, unknown> }) => Promise<void> };
};

const h = vi.hoisted(() => {
  class BackendError extends Error {
    constructor(
      readonly status: number,
      readonly type: string,
    ) {
      super(type);
    }
  }
  return {
    config: null as unknown,
    backend: vi.fn(),
    securityEvent: vi.fn(),
    sendMail: vi.fn(async () => true),
    bearerForSession: vi.fn(),
    db: { user: { findUnique: vi.fn(), updateMany: vi.fn(), findUniqueOrThrow: vi.fn() } },
    BackendError,
  };
});

vi.mock("next-auth", () => ({
  default: (config: unknown) => {
    h.config = config;
    return { handlers: {}, auth: vi.fn(), signIn: vi.fn(), signOut: vi.fn() };
  },
}));
vi.mock("next-auth/providers/credentials", () => ({ default: (c: object) => ({ type: "credentials", ...c }) }));
vi.mock("next-auth/providers/microsoft-entra-id", () => ({
  default: Object.assign((c: object) => ({ id: "microsoft-entra-id", ...c }), { id: "microsoft-entra-id" }),
}));
vi.mock("@/lib/db", () => ({ db: h.db }));
vi.mock("@/lib/backend/client", () => ({ backend: h.backend, BackendError: h.BackendError }));
vi.mock("@/lib/backend/token", () => ({ bearerForSession: h.bearerForSession }));
vi.mock("@/lib/security-log", () => ({
  securityEvent: h.securityEvent,
  maskEmail: (e: string | null | undefined) => (e ? `${e.slice(0, 1)}***@${e.split("@")[1]}` : "—"),
}));
vi.mock("@/lib/notify", () => ({
  sendMail: h.sendMail,
  accountLinkedMail: (p: { to: string; name: string }) => ({ to: p.to, subject: "liaison", text: p.name }),
}));
vi.mock("@/lib/rate-limit", () => ({ clientIp: async () => "203.0.113.7", limited: vi.fn(async () => false) }));

const TENANT = "11111111-2222-3333-4444-555555555555";
const ENTRA_ENV = {
  BACKEND_IDENTITY: "spring",
  AUTH_MICROSOFT_ENTRA_ID_ID: "web-client",
  AUTH_MICROSOFT_ENTRA_ID_SECRET: "secret",
  AUTH_MICROSOFT_ENTRA_ID_ISSUER: `https://login.microsoftonline.com/${TENANT}/v2.0`,
  BACKEND_API_SCOPE: "api://freelance-hub/access_as_user",
};
const DEV_ENV = { BACKEND_IDENTITY: "spring", AUTH_DEV_LOGIN: "true", APP_URL: "http://localhost:3000" };

async function load(env: Record<string, string>): Promise<Config> {
  vi.resetModules();
  for (const [k, v] of Object.entries(env)) vi.stubEnv(k, v);
  await import("@/auth");
  return h.config as Config;
}

const entraAccount = () => ({
  provider: "microsoft-entra-id",
  type: "oidc",
  providerAccountId: "sub",
  access_token: "access-token",
  id_token: "id-token",
  refresh_token: "refresh-token",
  expires_at: 2_000_000_000,
});
const profile = { oid: "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0", tid: TENANT, email: "Camille.Rey@example.com" };

describe("ADR-0030 : connexion Entra par Spring", () => {
  let config: Config;
  let error: ReturnType<typeof vi.spyOn>;
  beforeEach(async () => {
    vi.unstubAllEnvs();
    for (const f of [h.backend, h.securityEvent, h.sendMail, h.bearerForSession, h.db.user.findUnique, h.db.user.updateMany])
      f.mockReset();
    error = vi.spyOn(console, "error").mockImplementation(() => {});
    config = await load(ENTRA_ENV);
  });
  afterEach(() => {
    error.mockRestore();
    vi.unstubAllEnvs();
  });

  it("un seul appel à Spring par connexion : jwt reprend le résultat de signIn (un seul LOGIN, journalisé par Spring)", async () => {
    h.backend.mockResolvedValueOnce({ data: { id: "u1", sessionVersion: 4, notice: null } });
    const account = entraAccount();
    const user = { id: "random", email: "camille.rey@example.com" };
    expect(await config.callbacks.signIn({ user, account, profile })).toBe(true);
    const token = await config.callbacks.jwt({ token: {}, user, account, profile });
    expect(h.backend).toHaveBeenCalledTimes(1);
    expect(h.backend).toHaveBeenCalledWith("/api/identity/sign-in/entra", {
      method: "POST",
      bearer: "access-token",
      json: { idToken: "id-token" },
    });
    expect(token).toMatchObject({ uid: "u1", sv: 4, api: { at: "access-token", rt: "refresh-token" } });
    expect(typeof token.at).toBe("number");
    expect(h.securityEvent).not.toHaveBeenCalled();
    expect(h.db.user.findUnique).not.toHaveBeenCalled();
  });

  it("première liaison : Next.js prévient le titulaire tant que notification n'est pas sur Spring", async () => {
    h.backend.mockResolvedValue({
      data: { id: "u1", sessionVersion: 0, notice: { to: "camille.rey@example.com", name: "Camille Rey" } },
    });
    await config.callbacks.signIn({ user: {}, account: entraAccount(), profile });
    expect(h.sendMail).toHaveBeenCalledWith({ to: "camille.rey@example.com", subject: "liaison", text: "Camille Rey" });

    vi.stubEnv("BACKEND_NOTIFICATION", "spring");
    h.sendMail.mockClear();
    await config.callbacks.signIn({ user: {}, account: entraAccount(), profile });
    expect(h.sendMail).not.toHaveBeenCalled();
  });

  it("refus journalisé par Spring (403 sign-in-denied) : pas de second LOGIN_DENIED", async () => {
    h.backend.mockRejectedValueOnce(new h.BackendError(403, "/problems/sign-in-denied"));
    expect(await config.callbacks.signIn({ user: {}, account: entraAccount(), profile })).toBe(false);
    expect(h.securityEvent).not.toHaveBeenCalled();
  });

  it.each([
    ["jeton refusé par Spring (401)", () => new h.BackendError(401, "/problems/unauthenticated")],
    ["limite de connexion (429)", () => new h.BackendError(429, "/problems/rate-limited")],
    ["403 d'une autre nature", () => new h.BackendError(403, "/problems/forbidden")],
    ["Spring injoignable", () => new TypeError("fetch failed")],
  ])("%s : refus journalisé par Next.js, e-mail masqué", async (_, failure) => {
    h.backend.mockRejectedValueOnce(failure());
    expect(await config.callbacks.signIn({ user: {}, account: entraAccount(), profile })).toBe(false);
    expect(h.securityEvent).toHaveBeenCalledTimes(1);
    expect(h.securityEvent).toHaveBeenCalledWith("LOGIN_DENIED", { provider: "microsoft-entra-id", email: "C***@example.com" });
  });

  it("jeton d'accès ou d'identité absent : refus sans appel à Spring", async () => {
    for (const missing of ["access_token", "id_token"]) {
      const account: Record<string, unknown> = entraAccount();
      delete account[missing];
      expect(await config.callbacks.signIn({ user: {}, account, profile })).toBe(false);
    }
    expect(h.backend).not.toHaveBeenCalled();
    expect(h.securityEvent).toHaveBeenCalledTimes(2);
  });

  it("jwt sans résultat de connexion (objet account différent) : pas de session (fail closed)", async () => {
    const token = await config.callbacks.jwt({ token: { uid: "stale" }, user: {}, account: entraAccount(), profile });
    expect(token.uid).toBeUndefined();
    expect(h.backend).not.toHaveBeenCalled();
  });
});

describe("ADR-0030 : déconnexion par Spring", () => {
  let config: Config;
  let error: ReturnType<typeof vi.spyOn>;
  const session = { uid: "u1", sv: 2, at: Math.floor(Date.now() / 1000) - 600, api: { at: "old", exp: 1, rt: "refresh" } };
  beforeEach(async () => {
    vi.unstubAllEnvs();
    for (const f of [h.backend, h.securityEvent, h.bearerForSession, h.db.user.updateMany]) f.mockReset();
    (await import("@/lib/auth/revocation")).forgetFailedRevocations();
    error = vi.spyOn(console, "error").mockImplementation(() => {});
    config = await load(ENTRA_ENV);
  });
  afterEach(() => {
    error.mockRestore();
    vi.unstubAllEnvs();
  });

  it("jeton de l'utilisateur (renouvelé au besoin) : POST /api/identity/logout, rien d'autre", async () => {
    h.bearerForSession.mockResolvedValueOnce("fresh-user-token");
    h.backend.mockResolvedValueOnce({ data: undefined });
    await config.events.signOut({ token: session });
    expect(h.bearerForSession).toHaveBeenCalledWith(session);
    expect(h.backend).toHaveBeenCalledTimes(1);
    expect(h.backend).toHaveBeenCalledWith("/api/identity/logout", { method: "POST", bearer: "fresh-user-token" });
    expect(h.securityEvent).not.toHaveBeenCalled();
    expect(h.db.user.updateMany).not.toHaveBeenCalled();
  });

  it("jeton inutilisable : canal service, révocation de toutes les sessions", async () => {
    h.bearerForSession.mockRejectedValueOnce(new Error("Jeton d'accès expiré"));
    h.backend.mockResolvedValueOnce({ data: undefined });
    await config.events.signOut({ token: session });
    expect(h.backend).toHaveBeenCalledWith("/api/internal/identity/users/u1/revoke-sessions", { method: "POST", service: true });
    expect(h.securityEvent).not.toHaveBeenCalled();
  });

  it("Spring injoignable : erreur journalisée sans secret, session refusée localement, jamais d'exception", async () => {
    h.bearerForSession.mockResolvedValueOnce("fresh-user-token");
    h.backend.mockRejectedValue(new TypeError("fetch failed"));
    await expect(config.events.signOut({ token: session })).resolves.toBeUndefined();
    expect(h.backend).toHaveBeenCalledTimes(2);
    expect(h.securityEvent).toHaveBeenCalledWith("LOGOUT_REVOCATION_FAILED", { actorId: "u1" });
    expect(JSON.stringify(error.mock.calls)).not.toMatch(/fresh-user-token|refresh|old/);
    const { revokedLocally } = await import("@/lib/auth/revocation");
    expect(revokedLocally("u1", 2, session.at)).toBe(true);
    expect(h.db.user.updateMany).not.toHaveBeenCalled();
  });

  it("compte supprimé (404 du canal service) : rien à révoquer", async () => {
    h.bearerForSession.mockRejectedValueOnce(new Error("x"));
    h.backend.mockRejectedValueOnce(new h.BackendError(404, "/problems/not-found"));
    await config.events.signOut({ token: session });
    expect(h.securityEvent).not.toHaveBeenCalled();
  });

  it("module identity local : révocation et LOGOUT par Prisma, comme avant", async () => {
    vi.stubEnv("BACKEND_IDENTITY", "local");
    await config.events.signOut({ token: session });
    expect(h.db.user.updateMany).toHaveBeenCalledWith({ where: { id: "u1" }, data: { sessionVersion: { increment: 1 } } });
    expect(h.securityEvent).toHaveBeenCalledWith("LOGOUT", { actorId: "u1" });
    expect(h.backend).not.toHaveBeenCalled();
  });
});

describe("ADR-0030 : connexion de démo par Spring", () => {
  let config: Config;
  let authorize: (raw: unknown) => Promise<unknown>;
  beforeEach(async () => {
    vi.unstubAllEnvs();
    for (const f of [h.backend, h.securityEvent, h.db.user.findUnique, h.db.user.findUniqueOrThrow]) f.mockReset();
    config = await load(DEV_ENV);
    authorize = config.providers.find((p) => p.id === "dev")!.authorize!;
  });
  afterEach(() => vi.unstubAllEnvs());

  it("compte par Spring (jeton de service), puis jwt sans nouvel appel ni LOGIN côté Next.js", async () => {
    h.backend.mockResolvedValueOnce({ data: { id: "u9", name: "Camille Rey", email: "camille@example.com", sessionVersion: 7 } });
    const user = (await authorize({ email: "Camille@Example.com" })) as Record<string, unknown>;
    expect(user).toEqual({ id: "u9", email: "camille@example.com", name: "Camille Rey" });
    expect(h.backend).toHaveBeenCalledWith("/api/identity/sign-in/dev", {
      method: "POST",
      service: true,
      json: { email: "Camille@Example.com" },
    });
    const account = { provider: "dev", type: "credentials", providerAccountId: "u9" };
    expect(await config.callbacks.signIn({ user, account })).toBe(true);
    const token = await config.callbacks.jwt({ token: {}, user, account });
    expect(token).toMatchObject({ uid: "u9", sv: 7 });
    expect(h.backend).toHaveBeenCalledTimes(1);
    expect(h.securityEvent).not.toHaveBeenCalled();
    expect(h.db.user.findUnique).not.toHaveBeenCalled();
    expect(h.db.user.findUniqueOrThrow).not.toHaveBeenCalled();
  });

  it("refus de Spring ou entrée invalide : pas de compte, pas d'appel pour un e-mail mal formé", async () => {
    h.backend.mockRejectedValueOnce(new h.BackendError(401, "/problems/unauthenticated"));
    expect(await authorize({ email: "inconnu@example.com" })).toBeNull();
    expect(await authorize({ email: "pas un e-mail" })).toBeNull();
    expect(h.backend).toHaveBeenCalledTimes(1);
  });
});
