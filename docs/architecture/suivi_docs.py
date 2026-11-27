import sys

EDITION = "27 novembre 2026"  # date de cette édition du suivi
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4, landscape
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import (KeepTogether, Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle)

F = "/usr/share/fonts/truetype/dejavu/"
pdfmetrics.registerFont(TTFont("DV", F + "DejaVuSans.ttf"))
pdfmetrics.registerFont(TTFont("DVB", F + "DejaVuSans-Bold.ttf"))
pdfmetrics.registerFont(TTFont("DVI", F + "DejaVuSans-Oblique.ttf"))
from reportlab.lib.fonts import addMapping
addMapping("DV", 0, 0, "DV"); addMapping("DV", 1, 0, "DVB"); addMapping("DV", 0, 1, "DVI"); addMapping("DV", 1, 1, "DVB")

INK = colors.HexColor("#1f2933")
MUTED = colors.HexColor("#5f6b7a")
LINE = colors.HexColor("#d5dae1")
HEAD = colors.HexColor("#243b53")
STATUS = {
    "Existant": (colors.HexColor("#e3f4e8"), colors.HexColor("#1e6b3a")),
    "Partiel": (colors.HexColor("#fdf1d8"), colors.HexColor("#8a5a00")),
    "Absent": (colors.HexColor("#fbe4e4"), colors.HexColor("#9b1c1c")),
}

base = ParagraphStyle("b", fontName="DV", fontSize=8, leading=10.2, textColor=INK)
small = ParagraphStyle("s", parent=base, fontSize=7.4, leading=9.4)
title = ParagraphStyle("t", parent=base, fontName="DVB", fontSize=19, leading=23)
sub = ParagraphStyle("st", parent=base, fontSize=9.5, leading=13, textColor=MUTED)
h2 = ParagraphStyle("h2", parent=base, fontName="DVB", fontSize=11.5, leading=15, spaceBefore=8, spaceAfter=4, textColor=HEAD)
body = ParagraphStyle("body", parent=base, fontSize=9, leading=12.5)
hcell = ParagraphStyle("hc", parent=base, fontName="DVB", fontSize=7.2, leading=9.4, textColor=colors.white)

