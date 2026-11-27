package com.freelancehub.identity.internal;

import com.freelancehub.identity.Account;
import com.freelancehub.platform.EntraIdTokens;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.EmailMask;
import com.freelancehub.shared.Role;
import com.freelancehub.shared.SecurityEvent;
import java.time.Duration;
import java.time.Instant;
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
    /**
     * Tolérance d'horloge appliquée au seul jeton d'accès d'une nouvelle connexion, face à la borne de révocation
     * (E8-SEC-02) : l'iat d'Entra suit l'horloge d'Entra, en secondes entières, et peut être antidaté (marge d'horloge de
     * 5 minutes de la plateforme d'identité Microsoft). Sans elle, une reconnexion juste après une déconnexion serait
     * refusée. Les jetons émis avant la révocation restent refusés : leur iat précède celui du nouveau jeton.
     */
    static final Duration SIGN_IN_CLOCK_SKEW = Duration.ofMinutes(5);

    private final AccountRepository accounts;
    private final EntraIdTokens idTokens;
    private final ApplicationEventPublisher events;

    SignIn(AccountRepository accounts, EntraIdTokens idTokens, ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.idTokens = idTokens;
        this.events = events;
    }

    /** Titulaire prévenu d'une liaison, rendu dans la réponse ; l'e-mail part du module notification ({@code AccountLinked}). */
    record Notice(String to, String name) {}

    record SignedIn(String id, int sessionVersion, Notice notice) {}

    record DevSignedIn(String id, String name, String email, int sessionVersion) {}

    record DemoAccount(String email, String name, Role role) {}

    /**
     * Connexion Entra. Le jeton d'accès (délégué, de l'API, demandé par l'application web) est déjà vérifié par la chaîne
     * de connexion. Le jeton d'identité doit être valide et désigner la même personne ({@code oid}) ; pas de claim
     * {@code idp} (invités B2B, identités fédérées). Compte reconnu par {@code oid} (refusé s'il est inactif), sinon lié
     * une fois pour toutes par le claim {@code email} (ASCII seulement, en minuscules, sans espaces) à un compte actif
     * encore sans identité. Jeton d'accès émis avant la dernière révocation des sessions : refusé, à la tolérance
     * d'horloge près ({@link #SIGN_IN_CLOCK_SKEW}).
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

        Optional<AccountRepository.EntraAccount> found = accounts.findEntraAccount(oid);
        boolean linkedNow = false;
        if (found.isEmpty()) {
            // Première liaison : claim email uniquement (pas de repli sur preferred_username, modifiable).
            String normalized = linkableEmail(email);
            if (normalized == null) throw denied(email);
            try {
                linkedNow = accounts.linkEntra(oid, normalized).isPresent();
            } catch (DuplicateKeyException e) {
                // Même identité liée à l'instant par une connexion concurrente : compte relu par son oid.
            }
            found = accounts.findEntraAccount(oid);
        }
        AccountRepository.EntraAccount entra = found.filter(a -> a.account().active()).orElseThrow(() -> denied(email));
        admitNewSession(entra, accessToken.getIssuedAt(), email);
        Account account = entra.account();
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

    /**
     * E8-SEC-03 — Adresse de la première liaison : claim {@code email} rogné (comme {@code trim()} de JavaScript), puis
     * refusé s'il contient un caractère hors de l'ASCII imprimable (espace interne compris). La comparaison en base est
     * exacte, après mise en minuscules des seules lettres ASCII : aucun rabattement Unicode ne peut rattacher une adresse
     * à un autre compte (le signe kelvin U+212A, que {@code toLowerCase} ramène à « k », est refusé). {@code null} :
     * adresse absente, trop longue ou refusée.
     */
    static String linkableEmail(String claim) {
        if (claim == null) return null;
        String trimmed = jsTrim(claim);
        if (trimmed.isEmpty() || trimmed.length() > MAX_EMAIL_LENGTH) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < 0x21 || c > 0x7E) return null;
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * E8-SEC-02 — Jeton d'accès d'une nouvelle connexion face à la borne de révocation des sessions. Émis après elle :
     * admis. Émis au plus {@link #SIGN_IN_CLOCK_SKEW} avant (horloge d'Entra) : admis, et la borne est ramenée à son iat,
     * sinon la nouvelle session serait refusée par l'API ; les jetons antérieurs à la révocation, d'iat plus ancien,
     * restent refusés. Plus ancien encore : jeton d'avant la révocation, connexion refusée.
     */
    private void admitNewSession(AccountRepository.EntraAccount entra, Instant issuedAt, String email) {
        Instant cutoff = entra.sessionsRevokedAt();
        if (cutoff == null || (issuedAt != null && !issuedAt.isBefore(cutoff))) return;
        if (issuedAt == null || issuedAt.isBefore(cutoff.minus(SIGN_IN_CLOCK_SKEW))) throw denied(email);
        accounts.lowerSessionsRevokedAt(entra.account().id(), cutoff, issuedAt);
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
