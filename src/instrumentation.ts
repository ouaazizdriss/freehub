/**
 * Vérification de la configuration au démarrage du serveur (production) : une configuration
 * dangereuse ou incomplète arrête le processus au lieu d'échouer plus tard, en pleine requête.
 * Next.js n'a aucun accès à la base (E8b) : le backend Spring vérifie sa propre connexion et son rôle (ProductionChecks).
 *
 * E8-SEC-13 : une exception levée par `register()` n'arrête pas Next.js 16 ; il garde la promesse rejetée et répond
 * 500 à chaque requête. `register()` se termine avant que le serveur ne serve une requête (constaté sur la sortie
 * standalone : dès son démarrage) ; le processus s'y arrête donc (code 1) avec la liste des problèmes, jamais leurs
 * valeurs, et l'orchestrateur voit un conteneur arrêté plutôt qu'un service qui répond 500. Code propre à Node.js
 * importé seulement pour ce runtime (`process.exit` n'existe pas dans le runtime Edge), comme le recommande la
 * documentation de Next.js.
 */
export async function register(): Promise<void> {
  if (process.env.NEXT_RUNTIME === "nodejs" && process.env.NODE_ENV === "production") {
    const { refuseInvalidProductionConfig } = await import("@/lib/production-config");
    refuseInvalidProductionConfig();
  }
}
