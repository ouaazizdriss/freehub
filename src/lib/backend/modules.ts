/**
 * Aiguillage de la migration (plan 2.6, stratégie S2) : chaque module bascule vers le backend Spring
 * avec BACKEND_<MODULE>=spring ; sans ce drapeau, l'implémentation Next.js + Prisma reste active.
 * Retour arrière d'un module : retirer le drapeau et redémarrer.
 */
export const BACKEND_MODULES = [
  "identity",
  "calendar",
  "referential",
  "absence",
  "compliance",
  "timesheet",
  "documents",
  "notification",
  "reporting",
  "gdpr",
] as const;

export type BackendModule = (typeof BACKEND_MODULES)[number];

export function usesSpring(module: BackendModule, env: Record<string, string | undefined> = process.env): boolean {
  return env[`BACKEND_${module.toUpperCase()}`] === "spring";
}

/**
 * E-mails (E6) : le module notification de Spring envoie, après commit, ceux des actions traitées par Spring (il
 * écoute leurs événements). Next.js envoie donc lui-même tant que le module émetteur OU le module notification n'est
 * pas basculé ; jamais les deux backends pour un même e-mail.
 */
export function springSendsMail(emitter: BackendModule, env: Record<string, string | undefined> = process.env): boolean {
  return usesSpring(emitter, env) && usesSpring("notification", env);
}
