---
name: architecture-docs
description: Rédiger ou mettre à jour un document d'architecture de Freelance Hub (exigences non fonctionnelles, contexte, ADR, arc42/C4, modèle de données, matrice des habilitations, modèle de menaces, runbook, plan de continuité…). À utiliser dès qu'on crée, complète ou relit un document listé dans docs/suivi-documents-architecture.pdf ou un fichier de docs/architecture/.
---

# Documents d'architecture — Freelance Hub

Méthode commune aux 24 documents du plan de suivi (`docs/suivi-documents-architecture.pdf`). Chaque
document est un fichier Markdown versionné dans `docs/architecture/`, revu comme du code.

## Règles

1. **Emplacement et nom** : `docs/architecture/<n°>-<slug>.md`, numéro repris du plan de suivi
   (`1.1-exigences-non-fonctionnelles.md`). ADR : `docs/architecture/adr/NNNN-<slug>.md`.
2. **Fiche d'identité en tête** (tableau) : statut (`Brouillon` → `À valider` → `Validé` → `Remplacé`), version,
   date, rédacteur, valideurs attendus, documents liés. Historique des versions en fin de document.
3. **Chaque fait est sourcé.** Une valeur tirée du dépôt cite le fichier (et la ligne si utile) :
   `src/lib/rate-limit.ts:42`. Une valeur sans source est une hypothèse et le dit.
4. **Trois statuts, jamais mélangés** pour une exigence ou une valeur :
   - `Constaté` : déjà mis en œuvre, avec la preuve (fichier ou test) ;
   - `Proposé` : cible recommandée par l'architecte, à valider par le valideur nommé ;
   - `À décider` : question ouverte, avec la personne qui tranche et l'échéance.
   Ne jamais présenter une proposition comme une décision.
5. **Mesurable ou rien.** Une exigence non fonctionnelle a une cible chiffrée, une condition de mesure
   (percentile, charge, période) et un moyen de vérification. « Rapide », « sécurisé », « disponible » seuls
   sont refusés.
6. **Identifiants stables**, uniques dans tout le dossier (prochain numéro libre de Q : voir `docs/architecture/README.md`) : `ENF-<ATTRIBUT>-NN` pour les exigences (PERF, CAP, DISPO, CONT, SEC, INT, CONF,
   UTIL, ACC, MAINT, OBS, PORT, INTEROP, DOC), `H-NN` pour les hypothèses, `Q-NN` pour les questions ouvertes,
   `ADR-NNNN` pour les décisions. Un identifiant publié ne change plus (on le barre, on ne le réutilise pas).
7. **Traçabilité** : chaque document relie ses éléments aux documents voisins (une ENF vers l'ADR qu'elle
   justifie, un risque vers sa mitigation). Les deux backends (Next.js actuel, Spring Modulith cible) sont
   couverts ; préciser quand une exigence ne vaut que pour l'un.
8. **Langue** : français, phrases courtes, termes du glossaire (CRA, BC/PO, demi-journée, scellement,
   astreinte). Pas de secret, d'URL interne sensible ni de donnée personnelle réelle dans les documents.
9. **Toujours livrer aussi le PDF** : après chaque création ou modification d'un document, générer
   `docs/architecture/<n°>-<slug>.pdf` avec `python docs/architecture/md_to_pdf.py <fichier.md>` (registre des ADR : `python docs/architecture/build_adr_pdf.py`) (A4 paysage,
   reportlab), puis vérifier visuellement le rendu (pages converties en images). Le Markdown reste la source.
10. **Après chaque document** : mettre à jour la colonne d'avancement du plan de suivi (script
   `suivi_docs.py`, voir le README de `docs/architecture/`) et signaler les questions ouvertes au demandeur.

## Gabarits

- Exigences non fonctionnelles (ISO/IEC 25010) : [templates/exigences-non-fonctionnelles.md](templates/exigences-non-fonctionnelles.md)
- Décision d'architecture (MADR) : [templates/adr.md](templates/adr.md)
- Document d'architecture (arc42 + C4) : [templates/arc42.md](templates/arc42.md)

Pour un document sans gabarit (runbook, matrice des habilitations, plan de continuité…), garder la fiche
d'identité, les statuts, les identifiants et l'historique, et structurer le corps en tableaux vérifiables.

## Sources du projet à consulter

| Sujet | Où regarder |
|---|---|
| Besoin métier, lots, maquette | `../design_handoff_freelance_cra/README.md` |
| Sécurité, secrets, rotation | `docs/SECURITE.md`, `security/AUDIT_REPORT.md`, invariants du `CLAUDE.md` |
| RGPD, durées de conservation | `docs/RGPD.md`, `scripts/retention.ts` |
| Données | `prisma/schema.prisma`, `prisma/migrations/`, `prisma/roles.sql` |
| Exploitation | `README.md` (section Exploitation), `Dockerfile`, `docker-compose.yml`, `.env.example` |
| Tests | `src/**/*.test.ts`, `e2e/*.spec.ts`, `backend/src/test/` |
| Cible Spring Modulith | `backend/README.md`, `backend/src/main/java/com/freelancehub/*/package-info.java` |
