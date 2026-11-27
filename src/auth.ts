import NextAuth, { type NextAuthConfig } from "next-auth";
import Credentials from "next-auth/providers/credentials";
import MicrosoftEntraID from "next-auth/providers/microsoft-entra-id";
import { z } from "zod";
import { db } from "@/lib/db";
import { sessionCookieConfig } from "@/lib/auth/cookies";
import { sessionSecrets } from "@/lib/auth/secrets";
import { tenantFromIssuer, trustedIdentity } from "@/lib/auth/entra";
import { rememberFailedRevocation } from "@/lib/auth/revocation";
import { accountLinkedMail, sendMail } from "@/lib/notify";
import { clientIp, limited } from "@/lib/rate-limit";
import { maskEmail, securityEvent } from "@/lib/security-log";
import { backend, BackendError } from "@/lib/backend/client";
import { springSendsMail, usesSpring } from "@/lib/backend/modules";
import { serviceScope } from "@/lib/backend/scope";
import { bearerForSession, type SessionToken } from "@/lib/backend/token";

/**
 * Connexion de démo (sélection d'un compte seedé, sans mot de passe).
 * Jamais disponible en production, même si AUTH_DEV_LOGIN=true.
 */
export const ssoEnabled = Boolean(process.env.AUTH_MICROSOFT_ENTRA_ID_ID && process.env.AUTH_MICROSOFT_ENTRA_ID_SECRET);
const localUrl = !process.env.APP_URL || /^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?(\/|$)/.test(process.env.APP_URL);
/**
 * Connexion de démo : jamais en production, jamais si le SSO est configuré, jamais si l'URL publique
 * n'est pas locale (un environnement partagé lancé en mode dev ne doit pas l'exposer).
 */
export const devLoginEnabled =
  process.env.NODE_ENV !== "production" && process.env.AUTH_DEV_LOGIN === "true" && !ssoEnabled && localUrl;
if (devLoginEnabled) console.warn("[auth] Connexion de démo ACTIVE (sans mot de passe) — environnement local uniquement.");

const ENTRA = "microsoft-entra-id";

/**
 * Tenant attendu, extrait de l'émetteur (https://login.microsoftonline.com/<tenant-id>/v2.0).
 * Échec au démarrage si l'émetteur manque ou est multi-tenant (common / organizations / consumers) :
 * sinon n'importe quel compte Microsoft pourrait se présenter avec l'e-mail d'un utilisateur (nOAuth).
 */
function expectedTenant(): string {
  const tenant = tenantFromIssuer(process.env.AUTH_MICROSOFT_ENTRA_ID_ISSUER);
  if (!tenant) {
    throw new Error(
      "AUTH_MICROSOFT_ENTRA_ID_ISSUER doit désigner le tenant de l'entreprise : https://login.microsoftonline.com/<tenant-id>/v2.0 " +
        "(les émetteurs common / organizations / consumers sont refusés).",
    );
  }
  return tenant;
}
const tenantId = ssoEnabled ? expectedTenant() : null;

// Avec le backend Spring (ADR-0025), la connexion demande aussi un jeton d'accès pour l'API (BACKEND_API_SCOPE).
const apiScope = process.env.BACKEND_API_SCOPE?.trim();
// Module identity sur Spring (ADR-0030) : la connexion Entra se fait par Spring avec ce jeton d'accès, et le canal
// service demande un jeton d'application pour la même API (portée « .default ») : la portée est obligatoire et lisible.
if (ssoEnabled && usesSpring("identity") && !serviceScope(apiScope)) {
  throw new Error(
    "BACKEND_API_SCOPE (<URI de l'API>/<portée>) est obligatoire avec le SSO Entra et BACKEND_IDENTITY=spring : " +
      "la connexion passe par le backend (ADR-0025, ADR-0030).",
  );
}

type EntraProfile = { oid?: unknown; tid?: unknown; email?: unknown; idp?: unknown };

