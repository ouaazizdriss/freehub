import { NextResponse, type NextRequest } from "next/server";
import { hasSessionCookie } from "@/lib/auth/cookies";

/**
 * Contrôle optimiste uniquement : redirige vers /login quand aucun cookie de session n'est présent.
 * La vraie vérification (signature du JWT, utilisateur actif, rôle) reste dans la DAL.
 */
export function proxy(request: NextRequest) {
  if (!hasSessionCookie(request.cookies.getAll().map((c) => c.name)))
    return NextResponse.redirect(new URL("/login", request.url));
  return NextResponse.next();
}

export const config = {
  // Tout sauf : auth, login, page d'accès refusé, assets Next et fichiers statiques
  matcher: ["/((?!api/auth|api/cron|login|forbidden|verify|_next/static|_next/image|favicon.ico|.*\\.[a-z0-9]+$).*)"],
};
