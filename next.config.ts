import type { NextConfig } from "next";
import { NON_HTML_CSP } from "./src/lib/security/csp";

const isDev = process.env.NODE_ENV !== "production";

// La CSP des pages (avec nonce) est posée par src/proxy.ts ; ici, celle des réponses non HTML.
const securityHeaders = [
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=(), usb=()" },
  { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
  // Aucune ressource (PDF, images, scripts) ne peut être chargée par une autre origine (SEC-13).
  { key: "Cross-Origin-Resource-Policy", value: "same-origin" },
  // Avec COOP + CORP : isolation inter-origines complète (toutes les ressources sont de même origine).
  { key: "Cross-Origin-Embedder-Policy", value: "require-corp" },
  // HSTS : ignoré par les navigateurs en HTTP (local), actif derrière HTTPS.
  ...(isDev ? [] : [{ key: "Strict-Transport-Security", value: "max-age=63072000; includeSubDomains" }]),
];

/**
 * Server Actions : Next.js refuse une action dont l'en-tête Origin diffère de l'hôte servi
 * (X-Forwarded-Host, sinon Host) — protection CSRF. Derrière un proxy qui transmet son propre Host,
 * l'hôte public doit être déclaré : on autorise exactement celui d'APP_URL, jamais de joker (SEC-17).
 * Le proxy doit de préférence transmettre X-Forwarded-Host ; ne jamais désactiver ce contrôle.
 */
function publicHost(): string[] {
  try {
    return process.env.APP_URL ? [new URL(process.env.APP_URL).host] : [];
  } catch {
    return [];
  }
}

const nextConfig: NextConfig = {
  // Image de production minimale : seuls les fichiers tracés sont copiés (cf. Dockerfile, SEC-16).
  output: "standalone",
  // Pas de Cache Components / prérendu partiel : incompatibles avec une CSP à nonce (les scripts du
  // shell statique n'auraient pas le nonce). Toutes les pages sont dynamiques (SEC-04).
  poweredByHeader: false,
  async headers() {
    return [
      { source: "/:path*", headers: securityHeaders },
      { source: "/api/:path*", headers: [{ key: "Content-Security-Policy", value: NON_HTML_CSP }] },
    ];
  },
  experimental: {
    // Pièces justificatives (≤ 4 Mo) et signature (≤ 1 Mo) + surcoût multipart ;
    // la taille réelle est revérifiée dans chaque action.
    serverActions: { bodySizeLimit: "4.2mb", allowedOrigins: publicHost() },
  },
  // Bibliothèques Node lisant leurs propres fichiers (polices AFM, etc.) : non bundlées.
  serverExternalPackages: ["pdfkit", "exceljs", "bwip-js", "sharp", "nodemailer"],
  turbopack: {
    rules: {
      "*.css": {
        // Limité aux CSS du projet : sans cette condition, le loader Tailwind traite aussi
        // le CSS interne généré par next/font et casse la résolution des fichiers de police en dev.
        condition: { path: /^src\// },
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
};

export default nextConfig;
