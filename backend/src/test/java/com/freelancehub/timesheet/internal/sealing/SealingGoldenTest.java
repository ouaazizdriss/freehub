package com.freelancehub.timesheet.internal.sealing;

import static org.assertj.core.api.Assertions.assertThat;

import com.freelancehub.timesheet.internal.sealing.AuthCodes.CodeInput;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Golden test du scellement. Les cas ({@code golden/seal-cases.json}) ont été produits par l'ancienne implémentation
 * TypeScript ({@code src/__tests__/golden-seal-export.test.ts}, {@code src/lib/documents/content.ts}), supprimée en
 * E8b : ils sont figés depuis. L'implémentation Java est désormais la référence ; ne jamais régénérer ces cas.
 * Contenu canonique, empreinte et code doivent rester identiques octet pour octet, sinon les codes des documents déjà
 * émis cesseraient de se vérifier.
 */
class SealingGoldenTest {

    private static final JsonNode GOLDEN = load();

    private static JsonNode load() {
        try (InputStream in = SealingGoldenTest.class.getResourceAsStream("/golden/seal-cases.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Stream<JsonNode> cases() {
        List<JsonNode> list = new ArrayList<>();
        GOLDEN.get("cases").forEach(list::add);
        return list.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void reproduces_typescript_byte_for_byte(JsonNode c) {
        SealedContent content = toContent(c.get("doc"));

        assertThat(content.canonicalJson()).isEqualTo(c.get("canonical").stringValue());
        CodeInput input = CodeInput.of(content);
        assertThat(input.contentHash()).isEqualTo(c.get("contentHash").stringValue());
        String secret = GOLDEN.get("secret").stringValue();
        assertThat(AuthCodes.compute(input, secret)).isEqualTo(c.get("code").stringValue());
        assertThat(AuthCodes.isValid(input, c.get("code").stringValue(), List.of("x".repeat(40), secret))).isTrue();
        assertThat(c.get("code").stringValue()).matches(AuthCodes.PATTERN);
    }

    @Test
    void covers_every_case() {
        assertThat(cases()).hasSize(10);
    }

    @Test
    void a_tampered_status_or_unknown_secret_is_rejected() {
        JsonNode c = GOLDEN.get("cases").get(0);
        CodeInput input = CodeInput.of(toContent(c.get("doc")));
        String code = c.get("code").stringValue();
        CodeInput validated = new CodeInput(input.id(), "VALIDATED", input.contentHash(), input.poNumber(), input.year(), input.month1());
        assertThat(AuthCodes.isValid(validated, code, List.of(GOLDEN.get("secret").stringValue()))).isFalse();
        assertThat(AuthCodes.isValid(input, code, List.of("y".repeat(40)))).isFalse();
    }

    private static SealedContent toContent(JsonNode d) {
        JsonNode r = d.get("rates");
        JsonNode t = d.get("totals");
        List<SealedContent.Day> days = new ArrayList<>();
        for (JsonNode x : d.get("days")) {
            days.add(new SealedContent.Day(x.get("date").stringValue(), x.get("workHalfDays").intValue(),
                    x.get("absenceHalfDays").intValue(), text(x.get("half")), x.get("overtimeHours").intValue(),
                    x.get("onCall").booleanValue(), text(x.get("exceptionReason"))));
        }
        String validatedAt = text(d.get("validatedAt"));
        return new SealedContent(d.get("id").stringValue(), d.get("status").stringValue(), d.get("year").intValue(),
                d.get("month1").intValue(), d.get("freelancerName").stringValue(), text(d.get("company")),
                d.get("missionName").stringValue(), d.get("poNumber").stringValue(), d.get("currency").stringValue(),
                new SealedContent.Rates(r.get("dailyRateCents").intValue(), r.get("overtimeHourlyRateCents").intValue(),
                        r.get("onCallRateCents").intValue()),
                new SealedContent.Totals(t.get("workHalfDays").intValue(), t.get("absenceHalfDays").intValue(),
                        t.get("overtimeHours").intValue(), t.get("onCall").intValue(), t.get("amountCents").longValue()),
                days, text(d.get("signatureKey")), text(d.get("signatureHash")),
                validatedAt == null ? null : Instant.parse(validatedAt), text(d.get("validatedByName")));
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.stringValue();
    }
}
