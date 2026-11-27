-- Vues de lecture du module reporting (E7, D9 / ADR-0018) : tableau de bord du pilotage et alertes. Le module ne lit
-- que des vues qu'il possède, jamais les tables des autres modules (referential, timesheet, identity). Ce sont des
-- projections d'une table (colonnes renommées) : les jointures restent dans les requêtes du module, calquées sur celles
-- de Prisma (src/lib/queries/referential.ts) pour que PostgreSQL rende les lignes dans le même ordre (listes de noms
-- des alertes). Consommation des BC et pièces : vues reporting_po_consumption et reporting_freelancer_documents (V13).
-- Additif : aucune table modifiée. Droits : ALTER DEFAULT PRIVILEGES de prisma/roles.sql (fh_rw : SELECT).

CREATE OR REPLACE VIEW reporting_missions AS
SELECT id, name, "managerId" AS manager_id, "startDate" AS start_date, "endDate" AS end_date
  FROM "Mission";

CREATE OR REPLACE VIEW reporting_purchase_orders AS
SELECT id, number, "missionId" AS mission_id, "budgetHalfDays" AS budget_half_days, "startDate" AS start_date,
       "endDate" AS end_date
  FROM "PurchaseOrder";

CREATE OR REPLACE VIEW reporting_contracts AS
SELECT id, "freelancerId" AS freelancer_id, "missionId" AS mission_id, "startDate" AS start_date, "endDate" AS end_date
  FROM "Contract";

-- Freelance et état de son compte (nom affiché, compte actif) ; ni e-mail ni identifiant de compte.
CREATE OR REPLACE VIEW reporting_freelancers AS
SELECT f.id, u.name, u.active
  FROM "Freelancer" f LEFT JOIN "User" u ON u.id = f."userId";

-- CRA : statut et jours facturés, sans contenu ni données scellées.
CREATE OR REPLACE VIEW reporting_timesheets AS
SELECT id, "freelancerId" AS freelancer_id, "purchaseOrderId" AS purchase_order_id, month, status::text AS status,
       "totalWorkHalfDays" AS total_work_half_days
  FROM "Timesheet";
