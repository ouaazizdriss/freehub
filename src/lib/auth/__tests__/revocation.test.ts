import { beforeEach, describe, expect, it } from "vitest";
import { forgetFailedRevocations, rememberFailedRevocation, revokedLocally } from "../revocation";

const T = 1_800_000_000;

describe("ADR-0030 : déconnexion non enregistrée par Spring, refus local", () => {
  beforeEach(() => forgetFailedRevocations());

  it("la session déconnectée (et ses copies) est refusée, pas celle d'un autre utilisateur", () => {
    rememberFailedRevocation("u1", 3, T);
    expect(revokedLocally("u1", 3, T - 600, T + 1)).toBe(true);
    expect(revokedLocally("u1", 2, T - 7200, T + 1)).toBe(true);
    expect(revokedLocally("u2", 3, T - 600, T + 1)).toBe(false);
  });

  it("une nouvelle connexion (authentifiée après la déconnexion) reste possible", () => {
    rememberFailedRevocation("u1", 3, T);
    expect(revokedLocally("u1", 3, T + 30, T + 31)).toBe(false);
  });

  it("une version de session plus récente (révocation faite depuis par Spring) n'est pas concernée", () => {
    rememberFailedRevocation("u1", 3, T);
    expect(revokedLocally("u1", 4, T - 600, T + 1)).toBe(false);
  });

  it("sans heure d'authentification : refusée (fail closed)", () => {
    rememberFailedRevocation("u1", 3, T);
    expect(revokedLocally("u1", 3, undefined, T + 1)).toBe(true);
  });

  it("oubliée après 24 h, durée maximale d'une session", () => {
    rememberFailedRevocation("u1", 3, T);
    expect(revokedLocally("u1", 3, T - 600, T + 24 * 3600 - 1)).toBe(true);
    expect(revokedLocally("u1", 3, T - 600, T + 24 * 3600 + 1)).toBe(false);
  });

  it("deux échecs successifs : la version la plus haute et la dernière heure sont retenues", () => {
    rememberFailedRevocation("u1", 5, T);
    rememberFailedRevocation("u1", 3, T + 100);
    expect(revokedLocally("u1", 5, T + 50, T + 101)).toBe(true);
  });
});
