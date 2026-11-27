import { jwtVerify } from "jose";
import { describe, expect, it, vi } from "vitest";

vi.mock("next/headers", () => ({ headers: async () => new Headers() }));
vi.mock("next-auth/jwt", () => ({ getToken: async () => null }));

const { serviceTokenSource, SERVICE_SUBJECT } = await import("../service");
const { serviceScope } = await import("../scope");
const { DEV_AUDIENCE, DEV_ISSUER } = await import("../token");

const SECRET = "dev-secret-0123456789-abcdefghijklmnop";
const TENANT = "11111111-2222-3333-4444-555555555555";
const ENTRA = {
  NODE_ENV: "production",
  AUTH_MICROSOFT_ENTRA_ID_ISSUER: `https://login.microsoftonline.com/${TENANT}/v2.0`,
  AUTH_MICROSOFT_ENTRA_ID_ID: "web-client-id",
  AUTH_MICROSOFT_ENTRA_ID_SECRET: "web-client-secret-value",
  BACKEND_API_SCOPE: "api://freelance-hub/access_as_user",
};

/** Point de jeton Entra simulé : compte les appels, renvoie un jeton numéroté. */
function entra(lifetime = 3600, ok = true) {
  const calls: { url: string; body: URLSearchParams }[] = [];
  const fetchImpl = vi.fn(async (url: string | URL | Request, init?: RequestInit) => {
    calls.push({ url: String(url), body: new URLSearchParams(String(init?.body)) });
    await new Promise((r) => setTimeout(r, 5));
    return ok
      ? Response.json({ token_type: "Bearer", expires_in: lifetime, access_token: `app-token-${calls.length}` })
      : Response.json({ error: "invalid_client", error_description: "AADSTS7000215" }, { status: 401 });
  }) as unknown as typeof fetch;
  return { calls, fetchImpl };
}

describe("ADR-0030 : portée du jeton de service", () => {
  it("dérivée de BACKEND_API_SCOPE : URI de l'API + /.default", () => {
    expect(serviceScope("api://freelance-hub/access_as_user")).toBe("api://freelance-hub/.default");
    expect(serviceScope(" api://1111-2222/FreelanceHub.Access ")).toBe("api://1111-2222/.default");
    expect(serviceScope("https://contoso.onmicrosoft.com/fh-api/user_impersonation")).toBe(
      "https://contoso.onmicrosoft.com/fh-api/.default",
    );
  });

  it("absente ou illisible : null (démarrage refusé, aucun appel à Entra)", () => {
    for (const bad of [undefined, "", "access_as_user", "api://freelance-hub", "api://freelance-hub/", "api://a/b c", "a b/c"])
      expect(serviceScope(bad)).toBeNull();
  });
});

describe("ADR-0030 : jeton de service de développement", () => {
  it("HS256 de 60 s, sujet et claim de service, même émetteur et audience que les jetons d'utilisateur", async () => {
    const source = serviceTokenSource({ env: { NODE_ENV: "development", BACKEND_DEV_TOKEN_SECRET: SECRET } });
    const token = await source();
    const { payload, protectedHeader } = await jwtVerify(token, new TextEncoder().encode(SECRET), {
      issuer: DEV_ISSUER,
      audience: DEV_AUDIENCE,
    });
    expect(protectedHeader.alg).toBe("HS256");
    expect(payload).toMatchObject({ sub: SERVICE_SUBJECT, svc: true });
    expect(payload.sv).toBeUndefined();
    expect(payload.exp! - payload.iat!).toBe(60);
  });

  it("jamais en production, même avec le secret : client credentials Entra", async () => {
    const { calls, fetchImpl } = entra();
    const source = serviceTokenSource({ env: { ...ENTRA, BACKEND_DEV_TOKEN_SECRET: SECRET }, fetch: fetchImpl });
    expect(await source()).toBe("app-token-1");
    expect(calls).toHaveLength(1);
  });
});

describe("ADR-0030 : jeton de service Entra (production)", () => {
  it("client credentials de l'application web, portée .default de l'API, point de jeton du tenant", async () => {
    const { calls, fetchImpl } = entra();
    const token = await serviceTokenSource({ env: ENTRA, fetch: fetchImpl })();
    expect(token).toBe("app-token-1");
    expect(calls[0].url).toBe(`https://login.microsoftonline.com/${TENANT}/oauth2/v2.0/token`);
    expect(Object.fromEntries(calls[0].body)).toEqual({
      grant_type: "client_credentials",
      client_id: "web-client-id",
      client_secret: "web-client-secret-value",
      scope: "api://freelance-hub/.default",
    });
  });

  it("gardé en mémoire jusqu'à 60 s avant l'expiration, puis renouvelé", async () => {
    let now = 1_000_000;
    const { calls, fetchImpl } = entra(600);
    const source = serviceTokenSource({ env: ENTRA, fetch: fetchImpl, now: () => now });
    expect(await source()).toBe("app-token-1");
    now += 539;
    expect(await source()).toBe("app-token-1");
    now += 1;
    expect(await source()).toBe("app-token-2");
    expect(calls).toHaveLength(2);
  });

  it("demandes simultanées : un seul appel à Entra", async () => {
    const { calls, fetchImpl } = entra();
    const source = serviceTokenSource({ env: ENTRA, fetch: fetchImpl });
    const tokens = await Promise.all([source(), source(), source()]);
    expect(new Set(tokens)).toEqual(new Set(["app-token-1"]));
    expect(calls).toHaveLength(1);
  });

  it("refus d'Entra ou configuration incomplète : erreur sans secret ni réponse d'Entra, rien en cache", async () => {
    const refused = entra(3600, false);
    const source = serviceTokenSource({ env: ENTRA, fetch: refused.fetchImpl });
    const error = (await source().then(
      () => null,
      (e: unknown) => e,
    )) as Error;
    expect(error).toBeInstanceOf(Error);
    expect(error.message).not.toMatch(/web-client-secret-value|AADSTS|invalid_client/);
    await expect(source()).rejects.toThrow();
    expect(refused.calls).toHaveLength(2);

    for (const missing of [
      "AUTH_MICROSOFT_ENTRA_ID_ISSUER",
      "AUTH_MICROSOFT_ENTRA_ID_ID",
      "AUTH_MICROSOFT_ENTRA_ID_SECRET",
      "BACKEND_API_SCOPE",
    ]) {
      const { calls, fetchImpl } = entra();
      await expect(serviceTokenSource({ env: { ...ENTRA, [missing]: "" }, fetch: fetchImpl })()).rejects.toThrow(/non configuré/);
      expect(calls).toHaveLength(0);
    }
    const common = entra();
    await expect(
      serviceTokenSource({
        env: { ...ENTRA, AUTH_MICROSOFT_ENTRA_ID_ISSUER: "https://login.microsoftonline.com/common/v2.0" },
        fetch: common.fetchImpl,
      })(),
    ).rejects.toThrow();
    expect(common.calls).toHaveLength(0);
  });

  it("réponse illisible : refusée", async () => {
    const fetchImpl = vi.fn(async () => Response.json({ expires_in: "soon" })) as unknown as typeof fetch;
    await expect(serviceTokenSource({ env: ENTRA, fetch: fetchImpl })()).rejects.toThrow(/illisible/);
    const noToken = vi.fn(async () => Response.json({ access_token: "", expires_in: 3600 })) as unknown as typeof fetch;
    await expect(serviceTokenSource({ env: ENTRA, fetch: noToken })()).rejects.toThrow(/illisible/);
  });
});
