import { describe, expect, it } from "vitest";
import { isCalendarDate } from "../validation";

describe("isCalendarDate", () => {
  it("accepte les dates réelles, y compris le 29 février bissextile", () => {
    expect(isCalendarDate("2026-11-04")).toBe(true);
    expect(isCalendarDate("2028-02-29")).toBe(true);
  });
  it("refuse les dates inexistantes ou mal formées", () => {
    for (const v of ["2026-02-31", "2026-13-01", "2027-02-29", "2026-1-01", "", "2026-11-04T00:00"])
      expect(isCalendarDate(v)).toBe(false);
  });
});
