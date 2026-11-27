/** Freelances, missions, bons de commande, contrats. Lit les vues reporting_* (V13) pour la consommation des BC et l'état des pièces. */
@ApplicationModule(displayName = "Referential", allowedDependencies = { "shared", "platform", "identity", "calendar" })
package com.freelancehub.referential;

import org.springframework.modulith.ApplicationModule;
