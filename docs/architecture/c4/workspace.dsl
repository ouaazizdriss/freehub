workspace "Freelance Hub" "Modèle C4 — généré par docs/architecture/c4/model.py" {
  model {
    freelance = person "Freelance" "Saisit et signe son CRA mensuel, dépose ses pièces justificatives, déclare ses absences."
    manager = person "Manager" "Valide ou renvoie les CRA des missions dont il est responsable."
    admin = person "Admin / Achats" "Tient le référentiel (freelances, missions, BC, contrats), contrôle tous les CRA."
    finance = person "Finance" "Exporte les CRA du mois, vérifie les codes d'authenticité."
    verifier = person "Tiers vérificateur" "Comptabilité ou client : vérifie un code imprimé sur un PDF, sans compte." { tags "External" }
    entra = softwareSystem "Microsoft Entra ID" "Annuaire de l'entreprise : authentification OpenID Connect (tenant unique), jetons d'accès de l'API, jeton d'application du canal service." { tags "External" }
    smtp = softwareSystem "Relais SMTP" "Envoi des e-mails (relances, décisions, absences, liaison de compte). Fournisseur à choisir (Q-04)." { tags "External" }
    erp = softwareSystem "ERP / SIRH / comptabilité" "Hors périmètre : reçoit l'export Excel mensuel à la main (Q-12, Q-13)." { tags "External" }
    hub = softwareSystem "Freelance Hub" "CRA mensuel, circuit de validation, PDF scellé avec code d'authenticité, référentiel, absences, pilotage." {
      browser = container "Navigateur" "Pages rendues par Next.js ; copie hors ligne de la saisie (localStorage)." "HTML, React 19"
      web = container "Application web" "Interface : pages (App Router), Server Actions et routes de fichiers ; session Auth.js. Aucun accès aux données : chaque lecture et écriture passe par l'API, avec le jeton de l'utilisateur ou un jeton de service (ADR-0030)." "Node.js 24, Next.js 16, Auth.js v5" {
        w_pages = component "Pages et mise en page" "Écrans par rôle (CRA, validation, référentiel, absences, pilotage, vérification)." "React Server Components"
        w_actions = component "Server Actions" "16 mutations métier : autorisation d'abord (requireRole), entrée validée par Zod, appel de l'API, erreurs RFC 9457 traduites en messages." "Next.js Server Actions"
        w_routes = component "Routes de fichiers" "PDF, Excel, export mensuel, pièces, signature, export RGPD : refus intersite et rôle d'abord, puis relais de la réponse de l'API." "Route Handlers"
        w_auth = component "Authentification et DAL" "Auth.js (Entra ID ; connexion de démo hors production), connexion et révocation par l'API (ADR-0030), session JWT révocable, compte relu par /api/identity/me." "Auth.js v5"
        w_client = component "Client de l'API" "backend() et backendFile() : jeton de l'utilisateur (Entra renouvelé, ou local en développement), jeton de service pour /api/internal, adresse du client (X-Client-IP), erreurs RFC 9457." "fetch, jose"
        w_queries = component "Lectures et règles d'affichage" "Lectures des pages par l'API ; calendrier, éditeur de CRA et statuts côté interface (aucune règle métier décisive)." "TypeScript"
      }
      api = container "API métier" "Monolithe modulaire, seul propriétaire des données : 13 modules vérifiés. Serveur de ressources (jeton Bearer), API REST JSON, erreurs RFC 9457, scellement, documents PDF/Excel, e-mails, relances planifiées, journal d'audit." "Java 21 (cible 25), Spring Boot 4.1, Spring Modulith 2.1" {
        m_identity = component "identity" "Compte relu en base à chaque requête, connexion Entra et de démo (ADR-0030), /api/identity/me, déconnexion et révocation par le canal service. API Accounts." "Module Spring Modulith"
        m_calendar = component "calendar" "Jours fériés par pays, jours ouvrés. API Holidays, BusinessCalendar." "Module Spring Modulith"
        m_referential = component "referential" "Freelances, missions, BC, contrats ; désactivation via identity. API Referential." "Module Spring Modulith"
        m_absence = component "absence" "Absences déclarées, contrôles (120 j, rétroactivité 31 j), tableau. API Absences." "Module Spring Modulith"
        m_compliance = component "compliance" "Signature (PNG réencodé) et pièces justificatives contrôlées. API Signatures." "Module Spring Modulith"
        m_timesheet = component "timesheet" "Saisie, verrou optimiste, soumission, décisions, file, scellement HMAC. API SealedTimesheets." "Module Spring Modulith"
        m_documents = component "documents" "PDF une page (PDFBox, Code 128), Excel (POI), export mensuel, vérification publique." "Module Spring Modulith"
        m_audit = component "audit" "Écrit AuditLog dans la transaction de l'émetteur (Auditable, SecurityEvent) ; reçoit les événements de sécurité détectés par l'application web (canal service, liste fermée)." "Module Spring Modulith"
        m_notification = component "notification" "E-mails après validation de la transaction (registre d'événements, reprise), relances quotidiennes (ShedLock)." "Module Spring Modulith"
        m_reporting = component "reporting" "Tableau de bord et alertes sur des vues SQL en lecture seule (V13, V15)." "Module Spring Modulith"
        m_gdpr = component "gdpr" "Export RGPD composé des API des modules ; purge par commande d'exploitation (Purgeable, fh_retention, ADR-0031)." "Module Spring Modulith"
        m_platform = component "platform" "Sécurité (chaîne de filtres, JWT), erreurs RFC 9457, limites de débit, stockage, contrôles de démarrage." "Module Spring Modulith"
        m_shared = component "shared" "Types partagés (module ouvert) : CurrentUser, Role, ApiException, Auditable, Ids, Secrets." "Module Spring Modulith"
      }
      db = container "Base de données" "Schéma unique : référentiel, CRA, audit, limites de débit, registre d'événements, verrous ShedLock. Verrous des CRA par triggers ; rôles fh_app, fh_rw, fh_retention." "PostgreSQL 16" { tags "Database" }
      files = container "Stockage de fichiers" "Signatures et pièces justificatives, clés aléatoires. Disque local aujourd'hui ; stockage objet en production (Q-23)." "Système de fichiers (STORAGE_DIR) → S3 / Azure Blob" { tags "Database" }
      ops = container "Commandes d'exploitation" "Le jar de l'API lancé avec un autre profil : migrations Flyway (profil migrate, rôle propriétaire) et purge RGPD mensuelle (profil retention, rôle fh_retention, simulation par défaut)." "Java 21, Spring Boot (profils migrate / retention)"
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
    web -> entra "Connexion OIDC, jeton d'accès de l'API (portée dédiée) ; jeton d'application du canal service" "OpenID Connect, OAuth 2 (client credentials)"
    web -> api "Toutes les lectures et écritures (jeton de l'utilisateur) ; connexion, révocation et événements de sécurité (canal service)" "HTTPS, JSON (réseau privé)"
    api -> entra "Clés publiques de signature : jetons d'accès, d'identité et de service" "HTTPS (JWKS)"
    api -> db "Lit et écrit ; registre d'événements ; verrous ShedLock" "SQL via JDBC, rôle fh_app"
    api -> files "Lit et écrit signatures et pièces" "Fichiers / API objet"
    api -> smtp "E-mails après validation de la transaction ; relances quotidiennes" "SMTP + STARTTLS"
    ops -> db "Migrations Flyway ; purge mensuelle (simulation, puis --apply)" "SQL, rôle propriétaire / fh_retention"
    ops -> files "Purge : fichiers expirés ou orphelins, après validation" "Fichiers"
    w_pages -> w_auth "Session et rôle"
    w_pages -> w_queries "Lectures de la page"
    w_queries -> w_client "GET /api/…"
    w_actions -> w_auth "requireRole() d'abord"
    w_actions -> w_client "Mutations"
    w_routes -> w_auth "authorize() : intersite, rôle"
    w_routes -> w_client "Fichiers relayés"
    w_auth -> w_client "Compte, connexion, révocation, événements de sécurité"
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
    m_gdpr -> m_absence "API"
    m_gdpr -> m_compliance "API"
    m_gdpr -> m_notification "API"
    m_identity -> m_platform "sécurité, stockage, débit"
    m_notification -> m_platform "sécurité, stockage, débit"
    m_notification -> m_identity "API"
    m_notification -> m_calendar "API"
    m_notification -> m_referential "API"
    m_notification -> m_timesheet "API"
    m_notification -> m_absence "API"
    m_referential -> m_platform "sécurité, stockage, débit"
    m_referential -> m_identity "API"
    m_referential -> m_calendar "API"
    m_reporting -> m_platform "sécurité, stockage, débit"
    m_reporting -> m_calendar "API"
    m_reporting -> m_referential "API"
    m_timesheet -> m_platform "sécurité, stockage, débit"
    m_timesheet -> m_calendar "API"
    m_timesheet -> m_referential "API"
    m_timesheet -> m_compliance "API"
    m_timesheet -> m_absence "API"
    web -> m_identity "Connexion, compte, révocation" "HTTPS"
    web -> m_timesheet "REST" "HTTPS"
    web -> m_documents "Fichiers" "HTTPS"
    web -> m_audit "Événements de sécurité (service)" "HTTPS"
    ops -> m_gdpr "Profil retention"
    m_platform -> entra "JWKS" "HTTPS"
    m_platform -> files "Fichiers"
    m_timesheet -> db "SQL" "JDBC"
    m_audit -> db "AuditLog" "JDBC"
    m_notification -> smtp "E-mails" "SMTP"
    browser -> w_pages "Navigation" "HTTPS"
    browser -> w_actions "Formulaires" "POST"
    browser -> w_routes "Téléchargements" "HTTPS"
    w_client -> api "REST, Bearer (utilisateur ou service)" "HTTPS"
    w_auth -> entra "OIDC ; client credentials" "HTTPS"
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
