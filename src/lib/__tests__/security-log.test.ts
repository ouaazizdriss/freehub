import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const backend = vi.fn();
vi.mock("@/lib/backend/client", () => ({ backend }));

const { forwardableDetails, securityEvent } = await import("../security-log");

describe("securityEvent : journal de sécurité", () => {
  let warn: ReturnType<typeof vi.spyOn>;
  beforeEach(() => {
    backend.mockReset();
    warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    warn.mockRestore();
  });

  it("ADR-0030 : ligne structurée, puis ligne d'audit écrite par Spring (canal service)", async () => {
    await securityEvent("ACCESS_DENIED", { actorId: "u1", role: "FREELANCE", allowed: ["ADMIN"] });
    expect(JSON.parse(warn.mock.calls[0][0] as string)).toMatchObject({
      level: "security",
      action: "ACCESS_DENIED",
      actorId: "u1",
    });
    expect(backend).toHaveBeenCalledWith("/api/internal/security-events", {
      method: "POST",
      service: true,
      json: { action: "ACCESS_DENIED", actorId: "u1", details: { role: "FREELANCE", allowed: ["ADMIN"] } },
    });
  });

  it("ADR-0030 : événement anonyme (requête intersite)", async () => {
    await securityEvent("CROSS_SITE_REQUEST_BLOCKED", { path: "/api/cra/x/pdf", site: "cross-site" });
    expect(JSON.parse(warn.mock.calls[0][0] as string)).toMatchObject({ action: "CROSS_SITE_REQUEST_BLOCKED", actorId: null });
    expect(backend).toHaveBeenCalledWith("/api/internal/security-events", {
      method: "POST",
      service: true,
      json: { action: "CROSS_SITE_REQUEST_BLOCKED", actorId: null, details: { path: "/api/cra/x/pdf", site: "cross-site" } },
    });
  });

  it("ADR-0030 : Spring injoignable ou refus, l'appelant n'échoue jamais ; aucun détail dans l'avertissement", async () => {
    backend.mockRejectedValueOnce(new Error("ECONNREFUSED"));
    await expect(securityEvent("LOGIN_DENIED", { provider: "dev", email: "c***@x.fr" })).resolves.toBeUndefined();
    const notice = JSON.parse(warn.mock.calls[1][0] as string);
    expect(notice).toEqual({ level: "security", action: "SECURITY_EVENT_NOT_RECORDED", event: "LOGIN_DENIED" });
  });

  it("ADR-0030 : chaînes et listes tronquées aux limites du canal service", () => {
    const long = "/".concat("a".repeat(400));
    const out = forwardableDetails({
      path: long,
      allowed: Array.from({ length: 12 }, (_, i) => `R${i}`.padEnd(80, "x")),
      site: null,
      ok: true,
    });
    expect((out.path as string).length).toBe(256);
    expect(out.allowed as string[]).toHaveLength(10);
    expect((out.allowed as string[]).every((r) => r.length === 64)).toBe(true);
    expect(out).toMatchObject({ site: null, ok: true });
  });
});
