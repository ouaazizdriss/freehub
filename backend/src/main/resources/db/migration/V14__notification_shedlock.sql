-- Verrous des tâches planifiées du module notification (E6, ShedLock, fournisseur JDBC) : une seule instance exécute
-- à la fois les relances et la reprise des publications d'événements. Heures en UTC (heure de la base, usingDbTime).
-- Additif : aucune table existante modifiée. Droits de fh_rw : ALTER DEFAULT PRIVILEGES de prisma/roles.sql.
CREATE TABLE IF NOT EXISTS shedlock
(
  name       VARCHAR(64)  NOT NULL,
  lock_until TIMESTAMP    NOT NULL,
  locked_at  TIMESTAMP    NOT NULL,
  locked_by  VARCHAR(255) NOT NULL,
  PRIMARY KEY (name)
);
