package com.freelancehub.shared;

/** Rôles applicatifs (enum PostgreSQL "Role"). */
public enum Role {
    FREELANCE, MANAGER, ADMIN, FINANCE;

    /** Autorité Spring Security correspondante ({@code ROLE_ADMIN}…). */
    public String authority() {
        return "ROLE_" + name();
    }
}
