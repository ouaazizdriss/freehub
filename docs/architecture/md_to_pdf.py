"""Convertit un document d'architecture Markdown (docs/architecture/*.md) en PDF A4 paysage.

Sous-ensemble Markdown pris en charge : titres #/##/###, images ![légende](chemin), paragraphes, listes à puces (un niveau et
sous-niveau), tableaux, blocs de code, **gras**, *italique*, `code`, [liens](cible).
Usage : python md_to_pdf.py <document.md> [sortie.pdf]   (sortie par défaut : même nom en .pdf)
"""
import html
import re
import sys
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.fonts import addMapping
from reportlab.lib.pagesizes import A4, landscape
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import (Image, KeepTogether, ListFlowable, ListItem, Paragraph, Preformatted, SimpleDocTemplate,
                                Spacer, Table, TableStyle)

F = "/usr/share/fonts/truetype/dejavu/"
for name, file in [("DV", "DejaVuSans.ttf"), ("DVB", "DejaVuSans-Bold.ttf"), ("DVI", "DejaVuSans-Oblique.ttf"),
                   ("DVBI", "DejaVuSans-BoldOblique.ttf"), ("DVM", "DejaVuSansMono.ttf")]:
    pdfmetrics.registerFont(TTFont(name, F + file))
addMapping("DV", 0, 0, "DV"); addMapping("DV", 1, 0, "DVB"); addMapping("DV", 0, 1, "DVI"); addMapping("DV", 1, 1, "DVBI")

INK, MUTED, LINE, HEAD = (colors.HexColor(c) for c in ("#1f2933", "#5f6b7a", "#d5dae1", "#243b53"))
ZEBRA = colors.HexColor("#f6f8fa")
STATUS_COLORS = [("À décider", "#9b1c1c"), ("Proposé", "#8a5a00"), ("Partiel", "#8a5a00"), ("Constaté", "#1e6b3a")]

base = ParagraphStyle("b", fontName="DV", fontSize=9, leading=12.6, textColor=INK, spaceAfter=4)
cell = ParagraphStyle("c", parent=base, fontSize=7.6, leading=9.8, spaceAfter=0)
hcell = ParagraphStyle("hc", parent=cell, fontName="DVB", textColor=colors.white)
H = {
    1: ParagraphStyle("h1", parent=base, fontName="DVB", fontSize=18, leading=23, spaceAfter=8),
    2: ParagraphStyle("h2", parent=base, fontName="DVB", fontSize=13, leading=17, spaceBefore=10, spaceAfter=5, textColor=HEAD),
    3: ParagraphStyle("h3", parent=base, fontName="DVB", fontSize=10.5, leading=14, spaceBefore=7, spaceAfter=4, textColor=HEAD),
}
code_style = ParagraphStyle("code", parent=base, fontName="DVM", fontSize=7.8, leading=10, backColor=ZEBRA,
                            borderPadding=5, spaceBefore=3, spaceAfter=7)


def inline(text, code_color="#7a2e8a"):
    """Markdown en ligne -> balisage Paragraph de ReportLab."""
    codes = []

    def keep_code(m):
        codes.append(html.escape(m.group(1)))
        return f"\x00{len(codes) - 1}\x00"

    t = re.sub(r"`([^`]+)`", keep_code, text)
    t = html.escape(t, quote=False)
    t = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r"\1", t)          # liens : texte seul (cibles relatives)
    t = re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", t)
    t = re.sub(r"(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])", r"<i>\1</i>", t)
    t = re.sub(r"\x00(\d+)\x00", lambda m: f"<font name='DVM' color='{code_color}'>{codes[int(m.group(1))]}</font>", t)
    return t


def color_status(markup):
    for word, hexc in STATUS_COLORS:
        if markup.lstrip().startswith(word) or markup.lstrip().startswith(f"<b>{word}"):
            return f"<font color='{hexc}'>{markup}</font>"
    return markup


ID_PATTERN = r"^[A-Z]{1,5}(-[A-Z]{2,8})?-\d{2,4}$"  # ENF-PERF-01, C-REG-01, H-07, Q-11, ADR-0001


def split_row(line):
    return [c.strip() for c in line.strip().strip("|").split("|")]


def make_table(rows, width):
    header, body = rows[0], rows[1:]
    n = len(header)
    # Largeurs proportionnelles à la longueur moyenne du texte, bornées.
    lengths = [max(4, min(60, sum(len(r[i]) if i < len(r) else 0 for r in rows) / len(rows))) for i in range(n)]
    lengths = [max(l, len(header[i]) * 0.9) for i, l in enumerate(lengths)]
    # Colonne à remplir (vide dans toutes les lignes) : place pour écrire à la main.
    for i in range(n):
        if body and all(not (r[i] if i < len(r) else "").strip() for r in body):
            lengths[i] = 34
    fixed = {}
    ids = [r[0] for r in body if r and re.match(ID_PATTERN, r[0])]
    if ids and len(ids) >= len(body) / 2:
        fixed[0] = max(pdfmetrics.stringWidth(x, "DVB", cell.fontSize) for x in ids) + 9
    free = width - sum(fixed.values())
    total = sum(l for i, l in enumerate(lengths) if i not in fixed)
    widths = [fixed[i] if i in fixed else free * l / total for i, l in enumerate(lengths)]
    status_col = next((i for i, h in enumerate(header) if h.lower().startswith("statut")), None)
    data = [[Paragraph(inline(h, code_color="#ffd6f0"), hcell) for h in header]]
    for r in body:
        r = (r + [""] * n)[:n]
        cells = []
        for i, c in enumerate(r):
            m = inline(c)
            if i == status_col:
                m = color_status(m)
            if i == 0 and re.match(ID_PATTERN, c):
                m = f"<b>{m}</b>"
            cells.append(Paragraph(m, cell))
        data.append(cells)
    t = Table(data, colWidths=widths, repeatRows=1)
    style = [("BACKGROUND", (0, 0), (-1, 0), HEAD), ("VALIGN", (0, 0), (-1, -1), "TOP"),
             ("GRID", (0, 0), (-1, -1), 0.4, LINE),
             ("TOPPADDING", (0, 0), (-1, -1), 3.5), ("BOTTOMPADDING", (0, 0), (-1, -1), 3.5),
             ("LEFTPADDING", (0, 0), (-1, -1), 4), ("RIGHTPADDING", (0, 0), (-1, -1), 4)]
    style += [("BACKGROUND", (0, i), (-1, i), ZEBRA) for i in range(2, len(data), 2)]
    t.setStyle(TableStyle(style))
    return t


