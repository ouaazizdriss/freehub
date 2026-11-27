# ADR-0008 — Limiter le débit par compteurs à fenêtre fixe stockés en base

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) — repris dans l'API (RateLimits, mêmes clés) ; appliqué par l'API seule depuis E8 |
| Date | 2026-11-04 (sécurité) · consignée le 2026-11-11 |
| Décideurs | Développeur unique ; audit de sécurité |
| Exigences et contraintes liées | ENF-SEC-05, ENF-CAP-02 |

## Contexte et problème

La vérification publique de codes, la connexion, les téléchargements et les exports doivent être protégés contre l'abus, y compris si l'application tourne sur plusieurs instances.

## Critères de décision

- Fonctionne à plusieurs instances
- Aucune infrastructure supplémentaire
- Coût négligeable à la volumétrie prévue

## Options envisagées

- Compteurs en table PostgreSQL, fenêtre fixe (retenue)
- Mémoire du processus
- Redis
- Limitation au reverse proxy ou au WAF

## Décision

Table `RateLimit` et `INSERT … ON CONFLICT DO UPDATE` (`src/lib/rate-limit.ts`), limites par action (`LIMITS`, ligne 42), nettoyage probabiliste des fenêtres de plus de 24 h.

## Conséquences

- Positive : Aucun composant de plus ; compatible multi-instances
- Négative ou coût accepté : Une écriture en base par requête limitée
- Négative ou coût accepté : Fenêtre fixe : rafale possible à la frontière de deux fenêtres
- À surveiller : Cible Spring : Bucket4j (blueprint) — conserver un stockage partagé (JDBC) plutôt qu'en mémoire.

## Options écartées

Mémoire : faux à plusieurs instances ; Redis : infrastructure injustifiée ; proxy/WAF : complémentaire, ne connaît pas l'utilisateur.
