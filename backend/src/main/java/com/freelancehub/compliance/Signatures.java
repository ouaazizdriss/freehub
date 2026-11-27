package com.freelancehub.compliance;

import java.time.Instant;
import java.util.Optional;

/** API du module compliance : signature courante d'un freelance (clé de stockage), pour le scellement des CRA. */
public interface Signatures {

    Optional<String> currentKey(String freelancerId);

    /** Date de dépôt de la signature courante (version affichée par l'écran de saisie). */
    Optional<Instant> uploadedAt(String freelancerId);
}
