"""Modèle C4 de Freelance Hub — source unique (« model as code »).

Les éléments et les relations sont déclarés une fois ; chaque vue en sélectionne une partie. Le script produit :
  - diagrams/c4-*.dot et .png (Graphviz, notation C4) ;
  - c4/workspace.dsl (Structurizr DSL, pour les outils C4 du marché) ;
  - 2.7-modele-c4.md (à partir de c4/2.7-modele-c4.template.md : catalogues générés).
Usage : python docs/architecture/c4/model.py   (puis md_to_pdf.py sur 2.7-modele-c4.md)
"""
from __future__ import annotations

import html
import re
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

HERE = Path(__file__).resolve().parent
ARCH = HERE.parent
DIAGRAMS = ARCH / "diagrams"

# ----------------------------------------------------------------------------------------------------------
# Notation C4 (couleurs de référence de c4model.com / Structurizr)
STYLE = {
    "person": dict(fill="#08427B", font="white", border="#073B6F"),
    "system": dict(fill="#1168BD", font="white", border="#0B4884"),
    "external_system": dict(fill="#999999", font="white", border="#8A8A8A"),
    "external_person": dict(fill="#686868", font="white", border="#5A5A5A"),
    "container": dict(fill="#438DD5", font="white", border="#3C7FC0"),
    "database": dict(fill="#438DD5", font="white", border="#3C7FC0"),
    "component": dict(fill="#85BBF0", font="#0B2545", border="#78A8D8"),
    "code": dict(fill="#F5F7FA", font="#1F2933", border="#9AA5B1"),
    "planned": dict(fill="#FFFFFF", font="#1F2933", border="#438DD5"),
    "node": dict(fill="#FFFFFF", font="#1F2933", border="#5F6B7A"),
}
TYPE_LABEL = {
    "person": "Personne", "external_person": "Personne externe", "system": "Système logiciel",
    "external_system": "Système externe", "container": "Conteneur", "database": "Conteneur : base de données",
    "component": "Composant", "code": "Code", "planned": "Conteneur (cible)", "node": "Infrastructure",
}


@dataclass
class El:
    id: str
    name: str
    kind: str
    desc: str
    tech: str = ""
    status: str = "Constaté"   # Constaté · Proposé · À décider
    source: str = ""           # preuve dans le dépôt
    parent: str | None = None  # conteneur parent (composants)


@dataclass
class Rel:
    src: str
    dst: str
    desc: str
    tech: str = ""
    status: str = "Constaté"
    dashed: bool = False


@dataclass
class View:
    key: str
    title: str
    level: str
    elements: list[str]
    boundaries: dict[str, list[str]] = field(default_factory=dict)   # libellé -> ids
    rankdir: str = "LR"
    rels: list[tuple[str, str]] | None = None                          # None = toutes les relations utiles
    extra_rels: list[Rel] = field(default_factory=list)                # relations propres à la vue
    size: str = ""
    compact: bool = False                                              # nom + type seulement (vues dynamiques)


E: dict[str, El] = {}
R: list[Rel] = []


def el(*args, **kw) -> El:
    e = El(*args, **kw)
    E[e.id] = e
    return e


def rel(*args, **kw) -> Rel:
    r = Rel(*args, **kw)
    R.append(r)
    return r


# ----------------------------------------------------------------------------------------------------------
# Niveau 1 — personnes et systèmes
el("freelance", "Freelance", "person", "Saisit et signe son CRA mensuel, dépose ses pièces justificatives, déclare ses absences.",
   source="design_handoff_freelance_cra/README.md")
el("manager", "Manager", "person", "Valide ou renvoie les CRA des missions dont il est responsable.", source="Role.MANAGER")
el("admin", "Admin / Achats", "person", "Tient le référentiel (freelances, missions, BC, contrats), contrôle tous les CRA.",
   source="Role.ADMIN")
el("finance", "Finance", "person", "Exporte les CRA du mois, vérifie les codes d'authenticité.", source="Role.FINANCE")
el("verifier", "Tiers vérificateur", "external_person",
   "Comptabilité ou client : vérifie un code imprimé sur un PDF, sans compte.", source="src/app/verify/[code]/page.tsx")
el("hub", "Freelance Hub", "system",
   "CRA mensuel, circuit de validation, PDF scellé avec code d'authenticité, référentiel, absences, pilotage.")
el("entra", "Microsoft Entra ID", "external_system",
   "Annuaire de l'entreprise : authentification OpenID Connect (tenant unique), jetons d'accès de l'API, jeton "
   "d'application du canal service.",
   tech="OpenID Connect, OAuth 2", source="src/auth.ts, ADR-0003, ADR-0025, ADR-0030")
el("smtp", "Relais SMTP", "external_system", "Envoi des e-mails (relances, décisions, absences, liaison de compte). "
   "Fournisseur à choisir (Q-04).",
   tech="SMTP + TLS", status="À décider", source="backend/…/notification/internal/Mailer.java")
el("erp", "ERP / SIRH / comptabilité", "external_system",
   "Hors périmètre : reçoit l'export Excel mensuel à la main (Q-12, Q-13).", tech="Fichier .xlsx", status="À décider")

