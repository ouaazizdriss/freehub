/**
 * Connexion Entra ID, sessions, utilisateurs et rôles.
 * <p>
 * Connexion (ADR-0030) : {@code POST /api/identity/sign-in/entra} (jetons Entra de l'utilisateur, liaison du compte à la
 * première connexion) et {@code /api/identity/sign-in/dev} (démo, jeton de service local) ; canal service
 * {@code /api/internal/identity/**} (révocation des sessions quand le jeton de l'utilisateur est inutilisable).
 * <p>
 * Écart au blueprint : identity n'écoute pas {@code FreelancerDeactivated} (referential dépend déjà
 * d'identity, l'écoute créerait un cycle). referential appelle l'API d'identity à la désactivation.
 */
@ApplicationModule(displayName = "Identity", allowedDependencies = { "shared", "platform" })
package com.freelancehub.identity;

import org.springframework.modulith.ApplicationModule;
