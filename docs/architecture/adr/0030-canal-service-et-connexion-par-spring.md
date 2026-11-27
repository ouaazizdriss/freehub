# ADR-0030 — Après le retrait de Prisma, la connexion et les flux sans jeton utilisateur passent par Spring

| Fiche | |
|---|---|
| Statut | Accepté — mis en œuvre (E8a) |
| Date | 2026-11-24 |
| Décideurs | Architecture logicielle ; à valider par le RSSI |
| Exigences et contraintes liées | ENF-SEC-01, ENF-SEC-03, ENF-SEC-04 ; complète ADR-0025 ; prépare le retrait de Prisma (2.6, étape E8) ; Q-35 |

## Contexte et problème

ADR-0025 fait de Spring un serveur de ressources : chaque appel porte le jeton de l'utilisateur. Quatre flux de
Next.js n'ont pourtant pas de jeton utilisateur valable pour Spring et passent encore par Prisma :

1. **Connexion Entra** : reconnaissance du compte par `oid` et, à la première connexion, liaison par l'e-mail
   (`resolveEntraUser`, `src/auth.ts`). Tant que l'`oid` n'est pas lié, Spring ne trouve aucun compte pour le jeton.
2. **Connexion de démo** (hors production) : recherche du compte par e-mail, et liste des comptes de démo de la page
   de connexion.
3. **Déconnexion avec un jeton d'accès expiré** : la révocation (`sessionVersion` + 1) se replie aujourd'hui sur
   Prisma pour rester « fail closed ».
4. **Événements de sécurité détectés par Next.js** avant tout appel à Spring : `LOGIN_DENIED` (tenant étranger,
   invité B2B), `CROSS_SITE_REQUEST_BLOCKED`, `ACCESS_DENIED` du DAL.

Retirer Prisma du serveur Next.js (E8) suppose de servir ces flux par Spring, sans donner à Next.js d'accès à la
base, et sans que Spring croie Next.js sur parole quand il s'agit de l'identité d'un utilisateur.

## Critères de décision

- Next.js ne détient plus d'identifiants de base de données (réduction de la surface d'attaque)
- Spring ne prend aucune identité d'utilisateur sur la seule parole de Next.js (ENF-SEC-04, ADR-0025)
- La déconnexion révoque la session côté serveur même quand le jeton d'accès de l'utilisateur a expiré (ENF-SEC-03)
- Aucun secret partagé entre Node et la JVM en production (ADR-0025)

## Options envisagées

