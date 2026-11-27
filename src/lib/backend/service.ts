import "server-only";
import { SignJWT } from "jose";
import { tenantFromIssuer } from "@/lib/auth/entra";
import { serviceScope } from "./scope";
import { BackendAuthError } from "./auth-error";
import { DEV_AUDIENCE, DEV_ISSUER, devTokensAllowed } from "./token";

/**
 * Jeton du canal service (ADR-0030) : Next.js appelle Spring en son nom propre, sans utilisateur
 * (`/api/internal/**`, connexion de démo). Jamais journalisé, jamais envoyé au navigateur.
 * - Développement et e2e : jeton HS256 de 60 s signé avec BACKEND_DEV_TOKEN_SECRET, distingué d'un jeton
 *   d'utilisateur par `sub = "service:next"` et `svc = true`.
 * - Production : jeton d'application Entra (flux client credentials de l'application web, mêmes identifiant et secret
 *   que la connexion), pour la portée `<API>/.default` dérivée de BACKEND_API_SCOPE ; gardé en mémoire jusqu'à 60 s
 *   avant son expiration. Spring exige en plus le rôle d'application du canal service.
 */
export const SERVICE_SUBJECT = "service:next";

type Env = Record<string, string | undefined>;

export async function signDevServiceToken(secret: string): Promise<string> {
  return new SignJWT({ svc: true })
    .setProtectedHeader({ alg: "HS256" })
    .setIssuer(DEV_ISSUER)
    .setAudience(DEV_AUDIENCE)
    .setSubject(SERVICE_SUBJECT)
    .setIssuedAt()
    .setExpirationTime("60s")
    .sign(new TextEncoder().encode(secret));
}

type Cached = { token: string; exp: number };

/**
 * Source de jetons de service (une par processus ; les tests en créent une par cas). Un seul appel à Entra à la fois :
 * les demandes concurrentes attendent le même jeton.
 */
export function serviceTokenSource(deps: { env?: Env; fetch?: typeof fetch; now?: () => number } = {}) {
  const env = deps.env ?? process.env;
  const fetchImpl = deps.fetch ?? ((...args: Parameters<typeof fetch>) => fetch(...args));
  const now = deps.now ?? (() => Date.now() / 1000);
  let cached: Cached | null = null;
  let pending: Promise<Cached> | null = null;

  async function clientCredentials(): Promise<Cached> {
    const tenant = tenantFromIssuer(env.AUTH_MICROSOFT_ENTRA_ID_ISSUER);
    const scope = serviceScope(env.BACKEND_API_SCOPE);
    const clientId = env.AUTH_MICROSOFT_ENTRA_ID_ID?.trim();
    const clientSecret = env.AUTH_MICROSOFT_ENTRA_ID_SECRET?.trim();
    if (!tenant || !scope || !clientId || !clientSecret) {
      throw new BackendAuthError("Canal service non configuré (Entra et BACKEND_API_SCOPE)");
    }
    const res = await fetchImpl(`https://login.microsoftonline.com/${tenant}/oauth2/v2.0/token`, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "client_credentials", client_id: clientId, client_secret: clientSecret, scope }),
      cache: "no-store",
    });
    if (!res.ok) throw new BackendAuthError("Jeton de service refusé par Entra");
    const json = (await res.json()) as { access_token?: unknown; expires_in?: unknown };
    const lifetime = Number(json.expires_in);
    if (typeof json.access_token !== "string" || !json.access_token || !Number.isFinite(lifetime) || lifetime <= 0) {
      throw new BackendAuthError("Réponse d'Entra illisible");
    }
    return { token: json.access_token, exp: now() + lifetime };
  }

  return async function serviceBearer(): Promise<string> {
    if (devTokensAllowed(env)) return signDevServiceToken(env.BACKEND_DEV_TOKEN_SECRET!);
    if (cached && cached.exp - 60 > now()) return cached.token;
    pending ??= clientCredentials().finally(() => {
      pending = null;
    });
    cached = await pending;
    return cached.token;
  };
}

const shared = serviceTokenSource();

/** Jeton Bearer du canal service pour ce processus. */
export function serviceBearer(): Promise<string> {
  return shared();
}