# (id, document, contenu, état, détail de l'état, priorité)
SECTIONS = [
    ("1. Cadrage", [
        ("Dossier d'exigences non fonctionnelles", "Volumétrie (utilisateurs, CRA par mois), disponibilité, temps de réponse, RPO/RTO, durées de conservation", "Absent", "Chiffres supposés, jamais écrits", "P1"),
        ("Contexte et contraintes", "Parties prenantes, systèmes voisins (Entra ID, SMTP, futur ERP ou paie), hébergement, budget, compétences de l'équipe", "Absent", "La question des compétences (Java ou TypeScript) a manqué au départ", "P1"),
        ("Glossaire métier", "CRA, bon de commande, demi-journée, scellement, astreinte…", "Partiel", "Dispersé dans le code et le README du design", "P3"),
    ]),
    ("2. Architecture", [
        ("Document d'architecture logicielle (arc42 / C4)", "Contexte (C4 niv. 1), conteneurs (niv. 2), composants (niv. 3), vues d'exécution et de déploiement", "Partiel", "Page « Freelance Hub Architecture » : existant seulement, non versionnée dans le dépôt", "P2"),
        ("Registre des décisions d'architecture (ADR)", "Un fichier par décision : contexte, choix, alternatives écartées, conséquences", "Partiel", "D1–D14 dans le blueprint Modulith, pas dans docs/adr/ ; rien sur les choix d'origine (Next.js, Prisma, Auth.js)", "P1"),
        ("Modèle de données", "Diagramme entité-relation, propriétaire de chaque table, règles d'intégrité, triggers de verrouillage", "Partiel", "schema.prisma commenté ; pas de diagramme ni de propriété par module", "P2"),
        ("Contrats d'API", "OpenAPI des endpoints, formats d'erreur, versionnement", "Absent", "Prévu par D12 (springdoc)", "P2"),
        ("Catalogue des événements", "Événements entre modules : charge utile, émetteur, écouteurs, garanties de livraison", "Partiel", "Esquissé dans le blueprint", "P2"),
        ("Plan de migration Next.js vers Spring Modulith", "Étapes, critères de parité, bascule et retour arrière, coexistence sur la même base", "Partiel", "Gantt et risques dans le blueprint ; bascule et retour arrière manquants", "P1"),
        ("Modèle C4 détaillé", "Contexte, conteneurs, composants, code du scellement, vues dynamiques et de déploiement, généré depuis un modèle unique (Structurizr DSL)", "Absent", "Ajouté au plan le 19 nov. 2026 ; complète le document 2.1", "P2"),
    ]),
    ("3. Sécurité et conformité", [
        ("Modèle de menaces (STRIDE)", "Actifs, frontières de confiance, menaces, contre-mesures", "Partiel", "Implicite dans security/AUDIT_REPORT.md (SEC-01 à SEC-19)", "P2"),
        ("Politique de sécurité applicative", "Règles imposées (12 invariants du CLAUDE.md), gestion et rotation des secrets", "Existant", "docs/SECURITE.md + invariants du CLAUDE.md", "–"),
        ("Matrice des habilitations", "Rôles × actions × périmètre (Freelance, Manager, Admin, Finance)", "Absent", "Règles présentes dans le code seulement (timesheetScope, requireRole)", "P1"),
        ("Registre de traitement et analyse d'impact RGPD", "Données personnelles, finalités, durées, base légale", "Partiel", "docs/RGPD.md ; validation du DPO en attente", "P2"),
        ("Rapport d'audit de sécurité", "Constats, corrections, risques résiduels", "Existant", "security/AUDIT_REPORT.md, docs/rapport-securite.pdf", "–"),
    ]),
    ("4. Qualité et tests", [
        ("Stratégie de test", "Pyramide (unitaires, modules, e2e), golden tests, données de test, critères de sortie", "Partiel", "Pyramide décrite dans le blueprint ; pas de document projet", "P2"),
        ("Cahier de recette", "Scénarios fonctionnels à valider avec le métier", "Existant", "docs/RECETTE.md", "–"),
        ("Exigences de performance", "Scénarios de charge (clôture de fin de mois, export mensuel)", "Absent", "–", "P3"),
    ]),
    ("5. Exploitation", [
        ("Architecture de déploiement", "Environnements, réseau, TLS, rôles PostgreSQL, sauvegardes", "Partiel", "Dockerfile, docker-compose.yml, prisma/roles.sql ; pas de vue d'ensemble", "P2"),
        ("Runbook d'exploitation", "Démarrage, migrations, rotation des secrets, purge de rétention, incidents (SMTP en panne, événements bloqués)", "Partiel", "En partie dans docs/SECURITE.md", "P2"),
        ("Plan de supervision", "Métriques, journaux, alertes et seuils", "Absent", "–", "P3"),
        ("Plan de continuité (sauvegarde et restauration)", "Fréquence, rétention, test de restauration", "Absent", "Critique : les CRA validés sont des pièces comptables", "P1"),
    ]),
    ("6. Gouvernance", [
        ("Feuille de route technique", "Évolutions prévues, dette technique, dépendances en bêta (next-auth)", "Partiel", "Dispersée : « Reste ouvert » de l'audit et blueprint", "P3"),
        ("Règles de contribution", "Conventions de code, revue, règles de modules, processus d'ADR", "Partiel", "CLAUDE.md / AGENTS.md (partie sécurité)", "P3"),
        ("Registre des risques", "Risques techniques : probabilité, impact, mitigation", "Partiel", "4 risques dans le blueprint", "P2"),
    ]),
]

# Avancement : "à faire" (défaut), "en cours" ou "revu", avec le fichier produit.
PROGRESS = {
    "1.1": ("en cours", "docs/architecture/1.1-exigences-non-fonctionnelles.md + .pdf (v0.3, brouillon : branche et production distinguées)"),
    "1.2": ("en cours", "docs/architecture/1.2-contexte-et-contraintes.md + .pdf (v0.3, questionnaire Q-11 à Q-19 à compléter)"),
    "1.3": ("en cours", "docs/architecture/1.3-glossaire.md + .pdf (v0.2, à valider par le métier)"),
    "2.1": ("en cours", "docs/architecture/2.1-architecture-logicielle.md + .pdf (v0.4, état après E8 et corrections de l'audit E8)"),
    "2.2": ("en cours", "docs/architecture/2.2-registre-adr.md + adr/0001–0032 + PDF combiné (v0.6, 32 ADR)"),
    "2.3": ("en cours", "docs/architecture/2.3-modele-de-donnees.md + .pdf (v0.4, Q-25 et Q-26 closes ; V16 et V17)"),
    "2.4": ("en cours", "docs/architecture/2.4-contrats-api.md + .pdf (v0.4, statuts relevés dans les contrôleurs ; API-SEC-12 à 14)"),
    "2.5": ("en cours", "docs/architecture/2.5-catalogue-evenements.md + .pdf (v0.3, événements du code)"),
    "2.6": ("en cours", "docs/architecture/2.6-plan-migration.md + .pdf (v0.7, E0 à E8 faites sur la branche, audit E8 fait et corrigé ; mise en production : Q-38)"),
    "2.7": ("en cours", "docs/architecture/2.7-modele-c4.md + .pdf (v2.1), c4/model.py, c4/workspace.dsl"),
}

