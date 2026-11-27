# ADR-0025 — Pendant la coexistence, Spring est une ressource protégée par le jeton Entra transmis par Next.js

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E1) ; reste le modèle d'authentification après E8, complété par ADR-0030 ; révocation des jetons Entra appliquée par Spring depuis l'audit E8 (V16) ; chemin Entra non testé sur un vrai tenant (Q-35) |
| Date | 2026-11-11 |
| Décideurs | Architecture logicielle ; à valider par le RSSI |
| Exigences et contraintes liées | ENF-SEC-01, ENF-SEC-03, ENF-SEC-04 ; 1.2 C-TEC-01, C-TEC-02 ; modifie ADR-0003 pour la durée de la migration |

## Contexte et problème

Le plan de migration (2.6) recommande de garder Next.js comme interface et de remplacer, module par module, ses
accès Prisma par des appels à l'API Spring (option F1, bascule S2). Le navigateur ne parle alors qu'à Next.js, qui
détient la session Auth.js (ADR-0003). Le blueprint prévoyait au contraire que Spring gère lui-même la connexion
(`oauth2Login` et Spring Session JDBC, module `identity`). Il faut décider comment Spring authentifie et autorise
les appels pendant la coexistence, sans affaiblir l'invariant « autoriser d'abord » ni la révocation immédiate.

## Critères de décision

- L'utilisateur réel est identifié à chaque appel : pas de compte technique qui agirait au nom de tous (ENF-SEC-04)
- Un compte désactivé ou dont le rôle change est refusé immédiatement (ENF-SEC-03)
- Aucune double connexion pour l'utilisateur ; aucun secret de session partagé entre Node et la JVM
- Retour arrière possible module par module (2.6)

## Options envisagées

1. Next.js transmet le jeton d'accès Entra de l'utilisateur (portée dédiée à l'API Spring) ; Spring est un serveur de ressources OAuth 2 (retenue)
2. Next.js appelle Spring avec un compte technique et un en-tête portant l'identité de l'utilisateur
3. Spring gère dès maintenant la connexion (`oauth2Login`) et le navigateur l'appelle directement (cookies partagés ou sous-domaine)

## Décision

Option 1. Spring Security est configuré en serveur de ressources (`oauth2ResourceServer().jwt()`) : il vérifie
signature, émetteur (tenant unique), audience (portée de l'API Freelance Hub) et expiration du jeton, puis charge
rôle, `active` et `sessionVersion` depuis la table `User` à chaque requête, par l'`oid` du jeton. Les autorisations
fines restent à l'API des modules (ADR-0020). Next.js obtient le jeton par le flux Entra déjà en place, avec la
portée supplémentaire, et ne le transmet jamais au navigateur.

À la fin de la migration (si F2 est choisi ensuite), la connexion bascule vers `oauth2Login` + Spring Session comme
prévu par le blueprint, par un nouvel ADR.

## Mise en œuvre

- **E1** : `platform/internal/JwtConfig` (décodeurs : jetons d'accès Entra de l'API ; jetons HS256 locaux en
  développement et en e2e, jamais sous le profil `prod`), `identity/internal/BearerUserConverter` (compte relu en base à
  chaque requête par l'`oid` du jeton, ou par `sub` pour un jeton local), `ProductionChecks`. Complété par ADR-0030
  (connexion, canal service).
- **Audit E8 (26 novembre 2026)** :
  - un jeton doit porter `exp`, et un jeton d'accès Entra `iat` (E8-SEC-08) ;
  - **révocation des jetons Entra (E8-SEC-02)** : un jeton Entra ne porte pas la version de session. Chaque
    révocation (déconnexion, canal service, activation ou désactivation, anonymisation) pose
    `"User"."sessionsRevokedAt"` (migration V16) en même temps que `sessionVersion` + 1, et Spring refuse un jeton
    d'accès Entra émis avant (`iat`), y compris une copie présentée directement à l'API. Les jetons locaux gardent le
    contrôle de la version de session (`sv`) ;
  - tolérance d'horloge de 5 minutes, à la seule connexion : un jeton d'accès émis jusqu'à 5 minutes avant la borne
    (horloge d'Entra, `iat` en secondes entières et éventuellement antidaté) est admis, et la borne est ramenée à son
    `iat`. Une reconnexion juste après une déconnexion fonctionne ; les jetons antérieurs à la révocation, d'`iat` plus
    ancien, restent refusés ;
  - contrôles de production avant l'ouverture du port HTTP et base injoignable refusée (E8-SEC-01).
- Tests : `ServiceChannelIT` (tenant Entra de test), `IdentityIT`, `EntraValidatorTest`, `StartupChecksTest`.

## Conséquences

- Positives : identité réelle de bout en bout, sans secret partagé ; révocation immédiate conservée (Spring relit `User` : rôle et état actif à chaque requête ; session révoquée refusée par la version de session pour les jetons locaux et par la borne de révocation pour les jetons Entra, depuis l'audit E8) ; chaque module basculé peut revenir à Prisma sans toucher à l'authentification.
- Négatives / coûts acceptés : inscription Entra d'une API avec portée (Q-35) ; un aller-retour en base par requête côté Spring ; deux implémentations de contrôle d'accès pendant la coexistence, à tester par les mêmes e2e (`e2e/access.spec.ts`).
- À surveiller : durée de vie du jeton d'accès (rafraîchissement par Next.js) ; journalisation des refus côté Spring (événement `AccessDenied`, 2.5) ; comportement réel de l'`iat` d'Entra face à la tolérance de 5 minutes, à confirmer sur le vrai tenant (Q-35) ; un jeton de rafraîchissement copié permet encore d'obtenir un nouveau jeton d'accès (révocation côté Entra, Graph `revokeSignInSessions`, hors de l'application).

## Options écartées

- **Compte technique + en-tête d'identité** : Spring devrait croire Next.js sur parole ; une faille dans Next.js donnerait tous les droits. Contraire à ENF-SEC-04.
- **Connexion directe à Spring dès maintenant** : imposerait de réécrire l'interface ou de partager les cookies entre deux applications, ce qu'écarte F1 pour une équipe d'une personne (C-ORG-01).