/**
 * Compte applicatif correspondant à une identité Entra ID (module identity non basculé : Prisma).
 * - Le tenant (`tid`) doit être celui de l'entreprise.
 * - Connexions suivantes : reconnaissance par `oid` (immuable), jamais par l'e-mail.
 * - Première connexion : liaison par l'e-mail d'un compte provisionné qui n'est encore lié à aucune
 *   identité ; la liaison est définitive (un autre `oid` ne pourra plus jamais prendre ce compte).
 * Module identity basculé : même règle, appliquée par Spring (`signInWithSpring`).
 */
async function resolveEntraUser(profile: EntraProfile | undefined) {
  const oid = trustedIdentity(profile, tenantId);
  if (!oid) return null;
  // Invités B2B et identités fédérées externes (claim `idp`) : refusés, leurs attributs viennent
  // d'un autre annuaire.
  if (typeof profile?.idp === "string") return null;

  const linked = await db.user.findUnique({ where: { entraOid: oid }, select: { id: true, active: true } });
  if (linked) return linked.active ? linked : null;

  // Première liaison : claim `email` uniquement (pas de repli sur preferred_username, modifiable).
  const email = typeof profile?.email === "string" ? profile.email.trim().toLowerCase() : null;
  if (!email) return null;
  // Liaison atomique : ne réussit que si le compte n'est lié à aucune identité.
  const bound = await db.user.updateMany({ where: { email, entraOid: null, active: true }, data: { entraOid: oid } });
  if (bound.count !== 1) return null;
  const user = await db.user.findUnique({
    where: { entraOid: oid },
    select: { id: true, active: true, name: true, email: true },
  });
  if (user) {
    await securityEvent("SSO_LINK", { actorId: user.id });
    // Le titulaire du compte est prévenu : une liaison qu'il n'a pas faite est visible tout de suite.
    void sendMail(accountLinkedMail({ to: user.email, name: user.name }));
  }
  return user ? { id: user.id, active: user.active } : null;
}

/** Compte reconnu par Spring (ADR-0030) : identifiant applicatif et version de session. */
type SpringSignIn = { id: string; sessionVersion: number };

/**
 * Un seul appel à Spring par connexion, donc un seul `LOGIN` (journalisé par Spring) : le résultat obtenu dans le
 * rappel `signIn` (Entra) ou `authorize` (démo) est repris par le rappel `jwt` de la même connexion. Auth.js passe à
 * ces deux rappels le même objet `account` (OAuth sans adaptateur : `handleLoginOrRegister` le renvoie tel quel) et le
 * même objet `user` (identifiants : celui que renvoie `authorize`) — `@auth/core`, `lib/actions/callback/index.js`.
 * Clés faibles : rien ne survit à la requête de connexion.
 */
const springSignIns = new WeakMap<object, SpringSignIn>();

/** Refus déjà journalisé par Spring (LOGIN_DENIED) : Next.js ne le journalise pas une seconde fois. */
const SIGN_IN_DENIED = "/problems/sign-in-denied";

/**
 * Connexion Entra par Spring : jeton d'accès de l'utilisateur (Bearer, portée de l'API) et jeton d'identité. Spring
 * vérifie les deux, reconnaît ou lie le compte et journalise SSO_LINK, LOGIN ou LOGIN_DENIED. Tout autre échec (jeton
 * absent ou refusé, limite atteinte, service injoignable) est journalisé ici (LOGIN_DENIED, comme avant).
 */
async function signInWithSpring(
  account: { access_token?: string; id_token?: string },
  profile: EntraProfile | undefined,
): Promise<SpringSignIn | null> {
  const denied = () =>
    securityEvent("LOGIN_DENIED", {
      provider: ENTRA,
      email: maskEmail(typeof profile?.email === "string" ? profile.email : null),
    });
  if (!account.access_token || !account.id_token) {
    await denied();
    return null;
  }
  try {
    const { data } = await backend<SpringSignIn & { notice: { to: string; name: string } | null }>(
      "/api/identity/sign-in/entra",
      { method: "POST", bearer: account.access_token, json: { idToken: account.id_token } },
    );
    // Première liaison : e-mail au titulaire, par Next.js tant que le module notification n'est pas basculé (E6).
    if (data.notice && !springSendsMail("identity")) void sendMail(accountLinkedMail(data.notice));
    return { id: data.id, sessionVersion: data.sessionVersion };
  } catch (e) {
    if (!(e instanceof BackendError)) console.error("[auth] Connexion Entra : backend injoignable.");
    if (!(e instanceof BackendError && e.status === 403 && e.type === SIGN_IN_DENIED)) await denied();
    return null;
  }
}

