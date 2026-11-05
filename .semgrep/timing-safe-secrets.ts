import { createHmac, timingSafeEqual } from "node:crypto";

declare const doc: { authCode: string | null; status: string };
declare function expectedAuthCode(d: unknown): { code: string };

export function checks(header: string, code: string, given: Buffer, expected: Buffer) {
  // ruleid: timing-unsafe-cron-secret
  if (header === `Bearer ${process.env.CRON_SECRET}`) return true;
  // ruleid: timing-unsafe-cron-secret, timing-unsafe-secret-comparison
  if (process.env.CRON_SECRET !== header) return false;
  // ruleid: timing-unsafe-secret-comparison
  const intact = expectedAuthCode(doc).code === code;
  // ruleid: timing-unsafe-secret-comparison
  const ok = createHmac("sha256", "k").update("x").digest("hex") === header;
  // ruleid: timing-unsafe-secret-comparison
  if (doc.authCode !== code) return false;

  // ok: timing-unsafe-secret-comparison
  if (doc.authCode === null) return false;
  // ok: timing-unsafe-secret-comparison
  if (typeof code !== "string") return false;
  // ok: timing-unsafe-secret-comparison
  if (doc.status === "VALIDATED") return true;

  // ok: timing-safe-equal-without-length-check
  const safe = given.length === expected.length && timingSafeEqual(given, expected);
  // ruleid: timing-safe-equal-without-length-check
  const unsafe = timingSafeEqual(given, expected);
  return intact && ok && safe && unsafe;
}

export function guarded(a: Buffer, b: Buffer) {
  if (a.length !== b.length) return false;
  // ok: timing-safe-equal-without-length-check
  return timingSafeEqual(a, b);
}
