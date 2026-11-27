package com.freelancehub.platform;

import com.freelancehub.shared.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Limitation de débit à fenêtre fixe dans la table "RateLimit", avec les mêmes clés que Next.js
 * ({@code src/lib/rate-limit.ts}) : les deux backends partagent les compteurs pendant la coexistence.
 */
@Service
public class RateLimits {

    public enum Limit {
        LOGIN("login", 20, 300),
        VERIFY("verify", 30, 60),
        PDF("pdf", 60, 600),
        XLSX("xlsx", 60, 600),
        MONTHLY_EXPORT("monthlyExport", 10, 600),
        RGPD_EXPORT("rgpdExport", 5, 3600),
        SIGNATURE_UPLOAD("signatureUpload", 10, 3600);

        final String key;
        final int max;
        final int windowSeconds;

        Limit(String key, int max, int windowSeconds) {
            this.key = key;
            this.max = max;
            this.windowSeconds = windowSeconds;
        }
    }

    private final JdbcClient jdbc;

    public RateLimits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Compte l'appel ; 429 si la limite de la fenêtre courante est dépassée. */
    public void check(Limit limit, String subject) {
        if (!allow(limit, subject)) throw new ApiException.RateLimited();
    }

    public boolean allow(Limit limit, String subject) {
        long windowMs = limit.windowSeconds * 1000L;
        Instant windowStart = Instant.ofEpochMilli(System.currentTimeMillis() / windowMs * windowMs);
        Integer count = jdbc.sql("""
                INSERT INTO "RateLimit" ("key", "windowStart", "count") VALUES (:key, :start, 1)
                ON CONFLICT ("key", "windowStart") DO UPDATE SET "count" = "RateLimit"."count" + 1
                RETURNING "count"
                """)
                .param("key", limit.key + ":" + subject)
                .param("start", Timestamp.from(windowStart))
                .query(Integer.class).single();
        if (ThreadLocalRandom.current().nextInt(100) == 0) {
            jdbc.sql("DELETE FROM \"RateLimit\" WHERE \"windowStart\" < :before")
                    .param("before", Timestamp.from(Instant.now().minusSeconds(86_400))).update();
        }
        return count <= limit.max;
    }
}
