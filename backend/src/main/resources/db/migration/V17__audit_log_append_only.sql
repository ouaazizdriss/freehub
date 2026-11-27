-- E8-SEC-04 — Journal d'audit et de sécurité en ajout seul, défense en profondeur sur le modèle des verrous des CRA
-- (V6, V7, V11) : aucune ligne de "AuditLog" ne peut être modifiée ni supprimée, sauf dans la transaction de la purge
-- RGPD (commande du profil retention, rôle fh_retention, réglage app.retention_purge local à la transaction : ADR-0031),
-- qui efface les détails des fiches anonymisées et supprime les lignes échues.
-- Le rôle applicatif n'a déjà que INSERT et SELECT sur la table (backend/db/roles.sql) ; ce trigger tient aussi quand le
-- script n'a pas été rejoué et pour tout autre rôle, propriétaire compris (tant qu'il ne désactive pas le trigger).
-- Conséquence voulue : supprimer un compte cité par le journal (clé étrangère ON DELETE SET NULL) est aussi refusé ; les
-- comptes sont anonymisés, jamais supprimés. TRUNCATE (remise à zéro du seed de démonstration, par le propriétaire)
-- n'est pas concerné : ni fh_app ni fh_retention n'ont ce droit.
CREATE OR REPLACE FUNCTION fh_lock_audit_log() RETURNS trigger
  LANGUAGE plpgsql
  SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF public.fh_retention_purge() THEN
    RETURN COALESCE(NEW, OLD);
  END IF;
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Journal d''audit : suppression interdite (ligne %)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RAISE EXCEPTION 'Journal d''audit : modification interdite (ligne %)', OLD.id USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER "AuditLog_append_only"
  BEFORE UPDATE OR DELETE ON "AuditLog"
  FOR EACH ROW EXECUTE FUNCTION fh_lock_audit_log();
