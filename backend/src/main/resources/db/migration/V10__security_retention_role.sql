-- SEC-02 — L'échappatoire des verrous (app.retention_purge) n'est plus honorée que pour le rôle de
-- purge `fh_retention` (et ses membres) ou un superutilisateur (qui peut de toute façon désactiver
-- les triggers). Une session applicative (fh_app) qui active le réglage reste bloquée.
-- Rôles et droits : prisma/roles.sql. Sans rôle fh_retention, seule une session superutilisateur peut purger.
CREATE OR REPLACE FUNCTION fh_retention_purge() RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT coalesce(current_setting('app.retention_purge', true), '') = 'on'
     AND (
       coalesce((SELECT rolsuper FROM pg_roles WHERE rolname = current_user), false)
       OR CASE
            WHEN EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fh_retention')
              THEN pg_has_role(current_user, 'fh_retention', 'MEMBER')
            ELSE false
          END
     )
$$;
