import "server-only";
import { cache } from "react";
import { redirect } from "next/navigation";
import { connection } from "next/server";
import { auth } from "@/auth";
import { db } from "@/lib/db";
import type { Role } from "@/generated/prisma/enums";
import { securityEvent } from "@/lib/security-log";

export type CurrentUser = { id: string; name: string; email: string; role: Role };

/**
 * Data Access Layer : point unique de vérification de session.
 * Le rôle est relu en base (pas dans le JWT) : un changement de droits ou une
 * désactivation prend effet immédiatement, sans attendre l'expiration du jeton.
 */
export const getCurrentUser = cache(async (): Promise<CurrentUser | null> => {
  // Auth.js consomme crypto.getRandomValues() avant de lire les cookies : sans ce marqueur
  // de requête, Cache Components tente de prérendre l'appel et lève une erreur.
  await connection();
  const session = await auth();
  const id = session?.user?.id;
  if (!id) return null;
  const user = await db.user.findUnique({
    where: { id },
    select: { id: true, name: true, email: true, role: true, active: true, sessionVersion: true },
  });
  if (!user?.active) return null;
  // Session révoquée (déconnexion ailleurs, désactivation, changement de droits)
  if ((session as typeof session & { sv?: number }).sv !== user.sessionVersion) return null;
  // Durée absolue : une session active ne se prolonge pas indéfiniment. Réauthentification Entra au
  // moins une fois par jour, ce qui applique aussi une désactivation faite dans l'annuaire (SEC-03).
  if (!withinMaxAge((session as typeof session & { at?: number }).at)) return null;
  return { id: user.id, name: user.name, email: user.email, role: user.role };
});

/** Durée de vie absolue d'une session, en heures (10 par défaut, une journée de travail). */
function maxSessionSeconds(): number {
  const hours = Number(process.env.SESSION_MAX_HOURS ?? "10");
  return (Number.isFinite(hours) && hours > 0 && hours <= 24 ? hours : 10) * 3600;
}

function withinMaxAge(authTime: unknown): boolean {
  if (typeof authTime !== "number") return false;
  const age = Date.now() / 1000 - authTime;
  return age >= -60 && age <= maxSessionSeconds();
}

export async function requireUser(): Promise<CurrentUser> {
  const user = await getCurrentUser();
  if (!user) redirect("/login");
  return user;
}

/** À appeler dans chaque page, Server Action et Route Handler protégé. */
export async function requireRole(allowed: readonly Role[]): Promise<CurrentUser> {
  const user = await requireUser();
  if (!allowed.includes(user.role)) {
    await securityEvent("ACCESS_DENIED", { actorId: user.id, role: user.role, allowed: [...allowed] });
    redirect("/forbidden");
  }
  return user;
}
