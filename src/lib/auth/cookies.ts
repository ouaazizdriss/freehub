/**
 * Cookie de session Auth.js.
 * En production : préfixe `__Host-` (Secure, Path=/, sans Domain) — un sous-domaine du même site ne
 * peut ni le poser ni l'écraser (fixation de session entre sous-domaines, SEC-10).
 * En local (HTTP), `__Host-` est impossible (exige Secure) : nom par défaut d'Auth.js.
 * Partagé par src/auth.ts et src/proxy.ts (aucune dépendance serveur).
 */
const secure = process.env.NODE_ENV === "production";

export const SESSION_COOKIE = secure ? "__Host-authjs.session-token" : "authjs.session-token";

export const sessionCookieConfig = {
  name: SESSION_COOKIE,
  options: { httpOnly: true, sameSite: "lax" as const, path: "/", secure },
};

/** Cookie de session présent, y compris découpé en morceaux par Auth.js (`<nom>.0`, `<nom>.1`…). */
export function hasSessionCookie(names: Iterable<string>): boolean {
  for (const name of names) if (name === SESSION_COOKIE || name.startsWith(`${SESSION_COOKIE}.`)) return true;
  return false;
}
