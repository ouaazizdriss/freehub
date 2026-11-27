-- E8-SEC-02 — Borne de révocation des sessions, appliquée par Spring aux jetons d'accès Entra (ADR-0025) : un jeton
-- dont la date d'émission (claim iat) est antérieure à "sessionsRevokedAt" est refusé, y compris une copie du jeton
-- présentée directement à l'API après une déconnexion. Les jetons de développement gardent le contrôle de la version de
-- session (claim sv, "sessionVersion").
-- Posée par le module identity à chaque révocation, en même temps que "sessionVersion" + 1 : déconnexion, canal service,
-- activation ou désactivation, anonymisation par la purge. Une nouvelle connexion Entra peut la ramener à l'iat de son
-- jeton d'accès, de 5 minutes au plus (horloge d'Entra ; backend/README.md). Nulle tant qu'aucune session n'a été
-- révoquée. Colonne nullable : migration additive, sans effet sur la version précédente de l'application.
ALTER TABLE "User" ADD COLUMN "sessionsRevokedAt" TIMESTAMP(3);
