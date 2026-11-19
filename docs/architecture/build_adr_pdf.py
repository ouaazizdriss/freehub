"""Assemble le registre (2.2-registre-adr.md) et tous les ADR (adr/NNNN-*.md) en un seul PDF.

Usage : python build_adr_pdf.py   ->  docs/architecture/2.2-registre-adr.pdf
"""
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import md_to_pdf  # noqa: E402

parts = [(HERE / "2.2-registre-adr.md").read_text(encoding="utf-8")]
for adr in sorted((HERE / "adr").glob("[0-9][0-9][0-9][0-9]-*.md")):
    text = adr.read_text(encoding="utf-8")
    # Les ADR sont dans adr/ : leurs chemins relatifs d'images remontent d'un niveau.
    text = re.sub(r"!\[([^\]]*)\]\((?!/)([^)]+)\)", lambda m: f"![{m.group(1)}]({Path('adr', m.group(2)).as_posix()})", text)
    parts.append(text)

combined = HERE / ".2.2-combine.md"
try:
    combined.write_text("\n\n".join(parts), encoding="utf-8")
    md_to_pdf.convert(combined, HERE / "2.2-registre-adr.pdf", source_name="2.2-registre-adr.md + adr/*.md")
finally:
    combined.unlink(missing_ok=True)
