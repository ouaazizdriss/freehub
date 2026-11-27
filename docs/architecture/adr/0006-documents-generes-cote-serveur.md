# ADR-0006 — Générer PDF, Excel et Code 128 côté serveur avec des bibliothèques natives

| Fiche | |
|---|---|
| Statut | Remplacé par ADR-0029 sur la branche (code TypeScript supprimé en E8) ; en vigueur en production (main) jusqu'à la bascule |
| Date | 2026-11-04 (lot 3) · consignée le 2026-11-11 |
| Décideurs | Développeur unique |
| Exigences et contraintes liées | ENF-DOC-01, ENF-DOC-02, ENF-DOC-03, ENF-PERF-04, ENF-PERF-05 |

## Contexte et problème

Le design imposait un PDF d'une seule page A4, un vrai Code 128 et un vrai `.xlsx`, générés côté serveur, et proposait « Playwright pour le PDF, ExcelJS pour le `.xlsx`, `bwip-js` pour le Code 128 ».

## Critères de décision

- Une page A4 garantie, mise en page maîtrisée
- Pas de navigateur sans tête dans l'image de production (taille, surface d'attaque)
- Cellules Excel typées et protégées contre l'injection de formules

## Options envisagées

- pdfkit + exceljs + bwip-js (retenue)
- Playwright/Chromium sur un gabarit HTML (recommandé par le design)
- Service externe de génération

## Décision

Écart assumé avec le design : PDF dessiné avec **pdfkit** (`src/lib/documents/pdf.ts`), Code 128 avec **bwip-js**, Excel avec **exceljs** (`xlsx.ts`) et neutralisation des formules (`safe-cell.ts`, invariant 7). Playwright n'est utilisé que pour les tests e2e.

## Conséquences

- Positive : Image de production légère (~220 Mo) sans Chromium
- Positive : Mise en page déterministe sur une page
- Négative ou coût accepté : Mise en page codée à la main, plus longue à faire évoluer qu'un gabarit HTML
- Négative ou coût accepté : À reprendre en Java (PDFBox, ZXing, POI) en cas de migration
- À surveiller : Lecture réelle du Code 128 à la douchette (ENF-DOC-02, non testée).

## Options écartées

Playwright : lourd et risqué en production pour un seul document ; service externe : données personnelles envoyées hors de l'entreprise.
