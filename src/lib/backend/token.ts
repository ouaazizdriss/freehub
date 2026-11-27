import "server-only";
import { createHash } from "node:crypto";
import { SignJWT } from "jose";
import { headers } from "next/headers";
import { getToken } from "next-auth/jwt";
import { sessionSecrets } from "@/lib/auth/secrets";
import { sessionCookieConfig } from "@/lib/auth/cookies";
import { BackendAuthError } from "./auth-error";

export { BackendAuthError };

/**
 * Jeton présenté au backend Spring (ADR-0025).
 * - Production : jeton d'accès Entra de l'utilisateur, pour la portée de l'API (BACKEND_API_SCOPE), conservé
 *   chiffré dans la session Auth.js et renouvelé avec le jeton de rafraîchissement ; jamais envoyé au navigateur.
 * - Développement et e2e : jeton HS256 de 60 s signé avec BACKEND_DEV_TOKEN_SECRET (sub = utilisateur,
 *   sv = version de session). Jamais en production : Spring le refuse au démarrage, Next.js ne le signe pas.
 */
export const DEV_ISSUER = "freelance-hub-next-dev";
export const DEV_AUDIENCE = "freelance-hub-api";

export function devTokensAllowed(env: Record<string, string | undefined> = process.env): boolean {
  return env.NODE_ENV !== "production" && (env.BACKEND_DEV_TOKEN_SECRET?.length ?? 0) >= 32;
}

export async function signDevToken(userId: string, sessionVersion: number, secret: string): Promise<string> {
  return new SignJWT({ sv: sessionVersion })
    .setProtectedHeader({ alg: "HS256" })
    .setIssuer(DEV_ISSUER)
    .setAudience(DEV_AUDIENCE)
    .setSubject(userId)
    .setIssuedAt()
    .setExpirationTime("60s")
    .sign(new TextEncoder().encode(secret));
}

export type SessionToken = { uid?: unknown; sv?: unknown; at?: unknown; api?: { at?: string; exp?: number; rt?: string } };

async function sessionToken(): Promise<SessionToken | null> {
  const secret = sessionSecrets();
  if (!secret) return null;
  return (await getToken({
    req: { headers: await headers() },
    secret,
    secureCookie: sessionCookieConfig.name.startsWith("__Host-") || sessionCookieConfig.name.startsWith("__Secure-"),
    cookieName: sessionCookieConfig.name,
    salt: sessionCookieConfig.name,
  })) as SessionToken | null;
}

/**
 * Jetons d'accès renouvelés (le cookie de session n'est pas réécrit hors d'une action) : cache mémoire court, propre à
 * chaque session (utilisateur + empreinte de son jeton de rafraîchissement). Une nouvelle connexion ne reprend jamais un
 * jeton renouvelé pour une session antérieure : émis avant une déconnexion, Spring le refuserait (E8-SEC-02).
 */
const refreshed = new Map<string, { at: string; exp: number }>();

function refreshKey(uid: string, refreshToken: string): string {
  return `${uid}:${createHash("sha256").update(refreshToken).digest("base64url")}`;
}

async function refreshEntraToken(uid: string, refreshToken: string): Promise<string> {
  const key = refreshKey(uid, refreshToken);
  const cached = refreshed.get(key);
  if (cached && cached.exp - 60 > Date.now() / 1000) return cached.at;
  const issuer = process.env.AUTH_MICROSOFT_ENTRA_ID_ISSUER ?? "";
  const tokenUrl = issuer.replace(/\/v2\.0\/?$/, "/oauth2/v2.0/token");
  const res = await fetch(tokenUrl, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "refresh_token",
      client_id: process.env.AUTH_MICROSOFT_ENTRA_ID_ID ?? "",
      client_secret: process.env.AUTH_MICROSOFT_ENTRA_ID_SECRET ?? "",
      refresh_token: refreshToken,
      scope: `${process.env.BACKEND_API_SCOPE ?? ""} offline_access`,
    }),
    cache: "no-store",
  });
  if (!res.ok) throw new BackendAuthError("Renouvellement du jeton d'accès refusé");
  const json = (await res.json()) as { access_token: string; expires_in: number };
  const entry = { at: json.access_token, exp: Math.floor(Date.now() / 1000) + json.expires_in };
  for (const [k, v] of refreshed) if (v.exp <= Date.now() / 1000) refreshed.delete(k);
  refreshed.set(key, entry);
  return entry.at;
}

/** Jeton d'accès Entra encore valable au moins 60 s, sinon renouvelé avec le jeton de rafraîchissement. */
async function entraBearer(uid: string, api: SessionToken["api"]): Promise<string> {
  if (!api?.at) throw new BackendAuthError("Session sans jeton d'accès à l'API");
  if ((api.exp ?? 0) - 60 > Date.now() / 1000) return api.at;
  if (!api.rt) throw new BackendAuthError("Jeton d'accès expiré");
  return refreshEntraToken(uid, api.rt);
}

/** Jeton Bearer de l'utilisateur de la requête, ou null sans session. */
export async function bearerFor(user: { id: string; sessionVersion: number } | null): Promise<string | null> {
  if (!user) return null;
  if (devTokensAllowed()) return signDevToken(user.id, user.sessionVersion, process.env.BACKEND_DEV_TOKEN_SECRET!);
  const token = await sessionToken();
  if (token?.uid !== user.id) throw new BackendAuthError("Session sans jeton d'accès à l'API");
  return entraBearer(user.id, token?.api);
}

/**
 * Jeton Bearer de l'utilisateur d'un jeton de session déjà décodé (événement de déconnexion d'Auth.js), renouvelé au
 * besoin comme pour toute requête (ADR-0030).
 */
export async function bearerForSession(token: SessionToken): Promise<string> {
  if (typeof token.uid !== "string") throw new BackendAuthError("Session sans utilisateur");
  if (devTokensAllowed()) {
    const sv = typeof token.sv === "number" ? token.sv : -1;
    return signDevToken(token.uid, sv, process.env.BACKEND_DEV_TOKEN_SECRET!);
  }
  return entraBearer(token.uid, token.api);
}
