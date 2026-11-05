/**
 * Secrets de session Auth.js, pour une rotation sans déconnexion générale (SEC-19) :
 * AUTH_SECRET signe les nouveaux jetons ; AUTH_SECRET_PREVIOUS (liste séparée par des virgules)
 * permet encore de lire les jetons émis avant la rotation. Retirer l'ancien secret après la durée
 * maximale d'une session (SESSION_MAX_HOURS). Procédure : docs/SECURITE.md.
 */
export function sessionSecrets(): string[] | undefined {
  const current = process.env.AUTH_SECRET?.trim();
  if (!current) return undefined; // Auth.js applique ses propres valeurs par défaut (et refuse sans secret)
  return [current, ...previousSecrets(process.env.AUTH_SECRET_PREVIOUS, current)];
}

/** Anciens secrets valides : au moins 32 caractères, distincts du secret courant. */
export function previousSecrets(list: string | undefined, current: string): string[] {
  return (list ?? "")
    .split(",")
    .map((s) => s.trim())
    .filter((s) => s.length >= 32 && s !== current);
}
