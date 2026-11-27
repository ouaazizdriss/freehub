import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { register } = await import("../instrumentation");
const { checkProductionConfig } = await import("@/lib/production-config");

const VALID = {
  NEXT_RUNTIME: "nodejs",
  NODE_ENV: "production",
  AUTH_SECRET: "a".repeat(40),
  APP_URL: "https://hub.example.com",
  AUTH_MICROSOFT_ENTRA_ID_ID: "client-id",
  AUTH_MICROSOFT_ENTRA_ID_SECRET: "client-secret",
  BACKEND_API_SCOPE: "api://freelance-hub/access_as_user",
  BACKEND_URL: "https://api.internal.example.com",
};

beforeEach(() => {
  for (const [k, v] of Object.entries(VALID)) vi.stubEnv(k, v);
});
afterEach(() => vi.unstubAllEnvs());

describe("Configuration de production", () => {
  it("configuration complète : démarrage autorisé, sans base de données ni secret de scellement", () => {
    vi.stubEnv("DATABASE_URL", "");
    vi.stubEnv("AUTH_CODE_SECRET", "");
    vi.stubEnv("SMTP_URL", "");
    vi.stubEnv("CRON_SECRET", "");
    expect(() => checkProductionConfig()).not.toThrow();
  });

  it("hors production ou hors runtime Node : aucun contrôle", async () => {
    const exit = vi.spyOn(process, "exit").mockImplementation((() => undefined) as never);
    vi.stubEnv("AUTH_SECRET", "");
    vi.stubEnv("NODE_ENV", "development");
    await expect(register()).resolves.toBeUndefined();
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("NEXT_RUNTIME", "edge");
    await expect(register()).resolves.toBeUndefined();
    expect(exit).not.toHaveBeenCalled();
    exit.mockRestore();
  });

  it.each([
    ["AUTH_SECRET", "court", /AUTH_SECRET/],
    ["APP_URL", "http://hub.example.com", /APP_URL/],
    ["AUTH_MICROSOFT_ENTRA_ID_SECRET", "", /SSO Entra ID/],
  ])("%s invalide : démarrage refusé", (name, value, message) => {
    vi.stubEnv(name, value);
    expect(() => checkProductionConfig()).toThrow(message);
  });
});

describe("E8-SEC-13 : configuration refusée, le processus s'arrête au lieu de répondre 500", () => {
  it("register() journalise les problèmes (sans valeurs) et arrête le processus (code 1)", async () => {
    const exit = vi.spyOn(process, "exit").mockImplementation((() => undefined) as never);
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    vi.stubEnv("AUTH_SECRET", "secret-trop-court");
    vi.stubEnv("BACKEND_URL", "http://backend.internal:8080");
    await expect(register()).resolves.toBeUndefined();
    expect(exit).toHaveBeenCalledWith(1);
    const logged = String(error.mock.calls[0]?.[0]);
    expect(logged).toMatch(/Configuration de production invalide/);
    expect(logged).toMatch(/AUTH_SECRET/);
    expect(logged).toMatch(/BACKEND_URL/);
    expect(logged).not.toContain("secret-trop-court");
    expect(logged).not.toContain("backend.internal");
    exit.mockRestore();
    error.mockRestore();
  });

  it("configuration valide : le serveur démarre", async () => {
    const exit = vi.spyOn(process, "exit").mockImplementation((() => undefined) as never);
    await register();
    expect(exit).not.toHaveBeenCalled();
    exit.mockRestore();
  });
});

describe("ADR-0030 : portée de l'API obligatoire", () => {
  it("portée absente ou illisible : démarrage refusé", () => {
    for (const scope of ["", "access_as_user", "api://freelance-hub"]) {
      vi.stubEnv("BACKEND_API_SCOPE", scope);
      expect(() => checkProductionConfig()).toThrow(/BACKEND_API_SCOPE/);
    }
  });
});

describe("SEC-11 : jetons transmis au backend Spring uniquement sur une liaison chiffrée", () => {
  it.each([
    "https://api.example.com",
    "https://10.0.0.12:8443/",
    "http://localhost:8080",
    "http://127.0.0.1:8080",
    "http://[::1]:8080",
  ])("HTTPS ou hôte local accepté : %s", (url) => {
    vi.stubEnv("BACKEND_URL", url);
    expect(() => checkProductionConfig()).not.toThrow();
  });

  it.each(["http://api.example.com", "http://10.0.0.12:8080", "http://backend:8080"])(
    "hôte distant en clair refusé : %s",
    (url) => {
      vi.stubEnv("BACKEND_URL", url);
      expect(() => checkProductionConfig()).toThrow(/BACKEND_URL/);
    },
  );

  it.each(["", "backend:8080", "ftp://api.example.com"])("URL absente ou illisible refusée : %j", (url) => {
    vi.stubEnv("BACKEND_URL", url);
    expect(() => checkProductionConfig()).toThrow(/BACKEND_URL/);
  });

  it("réseau privé de confiance explicitement déclaré (BACKEND_ALLOW_PLAINTEXT=true)", () => {
    vi.stubEnv("BACKEND_URL", "http://backend:8080");
    vi.stubEnv("BACKEND_ALLOW_PLAINTEXT", "true");
    expect(() => checkProductionConfig()).not.toThrow();
  });
});