PRIORITIES = [
    ("Exigences non fonctionnelles et contexte", "Sans elles, les choix d'architecture ne sont pas justifiables ; c'est ce qui a manqué pour le choix Next.js face à Spring."),
    ("ADR versionnés dans docs/adr/", "Reprendre D1–D14 et ajouter rétroactivement les choix d'origine."),
    ("Matrice des habilitations", "Indispensable pour vérifier que la migration Spring garde exactement les mêmes droits."),
    ("Plan de sauvegarde et de restauration", "Le risque métier le plus grave qui ne soit pas encore couvert."),
    ("Plan de migration avec retour arrière", "À écrire avant de dépasser l'étape identity."),
]

COLS = [10 * mm, 48 * mm, 62 * mm, 18 * mm, 49 * mm, 11 * mm, 26 * mm, 20 * mm, 23 * mm]
HEADERS = ["N°", "Document", "Contenu attendu", "État initial", "Constat (11/11/2026)", "Prio.", "Responsable", "Échéance", "Avancement"]


def produced_note(ref):
    produced = PROGRESS.get(ref, (None, None))[1]
    return f"<br/><font color='#1e6b3a'>Produit : {produced}</font>" if produced else ""


def progress_cell(ref):
    state, produced = PROGRESS.get(ref, ("à faire", None))
    boxes = "<br/>".join(("☒ " if s == state else "☐ ") + s for s in ("à faire", "en cours", "revu"))
    return Paragraph(boxes, small)


def table_for(rows, start):
    data = [[Paragraph(h, hcell) for h in HEADERS]]
    style = [
        ("BACKGROUND", (0, 0), (-1, 0), HEAD),
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("GRID", (0, 0), (-1, -1), 0.4, LINE),
        ("TOPPADDING", (0, 0), (-1, -1), 4), ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
        ("LEFTPADDING", (0, 0), (-1, -1), 4), ("RIGHTPADDING", (0, 0), (-1, -1), 4),
    ]
    for i, (doc, content, state, note, prio) in enumerate(rows, start=1):
        bg, fg = STATUS[state]
        st = ParagraphStyle("x", parent=small, fontName="DVB", textColor=fg)
        pr = ParagraphStyle("p", parent=small, fontName="DVB", textColor=colors.HexColor("#9b1c1c") if prio == "P1" else INK)
        data.append([Paragraph(f"{start}.{i}", small), Paragraph(f"<b>{doc}</b>", base), Paragraph(content, small),
                     Paragraph(state, st), Paragraph(note + produced_note(f"{start}.{i}"), small), Paragraph(prio, pr),
                     "", "", progress_cell(f"{start}.{i}")])
        style.append(("BACKGROUND", (3, i), (3, i), bg))
    t = Table(data, colWidths=COLS, repeatRows=1)
    t.setStyle(TableStyle(style))
    return t


def footer(c, d):
    c.saveState()
    c.setFont("DV", 7.5); c.setFillColor(MUTED)
    w, _ = landscape(A4)
    c.drawString(15 * mm, 9 * mm, "Freelance Hub · Suivi des documents d'architecture · version du " + EDITION)
    c.drawRightString(w - 15 * mm, 9 * mm, f"Page {d.page}")
    c.restoreState()