caption_style = ParagraphStyle("cap", parent=base, fontSize=7.8, leading=10, textColor=MUTED, alignment=1, spaceAfter=8)


def image_flowable(path, alt, width, max_height):
    from reportlab.lib.utils import ImageReader
    iw, ih = ImageReader(str(path)).getSize()
    scale = min(width / iw, max_height / ih)
    img = Image(str(path), width=iw * scale, height=ih * scale)
    return KeepTogether([img, Paragraph(inline(alt), caption_style)])


def parse(md, width, base_dir=Path("."), max_height=150 * mm):
    lines = md.splitlines()
    story, para, i = [], [], 0
    pending = []  # titres en attente : jamais seuls en bas de page

    def add(flowable):
        if pending:
            story.append(KeepTogether(pending + [flowable]))
            pending.clear()
        else:
            story.append(flowable)

    def flush_para():
        if para:
            add(Paragraph(inline(" ".join(para)), base))
            para.clear()

    while i < len(lines):
        line = lines[i]
        if not line.strip():
            flush_para(); i += 1; continue
        if line.startswith("```"):
            flush_para()
            block = []
            i += 1
            while i < len(lines) and not lines[i].startswith("```"):
                block.append(lines[i]); i += 1
            add(Preformatted("\n".join(block), code_style)); i += 1; continue
        img = re.match(r"^!\[([^\]]*)\]\(([^)]+)\)\s*$", line.strip())
        if img:
            flush_para()
            add(image_flowable(base_dir / img.group(2), img.group(1), width, max_height)); i += 1; continue
        m = re.match(r"^(#{1,3})\s+(.*)", line)
        if m:
            flush_para()
            pending.append(Paragraph(inline(m.group(2)), H[len(m.group(1))]))
            i += 1; continue
        if line.lstrip().startswith("|"):
            flush_para()
            rows = []
            while i < len(lines) and lines[i].lstrip().startswith("|"):
                if not re.match(r"^\s*\|[\s:|-]+\|\s*$", lines[i]):
                    rows.append(split_row(lines[i]))
                i += 1
            add(make_table(rows, width)); add(Spacer(1, 6)); continue
        if re.match(r"^\s*[-*]\s+", line):
            flush_para()
            items = []
            while i < len(lines) and (re.match(r"^\s*[-*]\s+", lines[i]) or (lines[i].startswith("  ") and lines[i].strip())):
                if re.match(r"^\s*[-*]\s+", lines[i]):
                    indent = len(lines[i]) - len(lines[i].lstrip())
                    items.append([indent, re.sub(r"^\s*[-*]\s+", "", lines[i])])
                else:
                    items[-1][1] += " " + lines[i].strip()
                i += 1
            flow = [ListItem(Paragraph(inline(t), base), leftIndent=12 + (12 if ind >= 2 else 0),
                             value="–" if ind >= 2 else "•") for ind, t in items]
            add(ListFlowable(flow, bulletType="bullet", start="•", leftIndent=12, bulletFontName="DV", bulletFontSize=8))
            continue
        para.append(line.strip())
        i += 1
    flush_para()
    story.extend(pending)
    return story


REPO_ROOT = Path(__file__).resolve().parents[2]


def source_label(src, source_name=None):
    """Chemin affiché en pied de page : relatif au dépôt (docs/architecture/…, security/…)."""
    if source_name:
        return f"docs/architecture/{source_name}"
    path = Path(src).resolve()
    try:
        return path.relative_to(REPO_ROOT).as_posix()
    except ValueError:
        return path.name


def convert(src, out, source_name=None):
    md = Path(src).read_text(encoding="utf-8")
    title_line = next((l[2:].strip() for l in md.splitlines() if l.startswith("# ")), Path(src).stem)
    page_w, page_h = landscape(A4)
    margin = 14 * mm
    width = page_w - 2 * margin
    shown = source_label(src, source_name)
    architecture = shown.startswith("docs/architecture/")

    def footer(c, d):
        c.saveState()
        c.setFont("DV", 7.5); c.setFillColor(MUTED)
        c.drawString(margin, 8 * mm, f"Freelance Hub · {title_line} · source : {shown}")
        c.drawRightString(page_w - margin, 8 * mm, f"Page {d.page}")
        c.restoreState()

    doc = SimpleDocTemplate(str(out), pagesize=landscape(A4), leftMargin=margin, rightMargin=margin,
                            topMargin=12 * mm, bottomMargin=15 * mm, title=title_line,
                            author="Architecture logicielle — Freelance Hub" if architecture else "Freelance Hub",
                            subject="Document d'architecture" if architecture else "Document du projet Freelance Hub")
    doc.build(parse(md, width, Path(src).parent, page_h - 45 * mm), onFirstPage=footer, onLaterPages=footer)


if __name__ == "__main__":
    src = Path(sys.argv[1])
    convert(src, Path(sys.argv[2]) if len(sys.argv) > 2 else src.with_suffix(".pdf"))
