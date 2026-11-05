import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

let requestHeaders = new Headers();
vi.mock("next/headers", () => ({ headers: async () => requestHeaders }));
vi.mock("@/lib/db", () => ({ db: {} }));

const { clientIp } = await import("../rate-limit");

describe("SEC-01 : clientIp ne fait pas confiance aux entrées X-Forwarded-For fournies par le client", () => {
  beforeEach(() => vi.unstubAllEnvs());
  afterEach(() => vi.unstubAllEnvs());

  it("un proxy de confiance (défaut) : la dernière entrée, ajoutée par le proxy", async () => {
    requestHeaders = new Headers({ "x-forwarded-for": "6.6.6.6, 203.0.113.7" });
    expect(await clientIp()).toBe("203.0.113.7");
  });

  it("changer l'en-tête à chaque requête ne change pas l'adresse retenue", async () => {
    const seen = new Set<string>();
    for (const forged of ["1.1.1.1", "2.2.2.2", "3.3.3.3, 4.4.4.4"]) {
      requestHeaders = new Headers({ "x-forwarded-for": `${forged}, 203.0.113.7` });
      seen.add(await clientIp());
    }
    expect([...seen]).toEqual(["203.0.113.7"]);
  });

  it("deux proxys de confiance (CDN + reverse proxy)", async () => {
    vi.stubEnv("TRUSTED_PROXY_HOPS", "2");
    requestHeaders = new Headers({ "x-forwarded-for": "6.6.6.6, 198.51.100.4, 10.0.0.2" });
    expect(await clientIp()).toBe("198.51.100.4");
  });

  it("X-Real-IP fourni par le client est ignoré", async () => {
    requestHeaders = new Headers({ "x-real-ip": "6.6.6.6", "x-forwarded-for": "203.0.113.7" });
    expect(await clientIp()).toBe("203.0.113.7");
  });

  it("en-tête absent ou chaîne plus courte que le nombre de proxys : adresse inconnue", async () => {
    requestHeaders = new Headers();
    expect(await clientIp()).toBe("inconnue");
    vi.stubEnv("TRUSTED_PROXY_HOPS", "3");
    requestHeaders = new Headers({ "x-forwarded-for": "203.0.113.7" });
    expect(await clientIp()).toBe("inconnue");
  });
});
