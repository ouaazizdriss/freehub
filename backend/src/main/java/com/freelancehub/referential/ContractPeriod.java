package com.freelancehub.referential;

import java.time.LocalDate;

/** Rattachement d'un freelance à une mission sur une période (contrat), pour le plan de charge. */
public record ContractPeriod(String freelancerId, String freelancerName, String missionId, String missionName,
                             String country, LocalDate start, LocalDate end) {}
