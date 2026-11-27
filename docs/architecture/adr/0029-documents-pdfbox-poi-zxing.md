# ADR-0029 — Produire PDF, Excel et Code 128 avec PDFBox, Apache POI et ZXing

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (étape E5) |
| Date | 2026-11-19 |
| Décideurs | Architecture logicielle, pendant l'étape E5 |
| Exigences et contraintes liées | ENF-DOC-01 à ENF-DOC-03 ; ADR-0006 (équivalent Java) |

## Contexte et problème

Le module `documents` doit reproduire en Java les documents de l'application actuelle (pdfkit, exceljs, bwip-js,
ADR-0006) : PDF officiel sur **une seule page A4**, Code 128 réel portant le code d'authenticité, classeurs Excel
typés et protégés contre l'injection de formules. Pendant la coexistence, un même CRA peut être téléchargé par
l'un ou l'autre backend : les deux rendus doivent être interchangeables.

## Critères de décision

- Rendu équivalent à pdfkit (mise en page, polices standard, une page)
- Code-barres lisible et identique au texte du code
- Bibliothèques maintenues, sans navigateur embarqué

## Options envisagées

1. PDFBox 3.0.8 (dessin direct), Apache POI 6.0.0, ZXing 3.5.4 (retenue)
2. Gabarit HTML rendu par un navigateur sans interface (Playwright), comme le proposait le design
3. OpenPDF ou iText

## Décision

PDFBox dessine la page avec les polices standard et les tables de crénage AFM complètes (comme pdfkit) ; le PDF
est enregistré sans flux d'objets compressés, comme pdfkit. ZXing génère le Code 128. POI produit les classeurs
(cellules typées, en-têtes figés, valeurs neutralisées par `safe-cell`). Versions : `backend/pom.xml`.

## Conséquences

- Positives : écart visuel ≤ 0,18 % des pixels sur 10 CRA comparés à 60 dpi ; Code 128 décodé égal au code d'authenticité (test `DocumentsIT`) ; 2 088 cellules identiques sur 10 classeurs.
- Négatives / coûts acceptés : mise en page codée à la main (comme avec pdfkit) ; POI 6.0.0 est une version majeure récente.
- À surveiller : lecture du Code 128 par une douchette réelle (Q-21) ; comparaison visuelle à refaire à chaque modification du gabarit.

## Options écartées

- **Navigateur sans interface** : dépendance lourde en production, une seule page plus difficile à garantir.
- **OpenPDF / iText** : iText impose une licence AGPL ou commerciale ; OpenPDF n'apporte rien de plus que PDFBox ici.
