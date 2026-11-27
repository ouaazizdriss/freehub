import { decode, encode } from "next-auth/jwt";
import { afterEach, describe, expect, it, vi } from "vitest";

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