# Niveau 2 — conteneurs
el("browser", "Navigateur", "container", "Pages rendues par Next.js ; copie hors ligne de la saisie (localStorage).",
   tech="HTML, React 19", source="src/components/cra")
el("web", "Application web", "container",
   "Interface : pages (App Router), Server Actions et routes de fichiers ; session Auth.js. Aucun accès aux données : "
   "chaque lecture et écriture passe par l'API, avec le jeton de l'utilisateur ou un jeton de service (ADR-0030).",
   tech="Node.js 24, Next.js 16, Auth.js v5", source="src/app, src/lib/backend, Dockerfile")
el("api", "API métier", "container",
   "Monolithe modulaire, seul propriétaire des données : 13 modules vérifiés. Serveur de ressources (jeton Bearer), "
   "API REST JSON, erreurs RFC 9457, scellement, documents PDF/Excel, e-mails, relances planifiées, journal d'audit.",
   tech="Java 21 (cible 25), Spring Boot 4.1, Spring Modulith 2.1", source="backend/, backend/Dockerfile")
el("db", "Base de données", "database",
   "Schéma unique : référentiel, CRA, audit, limites de débit, registre d'événements, verrous ShedLock. Verrous des "
   "CRA par triggers ; rôles fh_app, fh_rw, fh_retention.",
   tech="PostgreSQL 16", source="backend/src/main/resources/db/migration (V1–V17), backend/db/roles.sql")
el("files", "Stockage de fichiers", "database",
   "Signatures et pièces justificatives, clés aléatoires. Disque local aujourd'hui ; stockage objet en production (Q-23).",
   tech="Système de fichiers (STORAGE_DIR) → S3 / Azure Blob", status="Constaté (local) ; cible À décider",
   source="platform/FileStorage, platform/internal/LocalFileStorage")
el("ops", "Commandes d'exploitation", "container",
   "Le jar de l'API lancé avec un autre profil : migrations Flyway (profil migrate, rôle propriétaire) et purge RGPD "
   "mensuelle (profil retention, rôle fh_retention, simulation par défaut).",
   tech="Java 21, Spring Boot (profils migrate / retention)", source="backend/Dockerfile, backend/README.md, ADR-0031")

# Infrastructure (vues de déploiement uniquement)
el("proxy", "Terminaison TLS", "node", "TLS 1.2+, HSTS, en-têtes de sécurité, transmet X-Forwarded-For.",
   tech="Reverse proxy", status="Proposé")
el("vault", "Secrets", "node", "AUTH_SECRET, AUTH_CODE_SECRET et anciens secrets de vérification (10 ans, Q-06), secret Entra.",
   tech="Coffre de secrets", status="Proposé")

# Niveau 3 — composants de l'API (modules Spring Modulith)
MOD = {
    "identity": ("identity", "Compte relu en base à chaque requête, connexion Entra et de démo (ADR-0030), /api/identity/me, "
                 "déconnexion et révocation par le canal service. API Accounts.",
                 "identity/internal/SignIn.java"),
    "calendar": ("calendar", "Jours fériés par pays, jours ouvrés. API Holidays, BusinessCalendar.", "calendar/Holidays.java"),
    "referential": ("referential", "Freelances, missions, BC, contrats ; désactivation via identity. API Referential.",
                    "referential/Referential.java"),
    "absence": ("absence", "Absences déclarées, contrôles (120 j, rétroactivité 31 j), tableau. API Absences.",
                "absence/Absences.java"),
    "compliance": ("compliance", "Signature (PNG réencodé) et pièces justificatives contrôlées. API Signatures.",
                   "compliance/Signatures.java"),
    "timesheet": ("timesheet", "Saisie, verrou optimiste, soumission, décisions, file, scellement HMAC. API SealedTimesheets.",
                  "timesheet/SealedTimesheets.java"),
    "documents": ("documents", "PDF une page (PDFBox, Code 128), Excel (POI), export mensuel, vérification publique.",
                  "documents/internal/DocumentsController.java"),
    "audit": ("audit", "Écrit AuditLog dans la transaction de l'émetteur (Auditable, SecurityEvent) ; reçoit les événements "
              "de sécurité détectés par l'application web (canal service, liste fermée).",
              "audit/internal/AuditJournal.java"),
    "notification": ("notification", "E-mails après validation de la transaction (registre d'événements, reprise), "
                     "relances quotidiennes (ShedLock).", "notification/internal/MailListeners.java"),
    "reporting": ("reporting", "Tableau de bord et alertes sur des vues SQL en lecture seule (V13, V15).",
                  "reporting/internal/Dashboards.java"),
    "gdpr": ("gdpr", "Export RGPD composé des API des modules ; purge par commande d'exploitation (Purgeable, "
             "fh_retention, ADR-0031).", "gdpr/internal/RetentionPurge.java"),
    "platform": ("platform", "Sécurité (chaîne de filtres, JWT), erreurs RFC 9457, limites de débit, stockage, contrôles de démarrage.",
                 "platform/internal/SecurityConfig.java"),
    "shared": ("shared", "Types partagés (module ouvert) : CurrentUser, Role, ApiException, Auditable, Ids, Secrets.",
               "shared/"),
}
for key, (name, desc, src) in MOD.items():
    el(f"m_{key}", name, "component", desc, tech="Module Spring Modulith",
       source="backend/src/main/java/com/freelancehub/" + src, parent="api")

