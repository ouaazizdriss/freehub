-- Vues de lecture transverses (D9 / ADR-0018) utilisées par le référentiel pendant la migration (E2) :
-- referential affiche la consommation des BC et l'état des pièces, données possédées par timesheet et
-- compliance. Lire ces vues plutôt que les tables évite une dépendance Java (et un cycle) entre modules.
-- Additif : aucune table modifiée. Droits : ALTER DEFAULT PRIVILEGES de prisma/roles.sql (fh_rw : SELECT).

-- Demi-journées consommées par bon de commande : CRA soumis ou validés.
CREATE OR REPLACE VIEW reporting_po_consumption AS
SELECT "purchaseOrderId" AS purchase_order_id, sum("totalWorkHalfDays")::int AS consumed_half_days
  FROM "Timesheet"
 WHERE status IN ('SUBMITTED', 'VALIDATED')
 GROUP BY "purchaseOrderId";

-- CRA par contrat : total, soumis ou validés (gel des taux), dernier mois soumis (fin anticipée).
CREATE OR REPLACE VIEW reporting_contract_submissions AS
SELECT "contractId" AS contract_id,
       count(*)::int AS timesheet_count,
       (count(*) FILTER (WHERE status IN ('SUBMITTED', 'VALIDATED')))::int AS submitted_count,
       max(month) FILTER (WHERE status IN ('SUBMITTED', 'VALIDATED')) AS last_month
  FROM "Timesheet"
 GROUP BY "contractId";

-- Pièces justificatives, sans la clé de stockage (jamais exposée hors de compliance).
CREATE OR REPLACE VIEW reporting_freelancer_documents AS
SELECT id, "freelancerId" AS freelancer_id, kind, "expiresAt" AS expires_at, "fileName" AS file_name,
       "sizeBytes" AS size_bytes, "uploadedAt" AS uploaded_at, ("fileKey" IS NOT NULL) AS has_file
  FROM "FreelancerDocument";
