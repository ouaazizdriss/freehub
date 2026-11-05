/**
 * Politique de sécurité du contenu des pages, posée par src/proxy.ts avec un nonce par requête (SEC-04).
 * - script-src : nonce + 'strict-dynamic' — aucun script inline injecté (XSS) ne s'exécute sans le nonce ;
 *   'unsafe-eval' en développement seulement (piles d'erreurs de React) ;
 * - style-src 'unsafe-inline' : attributs style de React (un nonce ne couvre pas les attributs) ;
 * - frame-ancestors 'none' : pas d'affichage dans un cadre (clickjacking) ;
 * - form-action : formulaires vers l'application et vers Microsoft (redirection SSO).
 */
export function pageCsp(nonce: string, isDev = process.env.NODE_ENV !== "production"): string {
  return [
    "default-src 'self'",
    `script-src 'self' 'nonce-${nonce}' 'strict-dynamic'${isDev ? " 'unsafe-eval'" : ""}`,
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data: blob:",
    "font-src 'self'",
    `connect-src 'self'${isDev ? " ws: wss:" : ""}`,
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self' https://login.microsoftonline.com",
    "frame-ancestors 'none'",
    ...(isDev ? [] : ["upgrade-insecure-requests"]),
  ].join("; ");
}

/** Réponses non HTML (API, fichiers) : rien ne doit s'exécuter ni s'afficher dans un cadre. */
export const NON_HTML_CSP = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";

/** Nonce aléatoire (128 bits), en base64. */
export function newNonce(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return btoa(String.fromCharCode(...bytes));
}