DEPS = {  # allowedDependencies réels (package-info.java), hors shared
    "absence": ["platform", "calendar", "referential"],
    "calendar": [],
    "compliance": ["platform", "calendar", "referential"],
    "documents": ["platform", "compliance", "timesheet"],
    "gdpr": ["platform", "identity", "referential", "timesheet", "audit", "absence", "compliance", "notification"],
    "identity": ["platform"],
    "notification": ["platform", "identity", "calendar", "referential", "timesheet", "absence"],
    "platform": [],
    "referential": ["platform", "identity", "calendar"],
    "reporting": ["platform", "calendar", "referential"],
    "timesheet": ["platform", "calendar", "referential", "compliance", "absence"],
    "audit": [],
}

# Niveau 3 — composants de l'application web
for cid, name, desc, tech, src in [
    ("w_pages", "Pages et mise en page", "Écrans par rôle (CRA, validation, référentiel, absences, pilotage, vérification).",
     "React Server Components", "src/app/(app), src/app/verify"),
    ("w_actions", "Server Actions", "16 mutations métier : autorisation d'abord (requireRole), entrée validée par Zod, "
     "appel de l'API, erreurs RFC 9457 traduites en messages.",
     "Next.js Server Actions", "src/app/(app)/**/actions.ts"),
    ("w_routes", "Routes de fichiers", "PDF, Excel, export mensuel, pièces, signature, export RGPD : refus intersite et "
     "rôle d'abord, puis relais de la réponse de l'API.",
     "Route Handlers", "src/app/api/**/route.ts, src/lib/documents"),
    ("w_auth", "Authentification et DAL", "Auth.js (Entra ID ; connexion de démo hors production), connexion et révocation "
     "par l'API (ADR-0030), session JWT révocable, compte relu par /api/identity/me.",
     "Auth.js v5", "src/auth.ts, src/lib/auth/"),
    ("w_client", "Client de l'API", "backend() et backendFile() : jeton de l'utilisateur (Entra renouvelé, ou local en "
     "développement), jeton de service pour /api/internal, adresse du client (X-Client-IP), erreurs RFC 9457.",
     "fetch, jose", "src/lib/backend/"),
    ("w_queries", "Lectures et règles d'affichage", "Lectures des pages par l'API ; calendrier, éditeur de CRA et statuts "
     "côté interface (aucune règle métier décisive).",
     "TypeScript", "src/lib/queries, src/lib/domain"),
]:
    el(cid, name, "component", desc, tech=tech, source=src, parent="web")

# Niveau 4 — code du scellement
for cid, name, desc, src in [
    ("c_api", "SealedTimesheets", "API publique : charger un CRA scellé dans le périmètre, vérifier un code (secret courant + anciens).",
     "timesheet/SealedTimesheets.java"),
    ("c_sealer", "Sealer", "Verrouille la ligne (FOR UPDATE), fige l'instantané, calcule et enregistre le code.",
     "timesheet/internal/Sealer.java"),
    ("c_content", "SealedContent", "Contenu couvert par l'empreinte : ordre des champs = format, identique au TypeScript.",
     "timesheet/internal/sealing/SealedContent.java"),
    ("c_json", "JsonStringify", "Sérialisation identique à JSON.stringify (échappements, surrogates).",
     "timesheet/internal/sealing/JsonStringify.java"),
    ("c_codes", "AuthCodes", "SHA-256 du contenu, HMAC-SHA256, base32 Crockford, CRA-MMAA-PO-clé ; comparaison à temps constant.",
     "timesheet/internal/sealing/AuthCodes.java"),
    ("c_storage", "FileStorage", "Lecture de l'image de signature pour son empreinte.", "platform/FileStorage.java"),
    ("c_golden", "Golden tests", "10 cas produits par l'implémentation TypeScript d'origine, figés depuis E8 ; recalcul des codes réels (4/4).",
     "test/…/SealingGoldenTest.java, RealCodesGoldenIT.java"),
]:
    el(cid, name, "code", desc, tech="Java", source="backend/src/main/java/com/freelancehub/" + src if not src.startswith("test") else "backend/src/" + src)

# ----------------------------------------------------------------------------------------------------------
# Relations
for p, d in [("freelance", "Saisit, signe et soumet ses CRA ; déclare ses absences"),
             ("manager", "Valide ou renvoie les CRA"), ("admin", "Gère le référentiel, contrôle les CRA"),
             ("finance", "Exporte et vérifie")]:
    rel(p, "hub", d, "HTTPS")
rel("verifier", "hub", "Vérifie un code imprimé", "HTTPS, page publique")
rel("hub", "entra", "Authentifie les utilisateurs", "OpenID Connect")
rel("hub", "smtp", "Envoie les e-mails", "SMTP + TLS")
rel("hub", "erp", "Export mensuel", "Fichier .xlsx", dashed=True)

for p in ["freelance", "manager", "admin", "finance"]:
    rel(p, "browser", "Utilise", "")
rel("verifier", "browser", "Ouvre /verify/{code}", "")
rel("browser", "web", "Pages, Server Actions, téléchargements", "HTTPS")
rel("web", "entra", "Connexion OIDC, jeton d'accès de l'API (portée dédiée) ; jeton d'application du canal service",
    "OpenID Connect, OAuth 2 (client credentials)")
