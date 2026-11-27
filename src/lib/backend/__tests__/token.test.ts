import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/**
 * Jeton d'accès Entra renouvelé par Next.js : le cache est propre à chaque session. Une nouvelle connexion (nouveau jeton
 * de rafraîchissement) ne reprend jamais un jeton renouvelé pour une session antérieure, que Spring refuserait après une
 * déconnexion (E8-SEC-02 : jeton émis avant la révocation).
 */
const h = vi.hoisted(() => ({ session: null as Record<string, unknown> | null }));
vi.mock("next/headers", () => ({ headers: async () => new Headers() }));
vi.mock("next-auth/jwt", () => ({ getToken: async () => h.session }));

const { bearerFor } = await import("../token");
const { BackendAuthError } = await import("../auth-error");

const past = () => Math.floor(Date.now() / 1000) - 10;

describe("E8-SEC-02 : renouvellement du jeton d'accès par session", () => {
  let issued = 0;
  const fetchMock = vi.fn(async () => Response.json({ access_token: `renouvele-${++issued}`, expires_in: 3600 }));

  beforeEach(() => {
    vi.stubEnv("AUTH_SECRET", "a".repeat(40));
    vi.stubEnv("BACKEND_DEV_TOKEN_SECRET", "");
    vi.stubEnv("AUTH_MICROSOFT_ENTRA_ID_ISSUER", "https://login.microsoftonline.com/11111111-2222-3333-4444-555555555555/v2.0");
    vi.stubGlobal("fetch", fetchMock);
  });
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
  });

  it("une nouvelle session du même utilisateur ne reprend pas le jeton renouvelé d'une session antérieure", async () => {
    h.session = { uid: "u1", sv: 0, api: { at: "jeton-A", exp: past(), rt: "rafraichissement-A" } };
    expect(await bearerFor({ id: "u1", sessionVersion: 0 })).toBe("renouvele-1");
    // Même session : jeton renouvelé repris du cache, sans nouvel appel à Entra.
    expect(await bearerFor({ id: "u1", sessionVersion: 0 })).toBe("renouvele-1");
    expect(fetchMock).toHaveBeenCalledTimes(1);
    // Déconnexion puis nouvelle connexion : autre jeton de rafraîchissement, donc nouveau renouvellement.
    h.session = { uid: "u1", sv: 1, api: { at: "jeton-B", exp: past(), rt: "rafraichissement-B" } };
    expect(await bearerFor({ id: "u1", sessionVersion: 1 })).toBe("renouvele-2");
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const body = new URLSearchParams(String((fetchMock.mock.calls[1] as unknown as [string, RequestInit])[1].body));
    expect(body.get("refresh_token")).toBe("rafraichissement-B");
  });

  it("jeton expiré sans jeton de rafraîchissement : BackendAuthError (session expirée pour la DAL)", async () => {
    h.session = { uid: "u2", sv: 0, api: { at: "jeton", exp: past() } };
    await expect(bearerFor({ id: "u2", sessionVersion: 0 })).rejects.toBeInstanceOf(BackendAuthError);
  });
});
