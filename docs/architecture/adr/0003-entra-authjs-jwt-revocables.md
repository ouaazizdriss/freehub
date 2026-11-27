# ADR-0003 — Authentifier par Entra ID via Auth.js, avec sessions JWT révocables

| Fiche | |
|---|---|
| Statut | Accepté (rétroactif) — modifié par ADR-0025 et ADR-0030 (compte reconnu, lié et révoqué par l'API) |
| Date | 2026-11-04 (lots 0 et sécurité) · consignée le 2026-11-11 |
| Décideurs | Développeur unique ; durcissement issu de l'audit (SEC-01 à SEC-19) |
| Exigences et contraintes liées | ENF-SEC-01, ENF-SEC-03, ENF-INTEROP-01 |

## Contexte et problème

L'entreprise dispose d'Entra ID ; les utilisateurs ne doivent pas avoir de mot de passe propre à l'application. Auth.js (`next-auth`) s'intègre à Next.js, mais ses sessions JWT ne sont pas révocables par défaut.

## Critères de décision

- SSO de l'entreprise, tenant unique (anti-nOAuth)
- Révocation immédiate (déconnexion, changement de rôle, départ)
- Pas d'état de session côté serveur à exploiter

## Options envisagées

- Auth.js, stratégie JWT + compteur `sessionVersion` en base (retenue)
- Auth.js, stratégie base de données (sessions en table)
- MSAL / OIDC écrit à la main

## Décision

Provider Microsoft Entra ID d'Auth.js v5 (`src/auth.ts`), émetteur à tenant unique vérifié au démarrage ; rattachement par l'`oid` immuable (`User.entraOid`) ; JWT de 2 h glissantes (`maxAge`, `updateAge` 15 min, `src/auth.ts:112`) et durée absolue `SESSION_MAX_HOURS` (10 h) ; chaque requête compare la version du jeton à `User.sessionVersion` (`src/lib/auth/dal.ts:29`). Connexion de démo sans mot de passe limitée au poste local (invariant 6).

## Conséquences

- Positive : Révocation immédiate sans table de sessions
- Positive : Rotation des secrets de session sans déconnexion générale (SEC-19)
- Négative ou coût accepté : `next-auth` est encore en bêta (`^5.0.0-beta.32`) : contraire à ENF-MAINT-03
- Négative ou coût accepté : Une lecture en base par requête pour vérifier la version
- À surveiller : Sortie de la version stable d'Auth.js v5 ; en cible Spring, remplacé par Spring Security + Spring Session JDBC (blueprint, module `identity`).

## Options écartées

Sessions en base : plus simples à révoquer mais une écriture par requête ; MSAL à la main : plus de code de sécurité à maintenir.