rel("web", "api", "Toutes les lectures et écritures (jeton de l'utilisateur) ; connexion, révocation et événements "
    "de sécurité (canal service)", "HTTPS, JSON (réseau privé)")
rel("api", "entra", "Clés publiques de signature : jetons d'accès, d'identité et de service", "HTTPS (JWKS)")
rel("api", "db", "Lit et écrit ; registre d'événements ; verrous ShedLock", "SQL via JDBC, rôle fh_app")
rel("api", "files", "Lit et écrit signatures et pièces", "Fichiers / API objet")
rel("api", "smtp", "E-mails après validation de la transaction ; relances quotidiennes", "SMTP + STARTTLS")
rel("ops", "db", "Migrations Flyway ; purge mensuelle (simulation, puis --apply)", "SQL, rôle propriétaire / fh_retention")
rel("ops", "files", "Purge : fichiers expirés ou orphelins, après validation", "Fichiers")

# Composants web
rel("w_pages", "w_auth", "Session et rôle", "")
rel("w_pages", "w_queries", "Lectures de la page", "")
rel("w_queries", "w_client", "GET /api/…", "")
rel("w_actions", "w_auth", "requireRole() d'abord", "")
rel("w_actions", "w_client", "Mutations", "")
rel("w_routes", "w_auth", "authorize() : intersite, rôle", "")
rel("w_routes", "w_client", "Fichiers relayés", "")
rel("w_auth", "w_client", "Compte, connexion, révocation, événements de sécurité", "")

# Code du scellement
rel("c_api", "c_sealer", "Scelle à la volée les anciens CRA", "")
rel("c_api", "c_codes", "Vérifie un code", "")
rel("c_sealer", "c_content", "Construit le contenu figé", "")
rel("c_sealer", "c_storage", "Empreinte de la signature", "")
rel("c_sealer", "c_codes", "Calcule le code", "")
rel("c_content", "c_json", "canonicalJson()", "")
rel("c_golden", "c_content", "Compare à l'octet près", "", dashed=True)
rel("c_golden", "c_codes", "Recalcule les codes réels", "", dashed=True)


# ----------------------------------------------------------------------------------------------------------
# Rendu Graphviz
def label(e: El, show_tech=True, compact=False) -> str:
    st = STYLE.get(e.kind, STYLE["component"])
    name = html.escape(e.name)
    kind = TYPE_LABEL.get(e.kind, e.kind)
    tline = f"[{kind}{': ' + html.escape(e.tech) if (e.tech and show_tech) else ''}]"
    words, lines, cur = e.desc.split(), [], ""
    for w in words:
        if len(cur) + len(w) + 1 > 38:
            lines.append(cur)
            cur = w
        else:
            cur = f"{cur} {w}".strip()
    if cur:
        lines.append(cur)
    desc = "<BR/>".join(html.escape(l) for l in lines)
    if compact:
        return (f'<<FONT COLOR="{st["font"]}"><B>{name}</B><BR/><FONT POINT-SIZE="9">[{kind}]</FONT></FONT>>')
    status = "" if e.status == "Constaté" else f'<BR/><FONT POINT-SIZE="7.5"><I>{html.escape(e.status)}</I></FONT>'
    return (f'<<FONT COLOR="{st["font"]}"><B>{name}</B><BR/><FONT POINT-SIZE="8">{tline}</FONT><BR/>'
            f'<FONT POINT-SIZE="8.5">{desc}</FONT>{status}</FONT>>')


def node(e: El, compact=False) -> str:
    st = STYLE.get(e.kind, STYLE["component"])
    shape = "cylinder" if e.kind == "database" else "box"
    style = "rounded,filled" if e.kind != "database" else "filled"
    if e.status.startswith("Proposé"):
        style += ",dashed"
    width = "2.2" if e.kind in ("component", "code") else "2.5"
    return (f'  {e.id} [label={label(e, compact=compact)}, shape={shape}, style="{style}", fillcolor="{st["fill"]}", '
            f'color="{st["border"]}", penwidth=1.2, width={width}, margin="0.18,0.10"];')


def edge(r: Rel, big=False) -> str:
    text = html.escape(r.desc)
    if big:
        tech = f'<BR/><FONT POINT-SIZE="9">[{html.escape(r.tech)}]</FONT>' if r.tech else ""
        return f'  {r.src} -> {r.dst} [label=<<FONT POINT-SIZE="11">{text}</FONT>{tech}>];'
    tech = f'<BR/><FONT POINT-SIZE="7.5">[{html.escape(r.tech)}]</FONT>' if r.tech else ""
    style = "dashed" if (r.dashed or r.status != "Constaté") else "solid"
    return f'  {r.src} -> {r.dst} [label=<<FONT POINT-SIZE="8.5">{text}</FONT>{tech}>, style={style}];'


