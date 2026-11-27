workspace "Freelance Hub" "Modèle C4 — généré par docs/architecture/c4/model.py" {
  model {
    freelance = person "Freelance" "Saisit et signe son CRA mensuel, dépose ses pièces justificatives, déclare ses absences."
    manager = person "Manager" "Valide ou renvoie les CRA des missions dont il est responsable."
    admin = person "Admin / Achats" "Tient le référentiel (freelances, missions, BC, contrats), contrôle tous les CRA."
    finance = person "Finance" "Exporte les CRA du mois, vérifie les codes d'authenticité."
    verifier = person "Tiers vérificateur" "Comptabilité ou client : vérifie un code imprimé sur un PDF, sans compte." { tags "External" }
    entra = softwareSystem "Microsoft Entra ID" "Annuaire de l'entreprise : authentification OpenID Connect (tenant unique), jetons d'accès de l'API." { tags "External" }
    smtp = softwareSystem "Relais SMTP" "Envoi des e-mails (relances, décisions, absences). Fournisseur à choisir (Q-04)." { tags "External" }
    erp = softwareSystem "ERP / SIRH / comptabilité" "Hors périmètre : reçoit l'export Excel mensuel à la main (Q-12, Q-13)." { tags "External" }
    hub = softwareSystem "Freelance Hub" "CRA mensuel, circuit de validation, PDF scellé avec code d'authenticité, référentiel, absences, pilotage." {
      browser = container "Navigateur" "Pages rendues par Next.js ; copie hors ligne de la saisie (localStorage)." "HTML, React 19"
      web = container "Application web" "Pages (App Router), Server Actions et routes de fichiers. Session Auth.js. Aiguille chaque module vers Spring (BACKEND_<MODULE>=spring) ou vers son implémentation Prisma historique." "Node.js 24, Next.js 16, Auth.js v5" {
        w_pages = component "Pages et mise en page" "Écrans par rôle (CRA, validation, référentiel, absences, pilotage, vérification)." "React Server Components"
        w_actions = component "Server Actions" "16 mutations métier : autorisation d'abord (requireRole), entrée validée par Zod." "Next.js Server Actions"
        w_routes = component "Routes de fichiers et d'automatisation" "PDF, Excel, export mensuel, pièces, signature, export RGPD, relances." "Route Handlers"
        w_auth = component "Authentification et DAL" "Auth.js (Entra ID, connexion de démo locale), session JWT révocable, getCurrentUser." "Auth.js v5"
        w_switch = component "Aiguillage et client backend" "usesSpring(module), jeton Bearer (Entra ou local), appels REST, erreurs RFC 9457." "fetch, jose"
        w_legacy = component "Accès Prisma historique" "Requêtes, règles de domaine et génération de documents TypeScript, actives quand le module n'est pas basculé." "Prisma 7, pdfkit, exceljs"
        w_notify = component "Envoi d'e-mails" "Relances et notifications tant que BACKEND_NOTIFICATION n'est pas « spring »." "Nodemailer"
      }
      api = container "API métier" "Monolithe modulaire : 13 modules vérifiés. Serveur de ressources (jeton Bearer), API REST JSON, erreurs RFC 9457, scellement, documents PDF/Excel, journal d'audit." "Java 21 (cible 25), Spring Boot 4.1, Spring Modulith 2.1" {
        m_identity = component "identity" "Compte relu en base à chaque requête (jeton Entra ou local), /api/identity/me, déconnexion. API Accounts." "Module Spring Modulith"
        m_calendar = component "calendar" "Jours fériés par pays, jours ouvrés. API Holidays, BusinessCalendar." "Module Spring Modulith"
        m_referential = component "referential" "Freelances, missions, BC, contrats ; désactivation via identity. API Referential." "Module Spring Modulith"
        m_absence = component "absence" "Absences déclarées, contrôles (120 j, rétroactivité 31 j), tableau. API Absences." "Module Spring Modulith"
        m_compliance = component "compliance" "Signature (PNG réencodé) et pièces justificatives contrôlées. API Signatures." "Module Spring Modulith"
        m_timesheet = component "timesheet" "Saisie, verrou optimiste, soumission, décisions, file, scellement HMAC. API SealedTimesheets." "Module Spring Modulith"
        m_documents = component "documents" "PDF une page (PDFBox, Code 128), Excel (POI), export mensuel, vérification publique." "Module Spring Modulith"
        m_audit = component "audit" "Écrit AuditLog dans la transaction de l'émetteur (Auditable, SecurityEvent)." "Module Spring Modulith"
        m_notification = component "notification" "E-mails après validation de la transaction, relances planifiées (étape E6)." "Module Spring Modulith"
        m_reporting = component "reporting" "Pilotage et alertes sur des vues SQL en lecture seule (étape E7)." "Module Spring Modulith"
        m_gdpr = component "gdpr" "Export RGPD, purge par le contrat Purgeable (étape E7)." "Module Spring Modulith"
        m_platform = component "platform" "Sécurité (chaîne de filtres, JWT), erreurs RFC 9457, limites de débit, stockage, contrôles de démarrage." "Module Spring Modulith"
        m_shared = component "shared" "Types partagés (module ouvert) : CurrentUser, Role, ApiException, Auditable, Ids, Secrets." "Module Spring Modulith"
      }
      db = container "Base de données" "Schéma unique partagé : référentiel, CRA, audit, limites de débit, registre d'événements. Verrous des CRA par triggers ; rôles fh_app, fh_rw, fh_retention." "PostgreSQL 16" { tags "Database" }
      files = container "Stockage de fichiers" "Signatures et pièces justificatives, clés aléatoires. Disque local aujourd'hui ; stockage objet en production (Q-23)." "Système de fichiers (STORAGE_DIR) → S3 / Azure Blob" { tags "Database" }
      scheduler = container "Planificateur externe" "Appelle chaque jour la route des relances ; lance la purge mensuelle. Disparaît en cible (tâches internes à l'API)." "cron / Azure Logic App"
      ops = container "Image d'exploitation" "Migrations (Prisma aujourd'hui, Flyway en cible, rôle propriétaire) et purge de rétention (rôle fh_retention)." "Node.js + Prisma CLI ; Java + Flyway"
    }
    freelance -> hub "Saisit, signe et soumet ses CRA ; déclare ses absences" "HTTPS"
    manager -> hub "Valide ou renvoie les CRA" "HTTPS"
    admin -> hub "Gère le référentiel, contrôle les CRA" "HTTPS"
    finance -> hub "Exporte et vérifie" "HTTPS"
    verifier -> hub "Vérifie un code imprimé" "HTTPS, page publique"
    hub -> entra "Authentifie les utilisateurs" "OpenID Connect"
    hub -> smtp "Envoie les e-mails" "SMTP + TLS"
    hub -> erp "Export mensuel" "Fichier .xlsx"
    freelance -> browser "Utilise"
    manager -> browser "Utilise"
    admin -> browser "Utilise"
    finance -> browser "Utilise"
    verifier -> browser "Ouvre /verify/{code}"
    browser -> web "Pages, Server Actions, téléchargements" "HTTPS"
    web -> entra "Connexion OIDC ; jeton d'accès de l'API (portée dédiée)" "OpenID Connect"
    web -> api "Appels REST des modules basculés, jeton Bearer de l'utilisateur" "HTTPS, JSON (réseau privé)"
    web -> db "Lit et écrit (modules non basculés)" "SQL via Prisma, rôle fh_app"
    web -> files "Lit et écrit (modules non basculés)" "Fichiers"
    web -> smtp "E-mails (tant que notification n'est pas basculé)" "SMTP"
    api -> entra "Clés publiques de signature des jetons" "HTTPS (JWKS)"
    api -> db "Lit et écrit ; registre d'événements" "SQL via JDBC, rôle fh_app"
    api -> files "Lit et écrit signatures et pièces" "Fichiers / API objet"
    api -> smtp "E-mails après validation de la transaction (E6)" "SMTP"
    scheduler -> web "Relances quotidiennes" "HTTPS, Bearer CRON_SECRET"
    ops -> db "Migrations ; purge mensuelle" "SQL, rôle propriétaire / fh_retention"
    w_pages -> w_auth "Session et rôle"
    w_pages -> w_switch "Lectures (module basculé)"
    w_pages -> w_legacy "Lectures (module non basculé)"
    w_actions -> w_auth "requireRole() d'abord"
    w_actions -> w_switch "Mutations (module basculé)"
    w_actions -> w_legacy "Mutations (module non basculé)"
    w_actions -> w_notify "E-mails après la réponse"
    w_routes -> w_auth "authorize() : intersite, rôle"
    w_routes -> w_switch "Fichiers (module basculé)"
    w_routes -> w_legacy "Fichiers (module non basculé)"
    w_auth -> w_switch "Compte via /api/identity/me (identity basculé)"
    w_auth -> w_legacy "Compte via Prisma (identity non basculé)"
    m_absence -> m_platform "sécurité, stockage, débit"
    m_absence -> m_calendar "API"
    m_absence -> m_referential "API"
    m_compliance -> m_platform "sécurité, stockage, débit"
    m_compliance -> m_calendar "API"
    m_compliance -> m_referential "API"
    m_documents -> m_platform "sécurité, stockage, débit"
    m_documents -> m_compliance "API"
    m_documents -> m_timesheet "API"
    m_gdpr -> m_platform "sécurité, stockage, débit"
    m_gdpr -> m_identity "API"
    m_gdpr -> m_referential "API"
    m_gdpr -> m_timesheet "API"
    m_gdpr -> m_audit "API"
    m_identity -> m_platform "sécurité, stockage, débit"
    m_notification -> m_platform "sécurité, stockage, débit"
    m_notification -> m_identity "API"
    m_notification -> m_calendar "API"
    m_notification -> m_referential "API"
    m_notification -> m_timesheet "API"
    m_referential -> m_platform "sécurité, stockage, débit"
    m_referential -> m_identity "API"
    m_referential -> m_calendar "API"
    m_reporting -> m_platform "sécurité, stockage, débit"
    m_reporting -> m_calendar "API"
    m_timesheet -> m_platform "sécurité, stockage, débit"
    m_timesheet -> m_calendar "API"
    m_timesheet -> m_referential "API"
    m_timesheet -> m_compliance "API"
    m_timesheet -> m_absence "API"
    web -> m_identity "Jeton Bearer" "HTTPS"
    web -> m_timesheet "REST" "HTTPS"
    web -> m_documents "Fichiers" "HTTPS"
    m_platform -> entra "JWKS" "HTTPS"
    m_platform -> files "Fichiers"
    m_timesheet -> db "SQL" "JDBC"
    m_audit -> db "AuditLog" "JDBC"
    m_notification -> smtp "E-mails" "SMTP"
    browser -> w_pages "Navigation" "HTTPS"
    browser -> w_actions "Formulaires" "POST"
    browser -> w_routes "Téléchargements" "HTTPS"
    w_switch -> api "REST, Bearer" "HTTPS"
    w_legacy -> db "SQL" "Prisma"
    w_auth -> entra "OIDC" "HTTPS"
    w_notify -> smtp "E-mails" "SMTP"
  }
  views {
    systemContext hub "Contexte" { include * autolayout lr }
    container hub "Conteneurs" { include * autolayout lr }
    component api "ComposantsAPI" { include * autolayout tb }
    component web "ComposantsWeb" { include * autolayout lr }
    styles {
      element "Person" { background #08427B color #ffffff shape Person }
      element "Software System" { background #1168BD color #ffffff }
      element "Container" { background #438DD5 color #ffffff }
      element "Component" { background #85BBF0 color #000000 }
      element "External" { background #999999 color #ffffff }
      element "Database" { shape Cylinder }
    }
  }
}
