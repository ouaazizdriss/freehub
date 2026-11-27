/**
 * Déconnexions que Spring n'a pas pu enregistrer (service injoignable, ADR-0030) : sans accès à la base, Next.js ne peut pas
 * incrémenter `sessionVersion` lui-même. Pour rester « fail closed » autant que possible, l'instance refuse elle-même
 * les sessions concernées jusqu'à leur expiration absolue (24 h au plus, SESSION_MAX_HOURS) : même utilisateur, même
 * version de session, authentifiées avant la déconnexion. Une nouvelle connexion (heure d'authentification postérieure)
 * reste possible. Mémoire du processus seulement : une autre instance ou un redémarrage ne la voit pas (limite
 * consignée dans ADR-0030). Module pur, testé.
 */
const MAX_SESSION_SECONDS = 24 * 3600;
const MAX_ENTRIES = 10_000;

type Entry = { sv: number; before: number; until: number };
const failed = new Map<string, Entry>();

/** Note une révocation non enregistrée : sessions de `uid` de version ≤ `sv`, authentifiées au plus tard maintenant. */
export function rememberFailedRevocation(uid: string, sv: number, now = Date.now() / 1000): void {
  for (const [key, entry] of failed) if (entry.until < now) failed.delete(key);
  if (failed.size >= MAX_ENTRIES && !failed.has(uid)) {
    const oldest = failed.keys().next().value;
    if (oldest !== undefined) failed.delete(oldest);
  }
  const previous = failed.get(uid);
  failed.set(uid, {
    sv: Math.max(sv, previous?.sv ?? sv),
    before: now,
    until: now + MAX_SESSION_SECONDS,
  });
}

/** Session refusée localement : déconnectée pendant que Spring était injoignable. */
export function revokedLocally(uid: string, sv: number, authTime: number | undefined, now = Date.now() / 1000): boolean {
  const entry = failed.get(uid);
  if (!entry) return false;
  if (entry.until < now) {
    failed.delete(uid);
    return false;
  }
  return sv <= entry.sv && (typeof authTime !== "number" || authTime <= entry.before);
}

/** Tests seulement. */
export function forgetFailedRevocations(): void {
  failed.clear();
}