def render(view: View) -> Path:
    ids = list(dict.fromkeys(view.elements))
    lines = [f"// {view.title} — généré par docs/architecture/c4/model.py, ne pas modifier à la main",
             "digraph c4 {",
             f'  graph [rankdir={view.rankdir}, fontname="DejaVu Sans", fontsize=11, nodesep=0.45, ranksep=0.9, '
             f'pad=0.3, bgcolor="white", newrank=true{", size=" + chr(34) + view.size + chr(34) if view.size else ""}];',
             '  node [fontname="DejaVu Sans"];',
             '  edge [fontname="DejaVu Sans", color="#707070", fontcolor="#3E4C59", arrowsize=0.7];']
    in_boundary = {i for members in view.boundaries.values() for i in members}
    for n, (blabel, members) in enumerate(view.boundaries.items()):
        lines.append(f"  subgraph cluster_{n} {{")
        lines.append(f'    label=<<B>{html.escape(blabel)}</B>>; style="dashed,rounded"; color="#8A8A8A"; '
                     f'fontcolor="#3E4C59"; fontsize=10; labeljust=l;')
        for i in members:
            lines.append("  " + node(E[i], view.compact))
        lines.append("  }")
    for i in ids:
        if i not in in_boundary:
            lines.append(node(E[i], view.compact))
    present = set(ids)
    rels = [r for r in R if r.src in present and r.dst in present]
    if view.rels is not None:
        wanted = set(view.rels)
        rels = [r for r in rels if (r.src, r.dst) in wanted]
    for r in rels + view.extra_rels:
        lines.append(edge(r, big=view.compact))
    lines.append("}")
    dot = DIAGRAMS / f"c4-{view.key}.dot"
    png = DIAGRAMS / f"c4-{view.key}.png"
    dot.write_text("\n".join(lines) + "\n", encoding="utf-8")
    subprocess.run(["dot", "-Tpng", "-Gdpi=220", str(dot), "-o", str(png)], check=True)
    return png


PEOPLE = ["freelance", "manager", "admin", "finance"]

VIEWS = [
    View("1-contexte", "Contexte système", "Niveau 1", PEOPLE + ["verifier", "hub", "entra", "smtp", "erp"]),
    View("2-conteneurs", "Conteneurs", "Niveau 2",
         ["browser", "web", "api", "db", "files", "ops", "entra", "smtp"],
         boundaries={"Freelance Hub": ["browser", "web", "api", "db", "files", "ops"]}, rankdir="TB"),
    View("3-composants-api", "Composants de l'API métier (modules Spring Modulith)", "Niveau 3",
         [f"m_{k}" for k in MOD if k != "shared"] + ["web", "ops", "db", "files", "smtp", "entra"],
         boundaries={"API métier [Spring Boot 4.1, Spring Modulith 2.1]": [f"m_{k}" for k in MOD if k != "shared"]},
         rankdir="TB", rels=[],
         extra_rels=[Rel(f"m_{k}", f"m_{d}", "API" if d != "platform" else "sécurité, stockage, débit", "",
                         dashed=d == "platform") for k, ds in DEPS.items() for d in ds]
         + [Rel("web", "m_identity", "Connexion, compte, révocation", "HTTPS"), Rel("web", "m_timesheet", "REST", "HTTPS"),
            Rel("web", "m_documents", "Fichiers", "HTTPS"), Rel("web", "m_audit", "Événements de sécurité (service)", "HTTPS"),
            Rel("ops", "m_gdpr", "Profil retention", ""),
            Rel("m_platform", "entra", "JWKS", "HTTPS"), Rel("m_platform", "files", "Fichiers", ""),
            Rel("m_timesheet", "db", "SQL", "JDBC"), Rel("m_audit", "db", "AuditLog", "JDBC"),
            Rel("m_notification", "smtp", "E-mails", "SMTP")],
         size="11,9"),
    View("4-composants-web", "Composants de l'application web (Next.js)", "Niveau 3",
         ["browser", "w_pages", "w_actions", "w_routes", "w_auth", "w_client", "w_queries", "api", "entra"],
         boundaries={"Application web [Next.js 16]": ["w_pages", "w_actions", "w_routes", "w_auth", "w_client",
                                                      "w_queries"]}, rankdir="TB",
         extra_rels=[Rel("browser", "w_pages", "Navigation", "HTTPS"), Rel("browser", "w_actions", "Formulaires", "POST"),
                     Rel("browser", "w_routes", "Téléchargements", "HTTPS"),
                     Rel("w_client", "api", "REST, Bearer (utilisateur ou service)", "HTTPS"),
                     Rel("w_auth", "entra", "OIDC ; client credentials", "HTTPS")]),
    View("5-code-scellement", "Code — scellement et code d'authenticité", "Niveau 4",
         ["c_api", "c_sealer", "c_content", "c_json", "c_codes", "c_storage", "c_golden"], rankdir="TB"),
]


def steps(*items):
    return [Rel(a, b, f"{n}. {d}", t) for n, (a, b, d, t) in enumerate(items, start=1)]


