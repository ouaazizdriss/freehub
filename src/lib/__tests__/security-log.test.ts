import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const create = vi.fn();
const backend = vi.fn();
vi.mock("@/lib/db", () => ({ db: { auditLog: { create } } }));
vi.mock("@/lib/backend/client", () => ({ backend }));

const { forwardableDetails, securityEvent } = await import("../security-log");

describe("securityEvent : journal de sécurité", () => {
  let warn: ReturnType<typeof vi.spyOn>;
  beforeEach(() => {
    create.mockReset();
    backend.mockReset();
    warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    vi.unstubAllEnvs();
    warn.mockRestore();
  });

  it("module identity local : ligne structurée et ligne d'audit par Prisma", async () => {
    await securityEvent("ACCESS_DENIED", { actorId: "u1", role: "FREELANCE", allowed: ["ADMIN"] });
    expect(JSON.parse(warn.mock.calls[0][0] as string)).toMatchObject({
      level: "security",
      action: "ACCESS_DENIED",
      actorId: "u1",
    });
    expect(create).toHaveBeenCalledWith({
      data: {
        actorId: "u1",
        entity: "Security",
        entityId: "u1",
        action: "ACCESS_DENIED",
        payload: { role: "FREELANCE", allowed: ["ADMIN"] },
      },
    });
    expect(backend).not.toHaveBeenCalled();
  });

  it("ADR-0030 : module identity sur Spring, même ligne structurée, ligne d'audit par le canal service", async () => {
    vi.stubEnv("BACKEND_IDENTITY", "spring");
    await securityEvent("CROSS_SITE_REQUEST_BLOCKED", { path: "/api/cra/x/pdf", site: "cross-site" });
    expect(JSON.parse(warn.mock.calls[0][0] as string)).toMatchObject({ action: "CROSS_SITE_REQUEST_BLOCKED", actorId: null });
    expect(backend).toHaveBeenCalledWith("/api/internal/security-events", {
      method: "POST",
      service: true,
      json: { action: "CROSS_SITE_REQUEST_BLOCKED", actorId: null, details: { path: "/api/cra/x/pdf", site: "cross-site" } },
    });
    expect(create).not.toHaveBeenCalled();
  });

  it("ADR-0030 : Spring injoignable ou refus, l'appelant n'échoue jamais ; aucun détail dans l'avertissement", async () => {
    vi.stubEnv("BACKEND_IDENTITY", "spring");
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
