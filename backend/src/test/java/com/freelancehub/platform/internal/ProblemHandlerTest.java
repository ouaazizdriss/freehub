package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.freelancehub.shared.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Problèmes de capacité (E8-SEC-05) : 503 {@code /problems/busy} avec Retry-After, distinct de la limite de débit. */
class ProblemHandlerTest {

    @Test
    void busy_is_a_503_to_retry_shortly() {
        ProblemHandler handler = new ProblemHandler(event -> {});
        MockHttpServletRequest req = new MockHttpServletRequest("PUT", "/api/compliance/signature");
        var busy = handler.api(new ApiException.Busy("Trop de dépôts d'image en cours : réessayez dans quelques secondes."), req);
        assertThat(busy.getStatusCode().value()).isEqualTo(503);
        assertThat(busy.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        assertThat(busy.getBody()).containsEntry("type", "/problems/busy").containsEntry("status", 503);
        var limited = handler.api(new ApiException.RateLimited(), req);
        assertThat(limited.getStatusCode().value()).isEqualTo(429);
        assertThat(limited.getHeaders().getFirst("Retry-After")).isEqualTo("60");
    }
}
