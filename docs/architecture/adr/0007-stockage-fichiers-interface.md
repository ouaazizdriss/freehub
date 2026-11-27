# ADR-0007 — Accéder aux fichiers par un module de stockage unique, local pour l'instant

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) — repris dans l'API (platform/FileStorage, E3) ; module Next.js supprimé en E8 |
| Date | 2026-11-04 (lots 3–4) · consignée le 2026-11-11 |
| Décideurs | Développeur unique |
| Exigences et contraintes liées | ENF-SEC-06, ENF-CONT-03, ENF-PORT-03 |

## Contexte et problème

Signatures et pièces justificatives sont des fichiers personnels. Le design visait « S3/Azure Blob privé », mais l'hébergement n'est pas choisi (Q-04).

## Critères de décision

- Aucun chemin dérivé d'une entrée utilisateur (invariant 9)
- Remplacement du support sans toucher aux appelants
- Fichiers jamais servis directement

## Options envisagées

- Module à fonctions `putFile`/`getFile`/`removeFile`, implémentation disque (retenue)
- S3 ou Azure Blob dès le départ
- Fichiers en base (bytea)

## Décision

Tous les accès passent par `src/lib/storage.ts` : clés générées par `newKey()` (préfixe + UUID), validées par `isStorageKey()`, dossier `STORAGE_DIR` hors de `public/`. Ce n'est pas une interface au sens objet : un module de fonctions dont l'implémentation sera remplacée.

## Conséquences

- Positive : Aucune traversée de chemin possible
- Positive : Bascule vers le stockage objet localisée dans un fichier
- Négative ou coût accepté : En l'état, impossible à exécuter sur plusieurs instances sans disque partagé (ENF-CAP-02)
- Négative ou coût accepté : `STORAGE_DIR` doit être sauvegardé avec la base (ENF-CONT-03), sans mécanisme de cohérence
- À surveiller : Décision d'hébergement (Q-04) ; en cible Spring, port `FileStore` dans `platform`.

## Options écartées

Stockage objet immédiat : fournisseur non choisi ; bytea : base alourdie et sauvegardes plus lentes.
