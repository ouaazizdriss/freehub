import { describe, expect, it } from "vitest";
import { tenantFromIssuer } from "../entra";

const T = "3f1c2b6a-9d4e-4c1b-8a2f-0e5d6c7b8a90";

describe("tenantFromIssuer", () => {
  it("accepte l'émetteur d'un tenant précis", () => {
    expect(tenantFromIssuer(`https://login.microsoftonline.com/${T}/v2.0`)).toBe(T);
    expect(tenantFromIssuer(`https://login.microsoftonline.com/${T.toUpperCase()}/v2.0/`)).toBe(T);
  });
  it("refuse absent, multi-tenant ou autre hôte", () => {
    for (const issuer of [
      undefined,
      "",
      "https://login.microsoftonline.com/common/v2.0",
      "https://login.microsoftonline.com/organizations/v2.0",
      "https://login.microsoftonline.com/consumers/v2.0",
      `https://evil.example/${T}/v2.0`,
    ]) {
      expect(tenantFromIssuer(issuer)).toBeNull();
    }
  });
});
