# Documents d'architecture

Plan et avancement : [`../suivi-documents-architecture.pdf`](../suivi-documents-architecture.pdf).
Méthode et gabarits : skill `architecture-docs` (`.claude/skills/architecture-docs/`).

| N° | Document | Statut |
|---|---|---|
| 1.1 | [Exigences non fonctionnelles](1.1-exigences-non-fonctionnelles.md) · [PDF](1.1-exigences-non-fonctionnelles.pdf) | Brouillon v0.3, à valider |
| 1.2 | [Contexte et contraintes](1.2-contexte-et-contraintes.md) · [PDF](1.2-contexte-et-contraintes.pdf) | Brouillon v0.3, questionnaire Q-11 à Q-19 à compléter |
| 1.3 | [Glossaire métier](1.3-glossaire.md) · [PDF](1.3-glossaire.pdf) | Brouillon v0.2, à valider par le métier |
| 2.1 | [Architecture logicielle (arc42 + C4)](2.1-architecture-logicielle.md) · [PDF](2.1-architecture-logicielle.pdf) | Brouillon v0.4 |
| 2.2 | [Registre des ADR (32 décisions)](2.2-registre-adr.md) · [PDF](2.2-registre-adr.pdf) | Brouillon v0.6 ; PDF combiné : `python build_adr_pdf.py` |
| 2.3 | [Modèle de données](2.3-modele-de-donnees.md) · [PDF](2.3-modele-de-donnees.pdf) | Brouillon v0.4 |
| 2.4 | [Contrats d'API](2.4-contrats-api.md) · [PDF](2.4-contrats-api.pdf) | Brouillon v0.4 |
| 2.5 | [Catalogue des événements](2.5-catalogue-evenements.md) · [PDF](2.5-catalogue-evenements.pdf) | Brouillon v0.3 |
| 2.6 | [Plan de migration Next.js → Spring Modulith](2.6-plan-migration.md) · [PDF](2.6-plan-migration.pdf) | Brouillon v0.7 — E0 à E8 faites sur la branche, audit de sécurité E8 fait et corrigé ; mise en production à décider (Q-38) |
| 2.7 | [Modèle C4](2.7-modele-c4.md) · [PDF](2.7-modele-c4.pdf) | v2.1, à valider — généré par `python3 c4/model.py` (diagrammes, catalogues, `c4/workspace.dsl`) |

Diagrammes : sources Graphviz dans `diagrams/` (`dot -Tpng -Gdpi=200 diagrams/<nom>.dot -o diagrams/<nom>.png`).

## Générer le PDF d'un document

Chaque document Markdown est livré avec son PDF (même nom) :

```bash
/tmp/pdfenv/bin/python docs/architecture/md_to_pdf.py docs/architecture/1.1-exigences-non-fonctionnelles.md
```

## Mettre à jour le PDF de suivi

Renseigner `PROGRESS` (et `EDITION`) dans `suivi_docs.py`, puis :

```bash
python3 -m venv /tmp/pdfenv && /tmp/pdfenv/bin/pip install reportlab
/tmp/pdfenv/bin/python docs/architecture/suivi_docs.py docs/suivi-documents-architecture.pdf
```

Le script utilise les polices DejaVu (`/usr/share/fonts/truetype/dejavu/`).

## Identifiants des questions ouvertes

Numérotation unique pour tout le dossier : Q-01 à Q-10 (1.1), Q-11 à Q-19 (1.2), Q-20 à Q-23 (2.2),
Q-24 à Q-27 (2.3), Q-28 à Q-30 (2.5), Q-31 à Q-37 (2.4 et 2.6), Q-38 (2.2, repris dans 2.6), Q-39 (1.1),
Q-40 (2.4), Q-41 et Q-42 (2.5). Prochain numéro libre : **Q-43**.
