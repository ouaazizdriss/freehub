-- SEC-02 (suite) — Les fonctions des verrous s'exécutaient avec le search_path de l'appelant : une session
-- pouvait masquer pg_roles ou "Timesheet" par une vue temporaire (pg_temp est consulté en premier) et
-- lever les verrous. search_path fixé (pg_temp en dernier, donc jamais consulté avant les vrais objets)
-- et noms qualifiés.
CREATE OR REPLACE FUNCTION fh_retention_purge() RETURNS boolean
  LANGUAGE sql STABLE
  SET search_path = pg_catalog, pg_temp
AS $$
  SELECT coalesce(pg_catalog.current_setting('app.retention_purge', true), '') = 'on'
     AND (
       coalesce((SELECT r.rolsuper FROM pg_catalog.pg_roles r WHERE r.rolname = current_user), false)
       OR CASE
            WHEN EXISTS (SELECT 1 FROM pg_catalog.pg_roles r WHERE r.rolname = 'fh_retention')
              THEN pg_catalog.pg_has_role(current_user, 'fh_retention', 'MEMBER')
            ELSE false
          END
     )
$$;

ALTER FUNCTION fh_lock_timesheet_day() SET search_path = pg_catalog, public, pg_temp;
ALTER FUNCTION fh_lock_validated_timesheet() SET search_path = pg_catalog, public, pg_temp;
