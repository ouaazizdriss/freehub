-- Rôles PostgreSQL de production (SEC-02). Idempotent ; à exécuter par un administrateur (droit
-- CREATEROLE) connecté à la base de l'application, APRÈS les migrations Flyway (profil migrate du backend,
-- backend/README.md) :
--   psql "$ADMIN_DATABASE_URL" -v ON_ERROR_STOP=1 -f backend/db/roles.sql
-- puis définir les mots de passe hors de ce fichier :
--   ALTER ROLE fh_app PASSWORD '…';  ALTER ROLE fh_retention PASSWORD '…';
-- À rejouer après la première migration Flyway d'une base issue de Prisma (table flyway_schema_history créée alors).
--
--  * propriétaire des tables (rôle des migrations, ex. fh_migrator) : DDL, utilisé par le profil migrate seulement ;
--  * fh_rw        : groupe sans connexion, lecture/écriture des données (pas de TRUNCATE, pas de DDL), sauf le
--                   journal d'audit "AuditLog" : ajout et lecture seulement (E8-SEC-04) ;
--  * fh_app       : connexion du backend Spring (DATABASE_USER), membre de fh_rw ;
--  * fh_retention : connexion de la purge mensuelle (profil retention du backend), membre de fh_rw. Seul rôle
--                   (avec les superutilisateurs) pour lequel fh_retention_purge() lève les verrous des CRA et du
--                   journal d'audit ; seul rôle autorisé à effacer les détails (payload) et à supprimer des lignes
--                   du journal d'audit (anonymisation, durées de conservation).
-- N'étant pas propriétaires, fh_app et fh_retention ne peuvent ni désactiver un trigger, ni modifier le schéma.

DO $roles$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fh_rw') THEN
    CREATE ROLE fh_rw NOLOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fh_app') THEN
    CREATE ROLE fh_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS IN ROLE fh_rw;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fh_retention') THEN
    CREATE ROLE fh_retention LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS IN ROLE fh_rw;
  END IF;
END
$roles$;

DO $grants$
DECLARE
  owner name;
BEGIN
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO fh_rw', current_database());
  -- Pas d'objets temporaires : ils pourraient masquer des objets du schéma (défense en profondeur).
  EXECUTE format('REVOKE TEMPORARY ON DATABASE %I FROM PUBLIC', current_database());
  GRANT USAGE ON SCHEMA public TO fh_rw;
  REVOKE CREATE ON SCHEMA public FROM fh_rw, fh_app, fh_retention;
  GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO fh_rw;
  GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO fh_rw;
  -- Journal d'audit et de sécurité en ajout seul (E8-SEC-04) : l'application écrit ses lignes et les relit (historique
  -- d'un CRA, export RGPD), sans jamais les modifier ni les supprimer. Seule la purge (fh_retention) efface les
  -- détails d'une fiche anonymisée et supprime les lignes échues ; le trigger "AuditLog_append_only" (migration V17)
  -- le refuse en outre hors de la transaction de la purge (app.retention_purge).
  REVOKE UPDATE, DELETE, TRUNCATE ON public."AuditLog" FROM fh_rw, fh_app;
  GRANT UPDATE (payload), DELETE ON public."AuditLog" TO fh_retention;
  -- Historiques des migrations (Flyway ; Prisma Migrate sur une base antérieure à E8) : lecture seule.
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM fh_rw;
  END IF;
  IF to_regclass('public._prisma_migrations') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public._prisma_migrations FROM fh_rw;
  END IF;
  -- Tables créées plus tard par le propriétaire (migrations) : mêmes droits.
  SELECT tableowner INTO owner FROM pg_tables WHERE schemaname = 'public' AND tablename = 'Timesheet';
  IF owner IS NULL THEN
    RAISE EXCEPTION 'Schéma absent : exécuter les migrations (profil migrate du backend) avant roles.sql';
  END IF;
  EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO fh_rw', owner);
  EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO fh_rw', owner);
END
$grants$;
