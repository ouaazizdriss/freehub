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
  it("Cross-Origin-Opener-Policy conservé", async () => {
    expect(await headerValue("Cross-Origin-Opener-Policy")).toBe("same-origin");
  });
});
