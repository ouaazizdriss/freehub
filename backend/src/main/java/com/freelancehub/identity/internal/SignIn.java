package com.freelancehub.identity.internal;

import com.freelancehub.identity.Account;
import com.freelancehub.platform.EntraIdTokens;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.EmailMask;
import com.freelancehub.shared.Role;
import com.freelancehub.shared.SecurityEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;

/**
 * Connexion par Spring (ADR-0030), portage de {@code resolveEntraUser} et de la connexion de démo de {@code src/auth.ts}.
 * Événements de sécurité aux charges identiques à Next.js : {@code SSO_LINK} (compte), {@code LOGIN}
 * ({@code provider}), {@code LOGIN_DENIED} ({@code provider}, e-mail masqué, sans compte). Un seul {@code LOGIN} par
 * connexion : Next.js n'appelle Spring qu'une fois par connexion et réutilise la réponse.
 */
@Service
class SignIn {

    static final String ENTRA = "microsoft-entra-id";
    static final String DEV = "dev";
    private static final int MAX_EMAIL_LENGTH = 320;

    private final AccountRepository accounts;
    private final EntraIdTokens idTokens;
    private final ApplicationEventPublisher events;

    SignIn(AccountRepository accounts, EntraIdTokens idTokens, ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.idTokens = idTokens;
        this.events = events;
    }

    /** Titulaire à prévenir d'une liaison (Next.js envoie l'e-mail tant que le module notification n'est pas basculé). */
    record Notice(String to, String name) {}

    record SignedIn(String id, int sessionVersion, Notice notice) {}

    record DevSignedIn(String id, String name, String email, int sessionVersion) {}

    record DemoAccount(String email, String name, Role role) {}

    /**
     * Connexion Entra. Le jeton d'accès (délégué, de l'API, demandé par l'application web) est déjà vérifié par la chaîne
     * de connexion. Le jeton d'identité doit être valide et désigner la même personne ({@code oid}) ; pas de claim
     * {@code idp} (invités B2B, identités fédérées). Compte reconnu par {@code oid} (refusé s'il est inactif), sinon lié
     * une fois pour toutes par le claim {@code email} (en minuscules, sans espaces) à un compte actif encore sans identité.
     *
     * @throws ApiException.SignInDenied refus, déjà journalisé ({@code LOGIN_DENIED})
     */
    SignedIn entra(Jwt accessToken, String idTokenValue) {
        String oid = lower(accessToken.getClaimAsString("oid"));
        Jwt idToken;
        try {
            idToken = idTokens.verify(idTokenValue);
        } catch (JwtException e) {
            throw denied(null);
        }
        String email = idToken.getClaims().get("email") instanceof String s ? s : null;
        if (oid == null || !oid.equals(lower(idToken.getClaimAsString("oid")))) throw denied(email);
        if (idToken.hasClaim("idp") || accessToken.hasClaim("idp")) throw denied(email);

        Optional<Account> found = accounts.findByEntraOid(oid);
        boolean linkedNow = false;
        if (found.isEmpty()) {
            // Première liaison : claim email uniquement (pas de repli sur preferred_username, modifiable).
            String normalized = email == null ? "" : jsTrim(email).toLowerCase(Locale.ROOT);
            if (normalized.isEmpty() || normalized.length() > MAX_EMAIL_LENGTH) throw denied(email);
            try {
                found = accounts.linkEntra(oid, normalized);
                linkedNow = found.isPresent();
            } catch (DuplicateKeyException e) {
                // Même identité liée à l'instant par une connexion concurrente : compte relu par son oid.
                found = accounts.findByEntraOid(oid);
            }
        }
        Account account = found.filter(Account::active).orElseThrow(() -> denied(email));
        if (linkedNow) events.publishEvent(new SecurityEvent("SSO_LINK", account.id(), Map.of()));
        events.publishEvent(new SecurityEvent("LOGIN", account.id(), Map.of("provider", ENTRA)));
        return new SignedIn(account.id(), account.sessionVersion(), linkedNow ? new Notice(account.email(), account.name()) : null);
    }

    /**
     * Connexion de démo : compte actif par e-mail. Échec (format, inconnu, inactif) : 401 sans distinction, et pas
     * d'événement, comme {@code authorize()} de Next.js (refus sans {@code LOGIN_DENIED}).
     */
    DevSignedIn dev(String email) {
        String normalized = email == null ? "" : email.toLowerCase(Locale.ROOT);
        if (!plausibleEmail(normalized)) throw new ApiException.Unauthenticated();
        Account account = accounts.findByEmail(normalized).filter(Account::active).orElseThrow(ApiException.Unauthenticated::new);
        events.publishEvent(new SecurityEvent("LOGIN", account.id(), Map.of("provider", DEV)));
        return new DevSignedIn(account.id(), account.name(), account.email(), account.sessionVersion());
    }

    List<DemoAccount> demoAccounts() {
        return accounts.activeAccounts().stream().map(a -> new DemoAccount(a.email(), a.name(), a.role())).toList();
    }

    /** {@code LOGIN_DENIED} au format de Next.js : fournisseur et e-mail masqué, sans compte. */
    private ApiException denied(String rawEmail) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("provider", ENTRA);
        details.put("email", EmailMask.mask(rawEmail));
        events.publishEvent(new SecurityEvent("LOGIN_DENIED", null, details));
        return new ApiException.SignInDenied();
    }

    private static boolean plausibleEmail(String s) {
        int at = s.indexOf('@');
        return s.length() <= MAX_EMAIL_LENGTH && at > 0 && at == s.lastIndexOf('@') && at < s.length() - 1
                && s.chars().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    /** {@code String.prototype.trim()} : espaces Unicode, fins de ligne et BOM (comme {@code profile.email.trim()}). */
    static String jsTrim(String s) {
        int start = 0, end = s.length();
        while (start < end && jsWhitespace(s.charAt(start))) start++;
        while (end > start && jsWhitespace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static boolean jsWhitespace(char c) {
        return c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r' || c == '﻿' || Character.isSpaceChar(c);
    }
}
