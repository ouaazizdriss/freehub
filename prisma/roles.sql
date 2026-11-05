-- Rôles PostgreSQL de production (SEC-02). Idempotent ; à exécuter par un administrateur (droit
-- CREATEROLE) connecté à la base de l'application, APRÈS `prisma migrate deploy` :
--   psql "$ADMIN_DATABASE_URL" -v ON_ERROR_STOP=1 -f prisma/roles.sql
-- puis définir les mots de passe hors de ce fichier :
--   ALTER ROLE fh_app PASSWORD '…';  ALTER ROLE fh_retention PASSWORD '…';
--
--  * propriétaire des tables (rôle des migrations, ex. fh_migrator) : DDL, utilisé par `migrate deploy` seulement ;
--  * fh_rw        : groupe sans connexion, lecture/écriture des données (pas de TRUNCATE, pas de DDL) ;
--  * fh_app       : connexion de l'application (DATABASE_URL), membre de fh_rw ;
--  * fh_retention : connexion de la purge mensuelle (scripts/retention.ts), membre de fh_rw. Seul rôle
--                   (avec les superutilisateurs) pour lequel fh_retention_purge() lève les verrous des CRA.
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
  -- Table interne de Prisma Migrate : lecture seule.
  IF to_regclass('public._prisma_migrations') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public._prisma_migrations FROM fh_rw;
  END IF;
  -- Tables créées plus tard par le propriétaire (migrations) : mêmes droits.
  SELECT tableowner INTO owner FROM pg_tables WHERE schemaname = 'public' AND tablename = 'Timesheet';
  IF owner IS NULL THEN
    RAISE EXCEPTION 'Schéma absent : exécuter prisma migrate deploy avant roles.sql';
  END IF;
  EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO fh_rw', owner);
  EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO fh_rw', owner);
END
$grants$;
