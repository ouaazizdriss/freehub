import type { Metadata } from "next";
import { Inter } from "next/font/google";
import { connection } from "next/server";
import "./globals.css";

// next/font auto-héberge la police au build : aucune requête vers Google Fonts en production.
const inter = Inter({ subsets: ["latin"], weight: ["400", "500", "600", "700", "800"], variable: "--font-inter" });

export const metadata: Metadata = {
  title: { default: "Freelance Hub", template: "%s · Freelance Hub" },
  description: "Gestion des freelances et du CRA mensuel",
};

export default async function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  // Rendu à chaque requête, pour toutes les pages : Next.js applique alors le nonce de la CSP (posée
  // par src/proxy.ts) à ses scripts. Une page prérendue au build n'aurait pas de nonce (SEC-04).
  await connection();
  return (
    <html lang="fr" className={inter.variable}>
      <body className="min-h-screen bg-page font-sans text-ink">{children}</body>
    </html>
  );
}
