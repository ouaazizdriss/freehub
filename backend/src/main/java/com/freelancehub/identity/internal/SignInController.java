package com.freelancehub.identity.internal;

import com.freelancehub.platform.ClientIp;
import com.freelancehub.platform.RateLimits;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.ServiceCaller;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Connexion par Spring (ADR-0030) : Next.js n'a plus besoin de la base pour reconnaître un compte. Limite « login »
 * (20 / 5 min) par adresse du visiteur ({@code X-Client-IP} transmis par Next.js), appliquée par Spring seul.
 */
@RestController
@RequestMapping("/api/identity/sign-in")
class SignInController {

    private final SignIn signIn;
    private final RateLimits rateLimits;
    private final Environment env;

    SignInController(SignIn signIn, RateLimits rateLimits, Environment env) {
        this.signIn = signIn;
        this.rateLimits = rateLimits;
        this.env = env;
    }

    record EntraSignInRequest(String idToken) {}

    record DevSignInRequest(String email) {}

    /**
     * Connexion Entra : jeton d'accès délégué de l'utilisateur en Bearer (vérifié par la chaîne de connexion, même pour
     * un {@code oid} pas encore lié), jeton d'identité dans le corps. 403 {@code /problems/sign-in-denied} : refus déjà
     * journalisé ; 401 : jeton d'accès refusé, rien n'est journalisé par Spring.
     */
    @PostMapping("/entra")
    SignIn.SignedIn entra(@AuthenticationPrincipal Jwt accessToken, @RequestBody(required = false) EntraSignInRequest body,
            HttpServletRequest request) {
        if (accessToken == null) throw new ApiException.Unauthenticated();
        rateLimits.check(RateLimits.Limit.LOGIN, ClientIp.of(request));
        return signIn.entra(accessToken, body == null ? null : body.idToken());
    }

    /** Connexion de démo : compte actif par e-mail ; 401 sans distinction sinon. */
    @PostMapping("/dev")
    SignIn.DevSignedIn dev(@RequestBody(required = false) DevSignInRequest body, HttpServletRequest request) {
        requireDevelopmentService();
        rateLimits.check(RateLimits.Limit.LOGIN, ClientIp.of(request));
        return signIn.dev(body == null ? null : body.email());
    }

    /** Comptes proposés par la page de connexion de démo (locale), sans accès de Next.js à la base. */
    @GetMapping("/dev")
    List<SignIn.DemoAccount> demoAccounts() {
        requireDevelopmentService();
        return signIn.demoAccounts();
    }

    /**
     * Défense en profondeur : l'autorisation exige déjà le jeton de service local (autorité {@code SERVICE_DEV}), qui
     * n'existe pas quand les jetons de développement sont désactivés ; jamais sous le profil {@code prod}.
     */
    private void requireDevelopmentService() {
        boolean devService = ServiceCaller.current().map(ServiceCaller::development).orElse(false);
        if (!devService || env.acceptsProfiles(Profiles.of("prod"))) throw new ApiException.NotFound();
    }
}
