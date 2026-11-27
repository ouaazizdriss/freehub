package com.freelancehub.compliance.internal;

import com.freelancehub.shared.ApiException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Traitements d'image simultanés bornés (E8-SEC-05) : la limite de dépôts (10 par heure et par freelance) compte les
 * requêtes sans borner leur concurrence, et les threads virtuels n'en posent aucune. Au plus {@code permits}
 * décodages en même temps pour toute l'instance (comme les connexions SMTP de {@code Mailer}) ; au-delà d'une courte
 * attente, 503 {@code /problems/busy} à réessayer. Le travail s'exécute hors de toute transaction : l'attente ne retient
 * aucune connexion à la base.
 */
final class ImageSlots {

    static final int PERMITS = 2;
    static final Duration WAIT = Duration.ofSeconds(2);

    private final Semaphore slots;
    private final Duration wait;

    ImageSlots(int permits, Duration wait) {
        this.slots = new Semaphore(permits);
        this.wait = wait;
    }

    <T> T run(Supplier<T> work) {
        boolean acquired;
        try {
            acquired = slots.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) throw new ApiException.Busy("Trop de dépôts d'image en cours : réessayez dans quelques secondes.");
        try {
            return work.get();
        } finally {
            slots.release();
        }
    }
}