VIEWS += [
    View("6-dyn-soumission", "Dynamique — soumission d'un CRA", "Dynamique",
         ["freelance", "browser", "web", "api", "db", "smtp"], rels=[], rankdir="TB", compact=True,
         extra_rels=steps(
             ("freelance", "browser", "Clique « Soumettre le CRA »", ""),
             ("browser", "web", "Server Action submitTimesheet (poId, mois, version)", "HTTPS POST"),
             ("web", "api", "POST /api/timesheets/submit, jeton Bearer, version attendue", "HTTPS, JSON"),
             ("api", "db", "Verrou de la ligne, contrôles, gel des taux et totaux, statut SUBMITTED", "JDBC, transaction"),
             ("api", "db", "Scellement (instantané, empreinte, code HMAC), AuditLog et publication de "
              "l'événement, même transaction", "JDBC"),
             ("api", "web", "200, ETag", "JSON"),
             ("web", "browser", "Nouvel état du CRA (revalidation)", "HTML/RSC"),
             ("api", "smtp", "Après validation : e-mail au manager (écouteur notification, reprise si échec)", "SMTP"))),
    View("7-dyn-verification", "Dynamique — vérification publique d'un code", "Dynamique",
         ["verifier", "browser", "web", "api", "db"], rels=[], rankdir="TB", compact=True,
         extra_rels=steps(
             ("verifier", "browser", "Saisit ou scanne le code imprimé", ""),
             ("browser", "web", "GET /verify/{code}", "HTTPS"),
             ("web", "api", "GET /api/verify/{code}, IP du visiteur (X-Client-IP), sans jeton", "HTTPS"),
             ("api", "db", "Limite 30/min par IP ; format validé ; CRA par authCode ou submittedCode", "JDBC"),
             ("api", "api", "Recalcul du code (secret courant puis anciens), comparaison à temps constant", ""),
             ("api", "web", "Statut (actuel / remplacé), intégrité, champs affichés", "JSON"),
             ("web", "browser", "« Document authentique » ou « version remplacée »", "HTML"))),
    View("8-dyn-authentification", "Dynamique — connexion et appel authentifié (ADR-0025, ADR-0030)", "Dynamique",
         ["freelance", "browser", "web", "entra", "api", "db"], rels=[], rankdir="TB", compact=True,
         extra_rels=steps(
             ("freelance", "browser", "Ouvre l'application", ""),
             ("browser", "web", "/login → connexion Entra", "HTTPS"),
             ("web", "entra", "Autorisation OIDC (openid, offline_access, portée de l'API) ; jetons", "OpenID Connect"),
             ("web", "api", "POST /api/identity/sign-in/entra : jeton d'accès (Bearer) et jeton d'identité", "HTTPS"),
             ("api", "entra", "Clés de signature (en cache) : les deux jetons vérifiés", "JWKS"),
             ("api", "db", "Compte par oid, ou liaison unique par e-mail ; LOGIN journalisé", "JDBC"),
             ("api", "web", "Identifiant et version de session", "JSON"),
             ("web", "browser", "Cookie de session chiffré (jetons jamais exposés)", "Set-Cookie HttpOnly"),
             ("browser", "web", "Requête suivante", "HTTPS"),
             ("web", "api", "Appel REST avec le jeton d'accès de l'utilisateur (renouvelé si expiré)", "HTTPS, Bearer"),
             ("api", "db", "Compte relu : actif, rôle, version de session", "JDBC"))),
]


# ----------------------------------------------------------------------------------------------------------
# Déploiement (rendu dédié : nœuds imbriqués)
def deployment(key: str, title: str, tree: list, links: list[tuple[str, str, str]], rankdir: str = "LR") -> None:
    out = [f"// {title} — généré par docs/architecture/c4/model.py", "digraph deploy {",
           f'  graph [rankdir={rankdir}, fontname="DejaVu Sans", fontsize=11, nodesep=0.4, ranksep=0.7, pad=0.3, compound=true];',
           '  node [fontname="DejaVu Sans"]; edge [fontname="DejaVu Sans", color="#707070", fontcolor="#3E4C59", arrowsize=0.7];']
    counter = [0]

    def emit(items, indent="  "):
        for it in items:
            if isinstance(it, dict):
                counter[0] += 1
                out.append(f"{indent}subgraph cluster_d{counter[0]} {{")
                out.append(f'{indent}  label=<<B>{html.escape(it["name"])}</B><BR/><FONT POINT-SIZE="8">'
                           f'[Nœud : {html.escape(it["tech"])}]</FONT>>; style="rounded"; color="#5F6B7A"; '
                           f'fontcolor="#1F2933"; fontsize=10; labeljust=l;')
                emit(it["children"], indent + "  ")
                out.append(f"{indent}}}")
            else:
                nid, cid, extra = it
                e = E[cid]
                st = STYLE.get(e.kind, STYLE["container"])
                shape = "cylinder" if e.kind == "database" else "box"
                style = "filled" if e.kind == "database" else "rounded,filled"
                lab = (f'<<FONT COLOR="{st["font"]}"><B>{html.escape(e.name)}</B><BR/><FONT POINT-SIZE="8">'
                       f'[{TYPE_LABEL.get(e.kind, e.kind)}: {html.escape(e.tech)}]</FONT>'
                       + (f'<BR/><FONT POINT-SIZE="8">{html.escape(extra)}</FONT>' if extra else "") + "</FONT>>")
                out.append(f'{indent}{nid} [label={lab}, shape={shape}, style="{style}", fillcolor="{st["fill"]}", '
                           f'color="{st["border"]}", margin="0.15,0.08"];')

    emit(tree)
    for a, b, t in links:
        out.append(f'  {a} -> {b} [label=<<FONT POINT-SIZE="8">{html.escape(t)}</FONT>>];')
    out.append("}")
    dot = DIAGRAMS / f"c4-{key}.dot"
    dot.write_text("\n".join(out) + "\n", encoding="utf-8")
    subprocess.run(["dot", "-Tpng", "-Gdpi=220", str(dot), "-o", str(DIAGRAMS / f"c4-{key}.png")], check=True)


