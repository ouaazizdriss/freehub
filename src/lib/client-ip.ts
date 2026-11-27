import "server-only";
import { headers } from "next/headers";

/**
 * Adresse IP du client, lue dans X-Forwarded-For en ne faisant confiance qu'aux entrées ajoutées
 * par nos propres proxys. Chaque proxy ajoute l'adresse qu'il voit en fin de liste : les premières
 * entrées sont fournies par le client et falsifiables (SEC-01). TRUSTED_PROXY_HOPS = nombre de
 * proxys de confiance devant l'application (1 par défaut : un reverse proxy). X-Real-IP est ignoré.
 * Transmise au backend Spring dans X-Client-IP (limites de débit par adresse, journal de sécurité).
 */
export async function clientIp(): Promise<string> {
  const h = await headers();
  const hops = trustedProxyHops();
  const chain = (h.get("x-forwarded-for") ?? "")
    .split(",")
    .map((part) => part.trim())
    .filter(Boolean);
  return chain.length >= hops ? chain[chain.length - hops] : "inconnue";
}

function trustedProxyHops(): number {
  const value = Number(process.env.TRUSTED_PROXY_HOPS ?? "1");
  return Number.isInteger(value) && value >= 1 && value <= 10 ? value : 1;
}
