import { describe, expect, it } from "vitest";
import { springSendsMail, usesSpring } from "@/lib/backend/modules";

describe("aiguillage des modules (plan 2.6, S2)", () => {
  it("un module n'est sur Spring qu'avec BACKEND_<MODULE>=spring", () => {
    expect(usesSpring("notification", {})).toBe(false);
    expect(usesSpring("notification", { BACKEND_NOTIFICATION: "local" })).toBe(false);
    expect(usesSpring("notification", { BACKEND_NOTIFICATION: "SPRING" })).toBe(false);
    expect(usesSpring("notification", { BACKEND_NOTIFICATION: "spring" })).toBe(true);
  });

  it("E6 : Spring n'envoie que les e-mails des actions qu'il traite, et seulement avec le module notification", () => {
    const both = { BACKEND_TIMESHEET: "spring", BACKEND_ABSENCE: "spring", BACKEND_NOTIFICATION: "spring" };
    expect(springSendsMail("timesheet", both)).toBe(true);
    expect(springSendsMail("absence", both)).toBe(true);
    // Notification locale : Next.js envoie, même pour une action traitée par Spring.
    expect(springSendsMail("timesheet", { BACKEND_TIMESHEET: "spring" })).toBe(false);
    // Action traitée par Next.js (aucun événement Spring) : Next.js envoie, même avec le module notification basculé.
    expect(springSendsMail("timesheet", { BACKEND_NOTIFICATION: "spring" })).toBe(false);
    expect(springSendsMail("absence", { BACKEND_TIMESHEET: "spring", BACKEND_NOTIFICATION: "spring" })).toBe(false);
  });
});