def deployments():
    deployment("9-deploiement-production", "Déploiement — production (proposé, Q-04)", [
        {"name": "Poste utilisateur", "tech": "Navigateur récent (ENF-UTIL-05)", "children": [("p_browser", "browser", "")]},
        {"name": "Hébergement UE (région à décider, Q-04 / Q-15)", "tech": "Cloud, réseau privé", "children": [
            {"name": "Frontal HTTPS", "tech": "Reverse proxy / passerelle", "children": [("p_proxy", "proxy", "")]},
            {"name": "Pool web", "tech": "Conteneurs, 2 instances", "children": [("p_web", "web", "image standalone ~220 Mo, port 3000")]},
            {"name": "Pool API (réseau privé uniquement)", "tech": "Conteneurs, 2 instances", "children": [("p_api", "api", "JVM, port 8080, sondes /actuator/health")]},
            {"name": "PostgreSQL managé", "tech": "PITR, RPO 15 min (ENF-CONT-01)", "children": [("p_db", "db", "rôles fh_app / fh_retention / propriétaire")]},
            {"name": "Stockage objet", "tech": "Versionné, chiffré (Q-23)", "children": [("p_files", "files", "")]},
            {"name": "Coffre de secrets", "tech": "Service managé", "children": [("p_vault", "vault", "")]},
            {"name": "Tâches d'exploitation", "tech": "Jobs ponctuels, image de l'API", "children": [("p_ops", "ops", "profil migrate ; profil retention (mensuel)")]},
        ]},
        {"name": "Microsoft", "tech": "SaaS", "children": [("p_entra", "entra", "")]},
        {"name": "Fournisseur e-mail", "tech": "SaaS (Q-04)", "children": [("p_smtp", "smtp", "")]},
    ], [("p_browser", "p_proxy", "HTTPS 443"), ("p_proxy", "p_web", "HTTP privé"), ("p_web", "p_vault", "secrets au démarrage"),
        ("p_api", "p_vault", "secrets au démarrage"), ("p_web", "p_api", "HTTPS privé + Bearer"),
        ("p_api", "p_db", "TLS 5432, sslmode=verify-full"), ("p_api", "p_files", "HTTPS"),
        ("p_web", "p_entra", "OIDC ; client credentials"), ("p_api", "p_entra", "JWKS"), ("p_api", "p_smtp", "SMTP TLS"),
        ("p_ops", "p_db", "TLS 5432"), ("p_ops", "p_files", "purge")], rankdir="TB")
    deployment("10-deploiement-developpement", "Déploiement — poste de développement et e2e", [
        {"name": "Poste de développement", "tech": "Linux, Docker", "children": [
            {"name": "Docker", "tech": "docker compose", "children": [("d_db", "db", "freelance-hub-db, 127.0.0.1:5433 ; bases freelancehub, _demo, _e2e")]},
            {"name": "Node.js 24", "tech": "next dev", "children": [("d_web", "web", "port 3000 (3300 en e2e) ; connexion de démo ; aucune URL de base")]},
            {"name": "JDK 21", "tech": "mvn spring-boot:run / java -jar", "children": [("d_api", "api", "port 8080 (8181 en e2e) ; jeton local HS256 ; profils migrate et retention")]},
            {"name": "Système de fichiers", "tech": "STORAGE_DIR", "children": [("d_files", "files", "")]},
        ]},
    ], [("d_web", "d_api", "HTTP + jeton local"), ("d_api", "d_db", "JDBC"), ("d_api", "d_files", "fichiers")], rankdir="TB")


