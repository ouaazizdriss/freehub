import { headers } from "next/headers";
import { clientIp } from "@/lib/rate-limit";

export async function bad(request: Request) {
  // ruleid: forwarded-header-read-outside-client-ip
  const ip = request.headers.get("x-forwarded-for")?.split(",")[0];
  const h = await headers();
  // ruleid: forwarded-header-read-outside-client-ip
  const real = h.get("x-real-ip");
  return [ip, real];
}

export async function good(request: Request) {
  // ok: forwarded-header-read-outside-client-ip
  const ip = await clientIp();
  // ok: forwarded-header-read-outside-client-ip
  const ua = request.headers.get("user-agent");
  return [ip, ua];
}
