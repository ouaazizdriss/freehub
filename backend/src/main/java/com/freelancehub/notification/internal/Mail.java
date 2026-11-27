package com.freelancehub.notification.internal;

/** Message texte (type {@code Mail} de {@code src/lib/notify.ts}). */
record Mail(String to, String subject, String text) {

    /** Jamais l'adresse en clair (invariant 10). */
    @Override
    public String toString() {
        return "Mail[to=" + Masking.email(to) + ", subject=" + Masking.emailsIn(subject) + "]";
    }
}