/** Démo par Spring (jeton de service local) : compte actif par e-mail ; LOGIN journalisé par Spring. */
async function devSignInWithSpring(email: string) {
  try {
    const { data } = await backend<SpringSignIn & { name: string; email: string }>("/api/identity/sign-in/dev", {
      method: "POST",
      service: true,
      json: { email },
    });
    const user = { id: data.id, email: data.email, name: data.name };
    springSignIns.set(user, { id: data.id, sessionVersion: data.sessionVersion });
    return user;
  } catch (e) {
    if (!(e instanceof BackendError)) console.error("[auth] Connexion de démo : backend injoignable.");
    return null;
  }
}

/**
 * Révocation de toutes les sessions à la déconnexion, module identity basculé (ADR-0030) :
 * 1. jeton de l'utilisateur, renouvelé au besoin (POST /api/identity/logout) ;
 * 2. sinon canal service (POST /api/internal/identity/users/{id}/revoke-sessions) ;
 * 3. sinon journal d'erreur et refus local de la session jusqu'à son expiration (`revocation.ts`) : sans Prisma, la
 *    version de session ne peut pas être incrémentée tant que Spring est injoignable — aucune session n'est utilisable
 *    pendant ce temps, puisque le DAL relit l'utilisateur dans Spring.
 * Spring journalise LOGOUT. Ne lève jamais : la déconnexion du navigateur (cookie effacé) a lieu dans tous les cas.
 */
async function revokeWithSpring(token: SessionToken & { uid: string }): Promise<void> {
  try {
    await backend("/api/identity/logout", { method: "POST", bearer: await bearerForSession(token) });
    return;
  } catch {
    /* jeton expiré et non renouvelable, session déjà révoquée, service indisponible : canal service */
  }
  try {
    await backend(`/api/internal/identity/users/${encodeURIComponent(token.uid)}/revoke-sessions`, {
      method: "POST",
      service: true,
    });
    return;
  } catch (e) {
    if (e instanceof BackendError && e.status === 404) return; // compte supprimé : plus aucune session à révoquer
  }
  console.error("[auth] Déconnexion : révocation des sessions non enregistrée (backend injoignable ou canal service refusé).");
  rememberFailedRevocation(token.uid, typeof token.sv === "number" ? token.sv : Number.MAX_SAFE_INTEGER);
  await securityEvent("LOGOUT_REVOCATION_FAILED", { actorId: token.uid });
}

const providers: NextAuthConfig["providers"] = [];
if (ssoEnabled)
  providers.push(
    apiScope
      ? MicrosoftEntraID({ authorization: { params: { scope: `openid profile email offline_access ${apiScope}` } } })
      : MicrosoftEntraID,
  );
if (devLoginEnabled) {
  providers.push(
    Credentials({
      id: "dev",
      name: "Compte de démo",
      credentials: { email: { label: "E-mail", type: "email" } },
      async authorize(raw) {
        // Module identity basculé : limite « login » par adresse IP appliquée par Spring (X-Client-IP).
        if (!usesSpring("identity") && (await limited("login", await clientIp()))) return null;
        const parsed = z.object({ email: z.email() }).safeParse(raw);
        if (!parsed.success) return null;
        if (usesSpring("identity")) return devSignInWithSpring(parsed.data.email);
        const user = await db.user.findUnique({ where: { email: parsed.data.email.toLowerCase() } });
        return user?.active ? { id: user.id, email: user.email, name: user.name } : null;
      },
    }),
  );
}

