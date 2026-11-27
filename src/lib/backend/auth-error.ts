/**
 * Jeton d'accès de l'utilisateur ou du canal service indisponible : session sans jeton d'accès à l'API, jeton expiré
 * sans jeton de rafraîchissement, renouvellement refusé par Entra. Pour une session, équivaut à une session expirée
 * (la DAL renvoie vers /login, E8-SEC-13) ; jamais le jeton ni sa valeur dans le message.
 */
export class BackendAuthError extends Error {}
