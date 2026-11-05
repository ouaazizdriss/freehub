import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { register } from "../instrumentation";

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