export const { handlers, auth, signIn, signOut } = NextAuth({
  providers,
  // Rotation douce : le premier secret signe, les suivants (AUTH_SECRET_PREVIOUS) restent lisibles (SEC-19)
  secret: sessionSecrets(),
  // Expiration après 2 h d'inactivité (jeton renouvelé toutes les 15 min d'activité), et au plus tard
  // SESSION_MAX_HOURS après le login (DAL) ; révocation immédiate par sessionVersion.
  session: { strategy: "jwt", maxAge: 2 * 60 * 60, updateAge: 15 * 60 },
  // __Host- en production (SEC-10)
  cookies: { sessionToken: sessionCookieConfig },
  events: {
    async signOut(message) {
      const token = "token" in message ? message.token : null;
      if (typeof token?.uid !== "string") return;
      // Révocation côté serveur : sans elle, une copie du jeton resterait valide jusqu'à expiration
      // (l'endpoint POST /api/auth/signout ne fait qu'effacer le cookie du navigateur).
      if (usesSpring("identity")) return revokeWithSpring(token as SessionToken & { uid: string });
      await db.user.updateMany({ where: { id: token.uid }, data: { sessionVersion: { increment: 1 } } });
      await securityEvent("LOGOUT", { actorId: token.uid });
    },
  },
  pages: { signIn: "/login", error: "/login" },
  callbacks: {
    /** Seuls les comptes provisionnés et actifs entrent : le SSO authentifie, l'app autorise. */
    async signIn({ user, account, profile }) {
      if (account?.provider === ENTRA && usesSpring("identity")) {
        const signedIn = await signInWithSpring(account, profile as EntraProfile | undefined);
        if (signedIn) springSignIns.set(account, signedIn);
        return Boolean(signedIn); // refus journalisé par Spring ou par signInWithSpring
      }
      const ok =
        account?.provider === ENTRA
          ? Boolean(await resolveEntraUser(profile as EntraProfile))
          : account?.provider === "dev" && devLoginEnabled && Boolean(user.id);
      if (!ok) {
        await securityEvent("LOGIN_DENIED", {
          provider: account?.provider ?? null,
          email: maskEmail(
            typeof (profile as EntraProfile | undefined)?.email === "string"
              ? String((profile as EntraProfile).email)
              : user.email,
          ),
        });
      }
      return ok;
    },
    /** Le jeton ne porte que l'identifiant applicatif ; le rôle est relu en base à chaque requête (DAL). */
    async jwt({ token, user, account, profile }) {
      if (account) {
        let signedIn: SpringSignIn | undefined;
        if (usesSpring("identity")) {
          // Résultat de la connexion faite par Spring dans signIn (Entra) ou authorize (démo) : LOGIN déjà journalisé.
          const key: object | undefined = account.provider === ENTRA ? account : account.provider === "dev" ? user : undefined;
          signedIn = key ? springSignIns.get(key) : undefined;
          if (key) springSignIns.delete(key);
          if (!signedIn) console.error("[auth] Connexion : résultat du backend introuvable, session refusée.");
        } else {
          const uid =
            account.provider === ENTRA
              ? (await resolveEntraUser(profile as EntraProfile))?.id
              : account.provider === "dev"
                ? user?.id
                : null;
          if (uid) {
            const { sessionVersion } = await db.user.findUniqueOrThrow({ where: { id: uid }, select: { sessionVersion: true } });
            signedIn = { id: uid, sessionVersion };
            await securityEvent("LOGIN", { actorId: uid, provider: account.provider });
          }
        }
        if (signedIn) {
          token.uid = signedIn.id;
          token.sv = signedIn.sessionVersion;
          // Jeton d'accès à l'API Spring (ADR-0025), chiffré dans le cookie de session, jamais exposé au navigateur.
          if (account.provider === ENTRA && apiScope && account.access_token) {
            token.api = { at: account.access_token, exp: account.expires_at, rt: account.refresh_token };
          }
          // Heure d'authentification, fixée au login et jamais renouvelée : durée de session absolue (DAL).
          token.at = Math.floor(Date.now() / 1000);
        } else {
          delete token.uid;
        }
      }
      return token;
    },
    session({ session, token }) {
      if (typeof token.uid === "string") session.user.id = token.uid;
      // Version de session vérifiée par le DAL à chaque requête
      (session as typeof session & { sv?: number }).sv = typeof token.sv === "number" ? token.sv : -1;
      (session as typeof session & { at?: number }).at = typeof token.at === "number" ? token.at : undefined;
      return session;
    },
  },
});
