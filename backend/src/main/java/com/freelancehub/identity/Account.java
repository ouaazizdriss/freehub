package com.freelancehub.identity;

import com.freelancehub.shared.Role;

/** Compte applicatif (table "User"), avec la fiche freelance liée s'il y en a une. */
public record Account(String id, String name, String email, Role role, boolean active, int sessionVersion,
                      String freelancerId) {}
