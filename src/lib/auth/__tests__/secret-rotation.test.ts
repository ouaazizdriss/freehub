import { decode, encode } from "next-auth/jwt";
import { afterEach, describe, expect, it, vi } from "vitest";
import { computeAuthCode, sha256 } from "@/lib/documents/auth-code";

const OLD = "ancien-secret-de-session-au-moins-32-caracteres";
const NEW = "nouveau-secret-de-session-au-moins-32-caracteres";
const SALT = "authjs.session-token";

afterEach(() => vi.unstubAllEnvs());

describe("SEC-19 : rotation douce de AUTH_SECRET", () => {
  it("un jeton signé avec l'ancien secret reste lisible pendant la rotation ; les nouveaux utilisent le nouveau", async () => {
    vi.stubEnv("AUTH_SECRET", NEW);
    vi.stubEnv("AUTH_SECRET_PREVIOUS", OLD);
    const { sessionSecrets } = await import("../secrets");
    const secrets = sessionSecrets()!;
    expect(secrets[0]).toBe(NEW);

    const legacy = await encode({ token: { uid: "u1" }, secret: OLD, salt: SALT });
    expect(await decode({ token: legacy, secret: secrets, salt: SALT })).toMatchObject({ uid: "u1" });

    const fresh = await encode({ token: { uid: "u1" }, secret: secrets, salt: SALT });
    await expect(decode({ token: fresh, secret: OLD, salt: SALT })).rejects.toThrow();
  });

  it("ancien secret trop court ou identique : ignoré", async () => {
    vi.stubEnv("AUTH_SECRET", NEW);
    vi.stubEnv("AUTH_SECRET_PREVIOUS", `court,${NEW}`);
    const { sessionSecrets } = await import("../secrets");
    expect(sessionSecrets()).toEqual([NEW]);
  });
});

describe("SEC-19 : rotation de AUTH_CODE_SECRET", () => {
  const input = {
    id: "ts_1",
    status: "VALIDATED",
    contentHash: sha256("contenu"),
    poNumber: "PO-2026-0417",
    year: 2026,
    month1: 9,
  };
  const OLD_CODE_SECRET = "ancien-secret-des-codes-au-moins-32-caracteres";
  const NEW_CODE_SECRET = "nouveau-secret-des-codes-au-moins-32-caracteres";

  it("un PDF émis avec l'ancien secret reste vérifiable ; un code forgé est refusé", async () => {
    vi.stubEnv("AUTH_CODE_SECRET", NEW_CODE_SECRET);
    vi.stubEnv("AUTH_CODE_SECRET_PREVIOUS", OLD_CODE_SECRET);
    const { authCodeSecrets, isAuthCodeValid } = await import("@/lib/documents/auth-code");
    expect(authCodeSecrets()[0]).toBe(NEW_CODE_SECRET);
    expect(isAuthCodeValid(input, computeAuthCode(input, OLD_CODE_SECRET))).toBe(true);
    expect(isAuthCodeValid(input, computeAuthCode(input, NEW_CODE_SECRET))).toBe(true);
    expect(isAuthCodeValid(input, computeAuthCode(input, "secret-inconnu-de-l-application-32-caracteres"))).toBe(false);
    expect(isAuthCodeValid({ ...input, contentHash: sha256("modifié") }, computeAuthCode(input, OLD_CODE_SECRET))).toBe(false);
  });
});
