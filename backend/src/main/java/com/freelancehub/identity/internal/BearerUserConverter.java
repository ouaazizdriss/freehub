package com.freelancehub.identity.internal;

import com.freelancehub.identity.Account;
import com.freelancehub.shared.CurrentUser;
import java.util.List;
import java.util.Optional;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * Jeton d'utilisateur vérifié → utilisateur relu en base (ADR-0025). Les jetons de service (ADR-0030) sont reconnus
 * avant, par la plateforme, et n'arrivent jamais ici. Le rôle et l'état actif ne viennent jamais du jeton :
 * un compte désactivé ou dont la session a été révoquée est refusé à la requête suivante.
 * <ul>
 *   <li>Jeton Entra (déjà vérifié par la plateforme : tenant, audience, application web appelante, {@code exp} et
 *       {@code iat} présents) : utilisateur lié par {@code oid}, liaison faite à la première connexion par
 *       {@code POST /api/identity/sign-in/entra} ; refusé s'il a été émis avant la dernière révocation des sessions
 *       ({@code "sessionsRevokedAt"}, E8-SEC-02) : déconnexion, canal service, désactivation… ;</li>
 *   <li>jeton local (développement) : {@code sub} = identifiant applicatif, {@code sv} = version de session.</li>
 * </ul>
 */
@Component
class BearerUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    static final String DEV_ISSUER = "freelance-hub-next-dev";

    private final AccountRepository accounts;

    BearerUserConverter(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Account account = resolve(jwt).filter(Account::active)
                .orElseThrow(() -> new InvalidBearerTokenException("Compte inconnu ou désactivé"));
        CurrentUser user = new CurrentUser(account.id(), account.name(), account.email(), account.role(), account.freelancerId());
        return new UsernamePasswordAuthenticationToken(user, null, List.of(new SimpleGrantedAuthority(account.role().authority())));
    }

    private Optional<Account> resolve(Jwt jwt) {
        if (DEV_ISSUER.equals(jwt.getClaimAsString("iss"))) {
            Object sv = jwt.getClaim("sv");
            return accounts.find(jwt.getSubject())
                    .filter(a -> sv instanceof Number n && n.intValue() == a.sessionVersion());
        }
        String oid = jwt.getClaimAsString("oid");
        if (oid == null) return Optional.empty();
        return accounts.findEntraAccount(oid).filter(a -> !a.revokedFor(jwt.getIssuedAt()))
                .map(AccountRepository.EntraAccount::account);
    }
}
