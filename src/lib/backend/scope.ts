/**
 * Portée « .default » de l'API Spring, dérivée de la portée déléguée BACKEND_API_SCOPE (ADR-0030) :
 * `api://freelance-hub/access_as_user` → `api://freelance-hub/.default`. Null si la portée est absente ou illisible
 * (une seule portée, de la forme `<URI de l'application>/<portée>`). Module pur (démarrage, canal service ; testé).
 */
export function serviceScope(apiScope: string | undefined): string | null {
  const scope = apiScope?.trim() ?? "";
  const match = /^([a-z][a-z0-9+.-]*:\/\/[^/\s]+(?:\/[^/\s]+)*)\/[^/\s]+$/i.exec(scope);
  return match ? `${match[1]}/.default` : null;
}