# ----------------------------------------------------------------------------------------------------------
# Structurizr DSL
def dsl() -> str:
    def q(s):
        return '"' + s.replace('"', "'") + '"'

    out = ['workspace "Freelance Hub" "Modèle C4 — généré par docs/architecture/c4/model.py" {', "  model {"]
    for e in E.values():
        if e.kind in ("person", "external_person"):
            out.append(f"    {e.id} = person {q(e.name)} {q(e.desc)}" + (' { tags "External" }' if e.kind == "external_person" else ""))
    for e in E.values():
        if e.kind == "external_system":
            out.append(f'    {e.id} = softwareSystem {q(e.name)} {q(e.desc)} {{ tags "External" }}')
    out.append(f'    hub = softwareSystem {q(E["hub"].name)} {q(E["hub"].desc)} {{')
    for e in E.values():
        if e.kind in ("container", "database"):
            tag = ' tags "Database"' if e.kind == "database" else ""
            body = []
            for c in E.values():
                if c.parent == e.id and c.kind == "component":
                    body.append(f"        {c.id} = component {q(c.name)} {q(c.desc)} {q(c.tech)}")
            if body:
                out.append(f"      {e.id} = container {q(e.name)} {q(e.desc)} {q(e.tech)} {{")
                if tag:
                    out.append(f"       {tag}")
                out.extend(body)
                out.append("      }")
            else:
                out.append(f"      {e.id} = container {q(e.name)} {q(e.desc)} {q(e.tech)}" + (f" {{{tag} }}" if tag else ""))
    out.append("    }")
    seen = set()
    for r in R + [r for v in VIEWS for r in v.extra_rels]:
        if r.src not in E or r.dst not in E or r.src == r.dst:
            continue
        if E[r.src].kind in ("code", "node") or E[r.dst].kind in ("code", "node") or r.desc[:1].isdigit():
            continue
        key = (r.src, r.dst, r.desc)
        if key in seen:
            continue
        seen.add(key)
        out.append(f"    {r.src} -> {r.dst} {q(r.desc)}" + (f" {q(r.tech)}" if r.tech else ""))
    out += ["  }", "  views {",
            '    systemContext hub "Contexte" { include * autolayout lr }',
            '    container hub "Conteneurs" { include * autolayout lr }',
            '    component api "ComposantsAPI" { include * autolayout tb }',
            '    component web "ComposantsWeb" { include * autolayout lr }',
            "    styles {",
            '      element "Person" { background #08427B color #ffffff shape Person }',
            '      element "Software System" { background #1168BD color #ffffff }',
            '      element "Container" { background #438DD5 color #ffffff }',
            '      element "Component" { background #85BBF0 color #000000 }',
            '      element "External" { background #999999 color #ffffff }',
            '      element "Database" { shape Cylinder }',
            "    }", "  }", "}"]
    return "\n".join(out) + "\n"


# ----------------------------------------------------------------------------------------------------------
# Catalogues pour le document
def cell(s: str) -> str:
    return s.replace("|", "\\|")


def catalogue(kinds: tuple[str, ...], parent: str | None = None) -> str:
    rows = ["| Élément | Type | Technologie | Responsabilité | Statut | Source |", "|---|---|---|---|---|---|"]
    for e in E.values():
        if e.kind in kinds and (parent is None or e.parent == parent):
            src = f"`{e.source}`" if e.source else "—"
            rows.append(f"| **{cell(e.name)}** | {TYPE_LABEL.get(e.kind, e.kind)} | {cell(e.tech) or '—'} | {cell(e.desc)} | "
                        f"{cell(e.status)} | {cell(src)} |")
    return "\n".join(rows)


def relations(ids: set[str]) -> str:
    rows = ["| De | Vers | Objet | Protocole / technologie | Statut |", "|---|---|---|---|---|"]
    for r in R:
        if r.src in ids and r.dst in ids:
            rows.append(f"| {cell(E[r.src].name)} | {cell(E[r.dst].name)} | {cell(r.desc)} | {cell(r.tech) or '—'} | {r.status} |")
    return "\n".join(rows)


def module_matrix() -> str:
    mods = [k for k in MOD if k not in ("shared",)]
    head = "| Module ↓ utilise → | " + " | ".join(mods) + " |"
    rows = [head, "|" + "---|" * (len(mods) + 1)]
    for m in mods:
        rows.append(f"| **{m}** | " + " | ".join("●" if d in DEPS.get(m, []) else ("–" if d == m else "") for d in mods) + " |")
    return "\n".join(rows)


def main():
    DIAGRAMS.mkdir(exist_ok=True)
    for v in VIEWS:
        render(v)
    deployments()
    (HERE / "workspace.dsl").write_text(dsl(), encoding="utf-8")
    tpl = (HERE / "2.7-modele-c4.template.md").read_text(encoding="utf-8")
    l1 = {"freelance", "manager", "admin", "finance", "verifier", "hub", "entra", "smtp", "erp"}
    l2 = {"browser", "web", "api", "db", "files", "ops", "entra", "smtp"} | set(PEOPLE) | {"verifier"}
    blocks = {
        "CATALOGUE_L1": catalogue(("person", "external_person", "system", "external_system")),
        "RELATIONS_L1": relations(l1),
        "CATALOGUE_L2": catalogue(("container", "database")),
        "RELATIONS_L2": relations(l2 - {"freelance", "manager", "admin", "finance", "verifier"}),
        "CATALOGUE_API": catalogue(("component",), parent="api"),
        "MATRIX_API": module_matrix(),
        "CATALOGUE_WEB": catalogue(("component",), parent="web"),
        "CATALOGUE_CODE": catalogue(("code",)),
        "COUNTS": f"{sum(e.kind in ('person','external_person') for e in E.values())} personnes, "
                  f"{sum(e.kind in ('system','external_system') for e in E.values())} systèmes, "
                  f"{sum(e.kind in ('container','database') for e in E.values())} conteneurs, "
                  f"{sum(e.kind == 'component' for e in E.values())} composants, "
                  f"{sum(e.kind == 'code' for e in E.values())} éléments de code, "
                  f"{len(R) + sum(len(v.extra_rels) for v in VIEWS)} relations",
    }
    out = re.sub(r"<!--\s*([A-Z0-9_]+)\s*-->", lambda m: blocks[m.group(1)], tpl)
    (ARCH / "2.7-modele-c4.md").write_text(out, encoding="utf-8")
    print("vues :", len(VIEWS), "| éléments :", len(E), "| relations :", len(R))


if __name__ == "__main__":
    main()
