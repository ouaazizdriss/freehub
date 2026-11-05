import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";

async function load(env: string) {
  vi.resetModules();
  vi.stubEnv("NODE_ENV", env);
  return { cookies: await import("../cookies"), proxy: (await import("@/proxy")).proxy };
}

function request(cookie?: string) {
  return new NextRequest("https://hub.example.com/cra", cookie ? { headers: { cookie } } : undefined);
}

describe("SEC-10 : cookie de session préfixé __Host- en production", () => {
  afterEach(() => vi.unstubAllEnvs());

  it("production : __Host-, Secure, Path=/, sans Domain", async () => {
    const { cookies } = await load("production");
    expect(cookies.sessionCookieConfig.name).toBe("__Host-authjs.session-token");
    expect(cookies.sessionCookieConfig.options).toMatchObject({ secure: true, path: "/", httpOnly: true });
    expect(cookies.sessionCookieConfig.options).not.toHaveProperty("domain");
  });

  it("production : le proxy reconnaît le cookie __Host- (entier ou découpé)", async () => {
    const { proxy } = await load("production");
    expect(proxy(request("__Host-authjs.session-token=x")).headers.get("location")).toBeNull();
    expect(proxy(request("__Host-authjs.session-token.0=x")).headers.get("location")).toBeNull();
  });

  it("production : un cookie __Secure- (posable depuis un sous-domaine) ne suffit plus", async () => {
    const { proxy } = await load("production");
    expect(proxy(request("__Secure-authjs.session-token=x")).headers.get("location")).toMatch(/\/login$/);
    expect(proxy(request()).headers.get("location")).toMatch(/\/login$/);
  });

  it("développement (HTTP) : nom par défaut d'Auth.js, sans Secure", async () => {
    const { cookies, proxy } = await load("development");
    expect(cookies.sessionCookieConfig).toMatchObject({ name: "authjs.session-token", options: { secure: false } });
    expect(proxy(request("authjs.session-token=x")).headers.get("location")).toBeNull();
  });
});
