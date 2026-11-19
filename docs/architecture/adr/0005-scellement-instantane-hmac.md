# ADR-0005 — Sceller les CRA par un instantané figé et un code d'authenticité HMAC

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) |
| Date | 2026-11-04 (lot 3) · consignée le 2026-11-11 |
| Décideurs | Développeur unique |
| Exigences et contraintes liées | ENF-INT-02, ENF-INT-03, ENF-INT-04, ENF-INT-05 ; 1.2 C-TEC-03 |

## Contexte et problème

La Finance et des tiers doivent pouvoir vérifier qu'un PDF de CRA n'a pas été modifié, sans compte ni signature électronique qualifiée. Le design demandait un code-barres d'authenticité « vérifiable par les finances ».

## Critères de décision

- Vérifiable sans compte, à partir du seul code imprimé
- Détecte une modification du contenu **ou** du statut, y compris directement en base
- Insensible aux renommages ultérieurs
- Infalsifiable sans le secret serveur

## Options envisagées

- Instantané + empreinte SHA-256 + HMAC tronqué (retenue)
- Signature électronique du PDF (PAdES, certificat)
- Identifiant aléatoire stocké en base

## Décision

À la soumission puis à la validation, `sealTimesheet()` (`src/lib/documents/content.ts`) fige un instantané (noms, mission, BC, devise, empreinte de la signature, validateur), calcule l'empreinte SHA-256 d'un contenu canonique JSON et le code `CRA-<MMAA>-<BC>-<HMAC-SHA256 tronqué à 50 bits, base32>` (`auth-code.ts`). La vérification recalcule le code depuis la base avec le secret courant et les anciens (`AUTH_CODE_SECRET_PREVIOUS`).

## Conséquences

- Positive : Vérification publique simple, limitée en débit
- Positive : Golden test : le portage Java reproduit 10 cas de référence à l'octet près (`SealingGoldenTest`)
- Négative ou coût accepté : Le format du contenu canonique est figé à vie : toute évolution doit garder l'ancien calcul
- Négative ou coût accepté : La vérification dépend de la conservation des anciens secrets pendant 10 ans (Q-06)
- Négative ou coût accepté : Ce n'est pas une signature électronique au sens d'eIDAS (Q-16)
- À surveiller : Réponses à Q-06 et Q-16 ; extension du golden test aux codes réels avant la bascule (ENF-INT-05).

## Options écartées

PAdES : certificat et horodatage à gérer, valeur juridique supérieure mais coût et dépendance externe ; identifiant aléatoire : ne détecte pas une modification en base.
