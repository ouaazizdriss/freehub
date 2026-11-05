import { after } from "next/server";
import { cookies, headers } from "next/headers";
import { auth } from "@/auth";
import { requireRole } from "@/lib/auth/dal";

declare function sendMail(to: string, body: string): Promise<boolean>;
declare function audit(actorId: string, ip: string | null): Promise<void>;

export async function action() {
  const user = await requireRole(["MANAGER"]);
  const ip = (await headers()).get("x-forwarded-for");

  // ok: after-reads-request-scope
  after(() => sendMail(user.email, `Validé par ${user.name}`));
  // ok: after-reads-request-scope
  after(async () => audit(user.id, ip));

  after(async () => {
    // ruleid: after-reads-request-scope
    const session = await auth();
    await audit(session?.user?.id ?? "", null);
  });

  after(async () => {
    // ruleid: after-reads-request-scope
    const h = await headers();
    // ruleid: after-reads-request-scope
    const c = await cookies();
    await audit(user.id, h.get("x-forwarded-for") ?? c.get("x")?.value ?? null);
  });
}
