import { NextResponse, type NextRequest } from "next/server";
import { hasSessionCookie } from "@/lib/auth/cookies";
import { newNonce, pageCsp } from "@/lib/security/csp";

/**
 * 1. CSP à nonce sur chaque page (SEC-04) : Next.js lit le nonce dans l'en-tête de la requête et
 *    l'applique à ses propres scripts ; toutes les pages sont donc rendues dynamiquement.
 * 2. Contrôle optimiste uniquement : redirige vers /login quand aucun cookie de session n'est présent.
 *    La vraie vérification (signature du JWT, utilisateur actif, rôle) reste dans la DAL.
 */
const PUBLIC_PAGES = /^\/(login|forbidden|verify)(\/|$)/;

export function proxy(request: NextRequest) {
  const { pathname } = request.nextUrl;
  if (!PUBLIC_PAGES.test(pathname) && !hasSessionCookie(request.cookies.getAll().map((c) => c.name))) {
    return NextResponse.redirect(new URL("/login", request.url));
  }
  const csp = pageCsp(newNonce());
  const headers = new Headers(request.headers);
  headers.set("Content-Security-Policy", csp);
  const response = NextResponse.next({ request: { headers } });
  response.headers.set("Content-Security-Policy", csp);
  return response;
}

export const config = {
  // Pages uniquement : ni API (auth, cron, téléchargements), ni assets Next, ni fichiers statiques
  matcher: ["/((?!api/|_next/static|_next/image|favicon.ico|.*\\.[a-z0-9]+$).*)"],
};
