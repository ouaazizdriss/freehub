/**
 * Journal d'audit, alimenté dans la transaction de l'émetteur par les événements {@code Auditable} et
 * {@code SecurityEvent} du module shared (aucune dépendance vers les modules métier). Canal service (ADR-0030) :
 * {@code POST /api/internal/security-events}, événements de sécurité détectés par Next.js.
 */
@ApplicationModule(displayName = "Audit", allowedDependencies = { "shared" })
package com.freelancehub.audit;

import org.springframework.modulith.ApplicationModule;
