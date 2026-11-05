import { timingSafeEqual } from "node:crypto";
import { authorize } from "@/lib/documents/http";
import { db } from "@/lib/db";

// ok: route-handler-missing-authz
export async function GET(request: Request) {
  const user = await authorize(["FREELANCE"], request);
  if (user instanceof Response) return user;
  return Response.json(await db.signature.findFirst({ where: { freelancer: { userId: user.id } } }));
}

// ruleid: route-handler-missing-authz
export async function DELETE(request: Request) {
  const id = new URL(request.url).searchParams.get("id") ?? "";
  await db.timesheet.delete({ where: { id } });
  return new Response(null, { status: 204 });
}

// ok: route-handler-missing-authz
export async function helperNotAMethod() {
  return db.user.count();
}

// ok: cron-secret-fails-open
function authorized(request: Request): boolean {
  const secret = process.env.CRON_SECRET;
  if (!secret || secret.length < 16) return false;
  const given = Buffer.from(request.headers.get("authorization") ?? "");
  const expected = Buffer.from(`Bearer ${secret}`);
  return given.length === expected.length && timingSafeEqual(given, expected);
}

// ok: route-handler-missing-authz
export async function POST(request: Request) {
  if (!authorized(request)) {
    return new Response("Non autorisé", { status: 401 });
  }
  return Response.json({ sent: await db.reminderLog.count() });
}

// ruleid: cron-secret-fails-open
function lenient(request: Request): boolean {
  return request.headers.get("authorization") === `Bearer ${process.env.CRON_SECRET}`;
}

// ruleid: route-handler-missing-authz
export async function PUT(request: Request) {
  // Pas de garde en tête : la vérification n'interrompt pas le traitement
  const ok = lenient(request);
  await db.reminderLog.deleteMany({});
  return Response.json({ ok });
}
