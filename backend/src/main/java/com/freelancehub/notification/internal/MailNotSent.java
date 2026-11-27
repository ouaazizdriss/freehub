package com.freelancehub.notification.internal;

/**
 * Envoi à reprendre : levée par un écouteur pour laisser sa publication en échec dans le registre (reprise par
 * {@link PublicationRetry} ou au redémarrage). Message sans donnée personnelle (identifiants seulement), sans pile :
 * le détail est déjà journalisé, masqué, par {@link Mailer}.
 */
final class MailNotSent extends RuntimeException {

    MailNotSent(String message) {
        super(message, null, false, false);
    }
}
