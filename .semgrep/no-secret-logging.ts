import { auth } from "@/auth";

declare function maskEmail(e: string): string;
declare function securityEvent(action: string, payload: Record<string, unknown>): Promise<void>;

export async function logging(token: string, email: string, request: Request) {
  const session = await auth();

  // ruleid: no-secret-logging
  console.log("session", session);
  // ruleid: no-secret-logging
  console.error("[mail] transport", process.env.SMTP_URL);
  // ruleid: no-secret-logging
  console.info(`cron secret: ${process.env.CRON_SECRET}`);
  // ruleid: no-secret-logging
  console.warn("jeton", token);
  // ruleid: no-secret-logging
  console.debug(request.headers.get("authorization"), session?.user);
  // ruleid: no-secret-logging-generic-logger
  await securityEvent("LOGIN", { actorId: "x", token });

  // ok: no-secret-logging
  console.info("[mail] envoyé à", maskEmail(email));
  // ok: no-secret-logging
  console.warn(JSON.stringify({ level: "security", action: "LOGIN", actorId: session?.user?.id }));
  // ok: no-secret-logging-generic-logger
  await securityEvent("LOGIN", { actorId: "x", email: maskEmail(email) });
}
