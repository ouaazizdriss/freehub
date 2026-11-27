package com.freelancehub.audit.internal;

import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.ServiceCaller;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Canal service (ADR-0030) : événements de sécurité détectés par Next.js avant tout appel à Spring (refus du DAL,
 * requête intersite bloquée, refus de connexion que Spring n'a pas vu, déconnexion non enregistrée ;
 * {@code CRON_UNAUTHORIZED} reste admis, bien que la route cron de Next.js ait disparu en E8b). Écrit la même ligne
 * {@code AuditLog} que {@code securityEvent()} de Next.js.
 * <p>
 * Entrée bornée : liste fermée d'actions, clés admises par action (charges de Next.js), valeurs plates (chaîne, booléen,
 * nul, liste courte de chaînes courtes), e-mail obligatoirement masqué. Les messages d'erreur ne citent jamais l'entrée.
 */
@RestController
@RequestMapping("/api/internal/security-events")
class SecurityEventsController {

    /** Actions admises et clés de leurs détails, telles que Next.js les émet. */
    static final Map<String, Set<String>> ACTIONS = Map.of(
            "LOGIN_DENIED", Set.of("provider", "email"),
            "ACCESS_DENIED", Set.of("role", "allowed", "path"),
            "CROSS_SITE_REQUEST_BLOCKED", Set.of("path", "site"),
            "CRON_UNAUTHORIZED", Set.of("ip"),
            "LOGOUT_REVOCATION_FAILED", Set.of());
    static final int MAX_STRING = 256;
    static final int MAX_LIST = 10;
    static final int MAX_ITEM = 64;
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    /** Sortie de {@code maskEmail()} : {@code —}, {@code ***} ou {@code c***@domaine}. */
    private static final Pattern MASKED_EMAIL = Pattern.compile("^(—|\\*\\*\\*|[^@]?\\*\\*\\*@[^@]{1,253})$");

    private final AuditJournal journal;

    SecurityEventsController(AuditJournal journal) {
        this.journal = journal;
    }

    record ForwardedEvent(String action, String actorId, Map<String, Object> details) {}

    @PostMapping
    @Transactional
    ResponseEntity<Void> record(@RequestBody(required = false) ForwardedEvent event) {
        ServiceCaller.current().orElseThrow(ApiException.Forbidden::new);
        Map<String, Object> details = validated(event);
        try {
            journal.recordForwarded(event.action(), event.actorId(), details);
        } catch (DataIntegrityViolationException e) {
            // actorId sans compte (clé étrangère) : rien n'est écrit, comme securityEvent() quand l'écriture échoue.
            throw invalid("actorId");
        }
        return ResponseEntity.noContent().build();
    }

    /** Détails vérifiés, dans l'ordre reçu ; 400 au premier écart. */
    static Map<String, Object> validated(ForwardedEvent event) {
        if (event == null || event.action() == null || !ACTIONS.containsKey(event.action())) throw invalid("action");
        if (event.actorId() != null && !ID.matcher(event.actorId()).matches()) throw invalid("actorId");
        Set<String> keys = ACTIONS.get(event.action());
        Map<String, Object> in = event.details() == null ? Map.of() : event.details();
        if (in.size() > keys.size()) throw invalid("details");
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : in.entrySet()) {
            if (!keys.contains(entry.getKey())) throw invalid("details");
            Object value = entry.getValue();
            if (!flat(value)) throw invalid("details");
            if ("email".equals(entry.getKey()) && value != null && !(value instanceof String s && MASKED_EMAIL.matcher(s).matches()))
                throw invalid("details");
            out.put(entry.getKey(), value);
        }
        return out;
    }

    /** Nul, booléen, chaîne courte, ou liste courte de chaînes courtes ; jamais d'objet imbriqué ni de nombre. */
    private static boolean flat(Object value) {
        if (value == null || value instanceof Boolean) return true;
        if (value instanceof String s) return text(s, MAX_STRING);
        if (value instanceof List<?> list) {
            return list.size() <= MAX_LIST && list.stream().allMatch(item -> item instanceof String s && text(s, MAX_ITEM));
        }
        return false;
    }

    /** jsonb refuse le caractère nul. */
    private static boolean text(String s, int max) {
        return s.length() <= max && s.indexOf('\u0000') < 0;
    }

    private static ApiException invalid(String field) {
        return new ApiException.Validation("Événement de sécurité refusé.",
                List.of(new ApiException.FieldError("/" + field, "Valeur refusée")));
    }
}
