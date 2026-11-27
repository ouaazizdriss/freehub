import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

// Client PostgreSQL simulé : rôle courant renvoyé par la requête de contrôle de verifyDatabaseRole.
type Role = { rolsuper: boolean; owned: number; super_member?: boolean; owner_member?: boolean; retention_member?: boolean };
let dbRole: Role | Error = { rolsuper: false, owned: 0 };
vi.mock("pg", () => ({
  default: {
    Client: class {
      async connect() {
        if (dbRole instanceof Error) throw dbRole;
      }
      async query() {
        return { rows: [dbRole] };
      }
      async end() {}
    },
  },
}));

const { register } = await import("../instrumentation");

const VALID = {
  NEXT_RUNTIME: "nodejs",
  NODE_ENV: "production",
  AUTH_SECRET: "a".repeat(40),
  AUTH_CODE_SECRET: "b".repeat(40),
  APP_URL: "https://hub.example.com",
  SMTP_URL: "smtps://mailer.example.com:465",
  CRON_SECRET: "c".repeat(40),
  AUTH_MICROSOFT_ENTRA_ID_ID: "client-id",
  AUTH_MICROSOFT_ENTRA_ID_SECRET: "client-secret",
  DATABASE_URL: "postgresql://app@db.internal.example.com:5432/hub?sslmode=verify-full",
};

describe("SEC-11 : TLS imposé vers une base distante en production", () => {
  beforeEach(() => {
    for (const [k, v] of Object.entries(VALID)) vi.stubEnv(k, v);
  });
  afterEach(() => vi.unstubAllEnvs());

  it("configuration complète avec sslmode=verify-full : démarrage autorisé", () => {
    expect(() => register()).not.toThrow();
  });

  it.each(["require", "verify-ca", "verify-full"])("sslmode=%s accepté", (mode) => {
    vi.stubEnv("DATABASE_URL", `postgresql://app@db.example.com/hub?sslmode=${mode}`);
    expect(() => register()).not.toThrow();
  });

  it.each([
    "postgresql://app@db.example.com:5432/hub",
    "postgresql://app@db.example.com:5432/hub?sslmode=disable",
    "postgresql://app@db.example.com:5432/hub?sslmode=prefer",
    "postgresql://app@10.0.0.12/hub?schema=public",
  ])("base distante sans TLS obligatoire refusée : %s", (url) => {
    vi.stubEnv("DATABASE_URL", url);
    expect(() => register()).toThrow(/DATABASE_URL/);
  });

  it.each(["postgresql://app@localhost:5432/hub", "postgresql://app@127.0.0.1/hub", "postgresql://app@[::1]/hub"])(
    "base locale sans TLS acceptée : %s",
    (url) => {
      vi.stubEnv("DATABASE_URL", url);
      expect(() => register()).not.toThrow();
    },
  );

  it("réseau privé de confiance explicitement déclaré (DATABASE_ALLOW_PLAINTEXT=true)", () => {
    vi.stubEnv("DATABASE_URL", "postgresql://app@db:5432/hub");
    vi.stubEnv("DATABASE_ALLOW_PLAINTEXT", "true");
    expect(() => register()).not.toThrow();
  });
});

describe("SEC-02 : rôle de connexion sans privilège en production", () => {
  beforeEach(() => {
    for (const [k, v] of Object.entries(VALID)) vi.stubEnv(k, v);
    vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    vi.unstubAllEnvs();
    dbRole = { rolsuper: false, owned: 0 };
  });

  it("rôle applicatif (fh_app) : démarrage autorisé", async () => {
    dbRole = { rolsuper: false, owned: 0 };
    await expect(register()).resolves.toBeUndefined();
  });

  it("superutilisateur : démarrage refusé", async () => {
    dbRole = { rolsuper: true, owned: 0 };
    await expect(register()).rejects.toThrow(/superutilisateur ou propriétaire/);
  });

  it("propriétaire des tables : démarrage refusé", async () => {
    dbRole = { rolsuper: false, owned: 12 };
    await expect(register()).rejects.toThrow(/superutilisateur ou propriétaire/);
  });

  it.each([
    ["membre d'un rôle superutilisateur", { super_member: true }],
    ["membre du propriétaire des tables (SET ROLE possible)", { owner_member: true }],
    ["membre de fh_retention (échappatoire des verrous)", { retention_member: true }],
  ])("privilège hérité refusé : %s", async (_label, flags) => {
    dbRole = { rolsuper: false, owned: 0, ...flags };
    await expect(register()).rejects.toThrow(/superutilisateur ou propriétaire/);
  });

  it("base injoignable : avertissement, pas de blocage", async () => {
    dbRole = new Error("ECONNREFUSED");
    await expect(register()).resolves.toBeUndefined();
    expect(console.warn).toHaveBeenCalled();
  });
});

describe("ADR-0030 : module identity sur Spring, portée de l'API obligatoire", () => {
  beforeEach(() => {
    for (const [k, v] of Object.entries(VALID)) vi.stubEnv(k, v);
  });
  afterEach(() => vi.unstubAllEnvs());

  it("BACKEND_IDENTITY=spring sans portée lisible : démarrage refusé", () => {
    vi.stubEnv("BACKEND_IDENTITY", "spring");
    for (const scope of ["", "access_as_user", "api://freelance-hub"]) {
      vi.stubEnv("BACKEND_API_SCOPE", scope);
      expect(() => register()).toThrow(/BACKEND_API_SCOPE/);
    }
  });

  it("BACKEND_IDENTITY=spring avec la portée : démarrage autorisé ; module local : portée facultative", () => {
    vi.stubEnv("BACKEND_IDENTITY", "spring");
    vi.stubEnv("BACKEND_API_SCOPE", "api://freelance-hub/access_as_user");
    expect(() => register()).not.toThrow();
    vi.stubEnv("BACKEND_IDENTITY", "");
    vi.stubEnv("BACKEND_API_SCOPE", "");
    expect(() => register()).not.toThrow();
  });
});