def build(path):
    doc = SimpleDocTemplate(path, pagesize=landscape(A4), leftMargin=15 * mm, rightMargin=15 * mm,
                            topMargin=13 * mm, bottomMargin=16 * mm,
                            title="Suivi des documents d'architecture — Freelance Hub",
                            author="Driss Ouaaziz", subject="Plan de documentation d'architecture")
    all_rows = [r for _, rows in SECTIONS for r in rows]
    counts = {k: sum(1 for r in all_rows if r[2] == k) for k in STATUS}
    p1 = sum(1 for r in all_rows if r[4] == "P1")

    story = [
        Paragraph("Suivi des documents d'architecture", title),
        Paragraph("Freelance Hub · documents qu'un architecte logiciel devrait produire, état au 11 novembre 2026 et suivi de leur création", sub),
        Spacer(1, 6),
    ]
    summary = Table([[
        Paragraph(f"<b>{len(all_rows)}</b> documents", body),
        Paragraph(f"<font color='#1e6b3a'><b>{counts['Existant']}</b> existants</font>", body),
        Paragraph(f"<font color='#8a5a00'><b>{counts['Partiel']}</b> partiels</font>", body),
        Paragraph(f"<font color='#9b1c1c'><b>{counts['Absent']}</b> absents</font>", body),
        Paragraph(f"<b>{p1}</b> en priorité P1", body),
    ]], colWidths=[54 * mm] * 5)
    summary.setStyle(TableStyle([("BOX", (0, 0), (-1, -1), 0.5, LINE), ("INNERGRID", (0, 0), (-1, -1), 0.5, LINE),
                                 ("BACKGROUND", (0, 0), (-1, -1), colors.HexColor("#f5f7fa")),
                                 ("TOPPADDING", (0, 0), (-1, -1), 6), ("BOTTOMPADDING", (0, 0), (-1, -1), 6)]))
    story += [summary, Spacer(1, 6),
              Paragraph("<b>Mode d'emploi.</b> « État initial » et « Constat » décrivent la situation au 11/11/2026 et ne changent pas. "
                        "Renseigner le responsable et l'échéance, puis cocher l'avancement au fil de l'eau. "
                        "Priorités : <b>P1</b> avant la suite de la migration, <b>P2</b> avant la mise en production du backend Spring, "
                        "<b>P3</b> au fil de l'eau. Sources : dépôt freelance-hub (docs/, security/, prisma/), dossier "
                        "design_handoff_freelance_cra et études publiées (architecture, Spring Boot, blueprint Modulith).", small),
              Spacer(1, 4)]

    for n, (name, rows) in enumerate(SECTIONS, start=1):
        story.append(KeepTogether([Paragraph(name, h2), table_for(rows, n)]))

    pr_rows = [[Paragraph("<b>Ordre</b>", hcell), Paragraph("<b>Document</b>", hcell), Paragraph("<b>Pourquoi maintenant</b>", hcell),
                Paragraph("<b>Responsable</b>", hcell), Paragraph("<b>Échéance</b>", hcell), Paragraph("<b>Fait</b>", hcell)]]
    for i, (d, why) in enumerate(PRIORITIES, start=1):
        pr_rows.append([Paragraph(str(i), base), Paragraph(f"<b>{d}</b>", base), Paragraph(why, small), "", "", Paragraph("☐", base)])
    pt = Table(pr_rows, colWidths=[14 * mm, 62 * mm, 120 * mm, 32 * mm, 26 * mm, 13 * mm], repeatRows=1)
    pt.setStyle(TableStyle([("BACKGROUND", (0, 0), (-1, 0), HEAD), ("GRID", (0, 0), (-1, -1), 0.4, LINE),
                            ("VALIGN", (0, 0), (-1, -1), "TOP"), ("TOPPADDING", (0, 0), (-1, -1), 5),
                            ("BOTTOMPADDING", (0, 0), (-1, -1), 5)]))
    story.append(KeepTogether([Paragraph("7. Ordre de rédaction recommandé", h2), pt]))

    notes = Table([[Paragraph("<b>Notes de suivi</b>", body)]] + [[""] for _ in range(6)], colWidths=[267 * mm], rowHeights=[16] + [17] * 6)
    notes.setStyle(TableStyle([("BOX", (0, 0), (-1, -1), 0.5, LINE), ("LINEBELOW", (0, 0), (-1, -2), 0.3, LINE)]))
    story += [Spacer(1, 10), KeepTogether([notes])]
    doc.build(story, onFirstPage=footer, onLaterPages=footer)


build(sys.argv[1])
