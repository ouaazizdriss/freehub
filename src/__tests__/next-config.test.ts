import { afterEach, describe, expect, it, vi } from "vitest";

async function loadConfig() {
  vi.resetModules();
  return (await import("../../next.config")).default;
}

async function headerValue(name: string) {
  const config = await loadConfig();
  const rules = await config.headers!();
  return rules.flatMap((r) => r.headers).find((h) => h.key.toLowerCase() === name.toLowerCase())?.value;
}

afterEach(() => vi.unstubAllEnvs());

describe("SEC-13 : isolation inter-origines", () => {
  it("Cross-Origin-Resource-Policy: same-origin sur toutes les réponses", async () => {
    expect(await headerValue("Cross-Origin-Resource-Policy")).toBe("same-origin");
  });
  it("Cross-Origin-Embedder-Policy: require-corp (isolation inter-origines complète)", async () => {
    expect(await headerValue("Cross-Origin-Embedder-Policy")).toBe("require-corp");
  });
  it("Cross-Origin-Opener-Policy conservé", async () => {
    expect(await headerValue("Cross-Origin-Opener-Policy")).toBe("same-origin");
  });
});

describe("SEC-17 : origines autorisées des Server Actions", () => {
  it("l'hôte public (APP_URL) est autorisé, même si le proxy réécrit Host", async () => {
    vi.stubEnv("APP_URL", "https://hub.example.com");
    const config = await loadConfig();
    expect(config.experimental?.serverActions?.allowedOrigins).toEqual(["hub.example.com"]);
  });
  it("aucun joker, aucune origine tierce ; liste vide sans APP_URL (même origine seulement)", async () => {
    vi.stubEnv("APP_URL", "");
    const config = await loadConfig();
    expect(config.experimental?.serverActions?.allowedOrigins ?? []).toEqual([]);
  });
});
