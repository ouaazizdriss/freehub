import "server-only";
import { cache } from "react";
import { redirect } from "next/navigation";
import { connection } from "next/server";
import { auth } from "@/auth";
import type { Role } from "@/lib/domain/enums";
import { securityEvent } from "@/lib/security-log";
import { BackendAuthError } from "@/lib/backend/auth-error";
import { backend, BackendError } from "@/lib/backend/client";
import { revokedLocally } from "./revocation";

export type CurrentUser = { id: string; name: string; email: string; role: Role };

/**
 * Data Access Layer : point unique de vérification de session.
 * Le rôle et l'état du compte sont relus par le backend Spring à chaque requête (pas dans le JWT) : un changement de
 * droits, une désactivation ou une session révoquée prend effet immédiatement (401 de Spring), sans attendre
 * l'expiration du jeton.
 */
export const getCurrentUser = cache(async (): Promise<CurrentUser | null> => {
  // Marqueur de requête explicite : la session n'est jamais lue pendant un prérendu.
  await connection();
  const session = await auth();
  const id = session?.user?.id;
  if (!id) return null;
  const sv = (session as typeof session & { sv?: number }).sv;
  const at = (session as typeof session & { at?: number }).at;
  // Durée absolue : une session active ne se prolonge pas indéfiniment. Réauthentification Entra au
  // moins une fois par jour, ce qui applique aussi une désactivation faite dans l'annuaire (SEC-03).
  if (typeof sv !== "number" || !withinMaxAge(at)) return null;
  // Déconnexion que Spring n'a pas pu enregistrer (injoignable) : session refusée ici jusqu'à son expiration (ADR-0030).
  if (revokedLocally(id, sv, at)) return null;
  try {
    const { data } = await backend<CurrentUser & { sessionVersion: number }>("/api/identity/me", {
      actor: { id, sessionVersion: sv },
    });
    // Session révoquée (déconnexion ailleurs, désactivation, changement de droits)
    if (data.sessionVersion !== sv) return null;
    return { id: data.id, name: data.name, email: data.email, role: data.role };
  } catch (e) {
    if (e instanceof BackendError && (e.status === 401 || e.status === 403)) return null;
    // Jeton d'accès Entra expiré et non renouvelable (renouvellement refusé, désactivation dans Entra, session sans
    // jeton) : session expirée, retour à /login plutôt qu'une page d'erreur (E8-SEC-13).
    if (e instanceof BackendAuthError) return null;
    throw e;
  }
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