1. Points d'entrée Spring dédiés : connexion Entra authentifiée par les jetons Entra de l'utilisateur ; canal
   « service » (jeton d'application Entra) pour la révocation et les événements de sécurité (retenue)
2. Garder un accès SQL minimal de Next.js (`pg`) aux tables `User` et `AuditLog`
3. Secret partagé dans un en-tête pour tous les appels de serveur à serveur

## Décision

Option 1.

- **Connexion Entra** : `POST /api/identity/sign-in/entra`, appelé par le rappel `signIn` d'Auth.js avec le jeton
  d'accès Entra de l'utilisateur (Bearer) et son jeton d'identité dans le corps (`{ idToken }`).
  - Le jeton d'accès est vérifié par une chaîne de sécurité propre à cet endpoint, la seule qui admet un utilisateur
    pas encore lié à un compte : clés du tenant, émetteur, `tid`, audience de l'API, jeton délégué (`scp`), demandé par
    l'application web (`azp` ou `appid`).
  - Le jeton d'identité est vérifié par identity : clés du tenant, émetteur, `tid`, audience = application web
    (`freelancehub.auth.entra.web-client-id`), expiration, même `oid` que le jeton d'accès, pas de claim `idp`.
  - Spring reconnaît le compte par `oid` (refusé s'il est inactif) ou le lie une fois pour toutes par le claim `email`
    (minuscules, sans espaces ; liaison atomique à un compte actif encore sans identité, comme aujourd'hui).
  - Il journalise `SSO_LINK`, `LOGIN` et `LOGIN_DENIED` avec les mêmes charges que Next.js, et applique la limite
    « login » par adresse du visiteur (`X-Client-IP`).
  - Réponse : identifiant, `sessionVersion` et `notice` (titulaire à prévenir d'une liaison). Le module notification
    basculé envoie l'e-mail de liaison après commit (événement `AccountLinked`) ; sinon Next.js l'envoie.
  - Refus : 403 `/problems/sign-in-denied`, déjà journalisé. Jeton d'accès refusé (401), limite atteinte ou service
    injoignable : Next.js journalise `LOGIN_DENIED`. Un refus produit un seul événement.
- **Connexion de démo** : `POST /api/identity/sign-in/dev` (compte actif par e-mail) et `GET /api/identity/sign-in/dev`
  (comptes de la page de connexion locale), réservés au jeton de service de développement ; refusés quand les jetons
  de développement sont désactivés, donc toujours en production. Limite « login » par adresse IP.
- **Canal service** : `/api/internal/**`, accessible au seul jeton de service et à aucun jeton d'utilisateur ;
  réciproquement, un jeton de service n'ouvre aucune API métier (403, `ACCESS_DENIED`).
  - En production : jeton d'application Entra, obtenu par le flux *client credentials* de l'application Next.js pour la
    portée `<URI de l'API>/.default`. Spring vérifie l'émetteur, le tenant, l'audience, l'application appelante, le rôle
    d'application dédié (`FreelanceHub.Service` par défaut) et l'absence de `scp`.
  - En développement et en e2e : jeton HS256 de service signé avec le secret de développement, distingué d'un jeton
    d'utilisateur par `sub = "service:next"` et `svc = true`.
  - `POST /api/internal/identity/users/{id}/revoke-sessions` : déconnexion quand le jeton de l'utilisateur ne peut être
    ni utilisé ni renouvelé.
  - `POST /api/internal/security-events` : événements de sécurité détectés par Next.js. Liste fermée d'actions
    (`LOGIN_DENIED`, `ACCESS_DENIED`, `CROSS_SITE_REQUEST_BLOCKED`, `CRON_UNAUTHORIZED`, `LOGOUT_REVOCATION_FAILED`),
    clés admises par action, valeurs plates et bornées, e-mail masqué exigé.
- La limite de débit de la connexion et les autres limites sont appliquées par Spring ; Next.js ne garde que la
  lecture de l'adresse du client (`X-Client-IP`).

## Mise en œuvre (E8a)

- Spring : `identity/internal/SignIn`, `SignInController`, `InternalIdentityController` ; `platform/internal/ServiceTokens`
  (jeton de service reconnu avant le convertisseur d'identity), `EntraTokens`, `SecurityConfig` (deux chaînes) ;
  `audit/internal/SecurityEventsController`. Tests : `ServiceChannelIT` (tenant Entra de test, clés servies par un JWKS
  local), `IdentityIT`, `ServiceTokensTest`, `EntraValidatorTest`, `ProductionChecksTest`, `NotificationIT`.
- Next.js, quand `BACKEND_IDENTITY=spring` (le chemin Prisma reste en place sinon) : `serviceBearer()`
  (`src/lib/backend/service.ts`, jeton en mémoire jusqu'à 60 s avant son expiration), connexion et déconnexion dans
  `src/auth.ts`, `securityEvent()` vers le canal service.
- **Un seul `LOGIN` par connexion** : Auth.js appelle les rappels `signIn` puis `jwt` avec le même objet `account`
  (OAuth sans adaptateur) et le même objet `user` (identifiants). Next.js appelle Spring une seule fois et le rappel
  `jwt` reprend le résultat (clés faibles) ; sans résultat, aucune session n'est ouverte.
- Configuration : `freelancehub.auth.entra.web-client-id` et `.service-role` exigés en production avec Entra ;
  `BACKEND_API_SCOPE` obligatoire et lisible côté Next.js quand identity est sur Spring.
- Écarts au texte proposé : liste des comptes de démo ajoutée (la page de connexion lisait `User`) ; action
  `LOGOUT_REVOCATION_FAILED` ajoutée ; refus de connexion signalé par un type de problème dédié.

## Conséquences

- **Positives.**
  - Next.js n'a plus besoin de la base pour se connecter, se déconnecter ni journaliser.
  - L'identité de l'utilisateur reste prouvée par Entra à Spring, y compris à la première connexion.
  - Une seule implémentation du journal de sécurité.
- **Négatives / coûts acceptés.**
  - Un rôle d'application, attribué à l'application web, et le secret client déjà présent pour la connexion servent
    au jeton de service.
  - Le canal service peut révoquer la session de n'importe quel utilisateur : risque limité à une déconnexion forcée,
    journalisée.
  - Si Spring est injoignable pendant une déconnexion, la révocation ne peut pas être enregistrée. Next.js journalise
    une erreur et `LOGOUT_REVOCATION_FAILED`, et refuse lui-même la session déconnectée jusqu'à son expiration
    absolue : même compte, même version, authentifiée avant la déconnexion. Une nouvelle connexion reste possible.
    Ce refus ne vaut que pour l'instance concernée, jusqu'à son redémarrage. Aucune session n'est utilisable tant
    que Spring est injoignable, puisque le DAL relit l'utilisateur dans Spring.
- **À surveiller.**
  - Refus du canal service (`ACCESS_DENIED` sur `/api/internal/**`), volume de `LOGIN_DENIED` et de
    `LOGOUT_REVOCATION_FAILED`.
  - Chemin Entra testé avec un tenant de test (clés locales), pas encore sur un vrai tenant (Q-35). Il faut inscrire
    le rôle `FreelanceHub.Service` et l'attribuer à l'application web.

## Options écartées

- **Accès SQL minimal de Next.js** : garde des identifiants de base dans Next.js et deux implémentations de la
  liaison Entra ; contraire à l'objectif d'E8.
- **Secret partagé dans un en-tête** : secret statique partagé entre Node et la JVM, sans expiration ni
  identification de l'appelant ; contraire à ADR-0025.
