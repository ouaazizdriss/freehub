package com.freelancehub.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Golden test des e-mails. Les cas ({@code golden/mail-cases.json}) ont été produits par les anciens modèles TypeScript
 * ({@code src/__tests__/golden-mail-export.test.ts}, {@code src/lib/notify.ts}), supprimés en E8b : ils sont figés
 * depuis. L'implémentation Java est désormais la référence ; ne jamais régénérer ces cas. Objets, textes, formats de
 * mois et de date, masquage des adresses et nettoyage des en-têtes restent identiques octet pour octet à ceux que
 * Next.js envoyait.
 */
class MailTemplatesGoldenTest {

    private static final JsonNode GOLDEN = load();
    private static final MailTemplates TEMPLATES = new MailTemplates(GOLDEN.get("appUrl").stringValue());

    private static JsonNode load() {
        try (InputStream in = MailTemplatesGoldenTest.class.getResourceAsStream("/golden/mail-cases.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static Stream<JsonNode> mails() {
        List<JsonNode> list = new ArrayList<>();
        GOLDEN.get("mails").forEach(list::add);
        return list.stream();
    }

    private static String s(JsonNode input, String field) {
        return input.get(field).asString();
    }

    private static String month(JsonNode i) {
        return Fr.month(YearMonth.of(i.get("year").asInt(), i.get("month1").asInt()));
    }

    static Mail render(String template, JsonNode i) {
        return switch (template) {
            case "timesheetValidated" -> TEMPLATES.timesheetValidated(s(i, "to"), s(i, "name"), month(i), s(i, "mission"), s(i, "decidedBy"));
            case "timesheetRejected" -> TEMPLATES.timesheetRejected(s(i, "to"), s(i, "name"), month(i), s(i, "mission"),
                    s(i, "reason"), s(i, "decidedBy"));
            case "timesheetSubmitted" -> TEMPLATES.timesheetSubmitted(s(i, "to"), s(i, "managerName"), s(i, "freelancer"), month(i),
                    s(i, "mission"));
            case "reminder" -> TEMPLATES.reminder(s(i, "to"), s(i, "name"), month(i), Fr.longDate(LocalDate.parse(s(i, "deadline"))),
                    s(i, "kind"));
            case "absenceDeclared" -> TEMPLATES.absenceDeclared(s(i, "to"), s(i, "managerName"), s(i, "freelancer"), s(i, "kind"),
                    LocalDate.parse(s(i, "start")), LocalDate.parse(s(i, "end")));
            case "absenceCancelled" -> TEMPLATES.absenceCancelled(s(i, "to"), s(i, "managerName"), s(i, "freelancer"), s(i, "kind"),
                    LocalDate.parse(s(i, "start")), LocalDate.parse(s(i, "end")));
            case "accountLinked" -> TEMPLATES.accountLinked(s(i, "to"), s(i, "name"));
            default -> throw new IllegalArgumentException(template);
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mails")
    void reproduces_the_typescript_mail_byte_for_byte(JsonNode c) {
        Mail mail = render(c.get("template").stringValue(), c.get("input"));
        JsonNode expected = c.get("expected");
        assertThat(mail.to()).isEqualTo(expected.get("to").stringValue());
        assertThat(mail.subject()).isEqualTo(expected.get("subject").stringValue());
        assertThat(mail.text()).isEqualTo(expected.get("text").stringValue());
    }

    @Test
    void covers_every_template() {
        assertThat(mails().map(c -> c.get("template").stringValue()).distinct())
                .containsExactlyInAnyOrder("timesheetValidated", "timesheetRejected", "timesheetSubmitted", "reminder",
                        "absenceDeclared", "absenceCancelled", "accountLinked");
    }

    @Test
    void months_and_long_dates_match_intl_fr() {
        GOLDEN.get("months").forEach(m -> assertThat(Fr.month(YearMonth.of(m.get("year").asInt(), m.get("month1").asInt())))
                .isEqualTo(m.get("label").stringValue()));
        GOLDEN.get("longDates").forEach(d -> assertThat(Fr.longDate(LocalDate.parse(d.get("date").stringValue())))
                .isEqualTo(d.get("label").stringValue()));
        assertThat(GOLDEN.get("months")).hasSize(13);
    }

    @Test
    void addresses_are_masked_like_mask_email() {
        GOLDEN.get("masks").forEach(m -> assertThat(Masking.email(m.get("input").stringValue()))
                .as(m.get("input").stringValue()).isEqualTo(m.get("output").stringValue()));
    }

    @Test
    void headers_lose_line_breaks_and_are_trimmed_like_javascript() {
        GOLDEN.get("headers").forEach(h -> assertThat(Mailer.header(h.get("input").stringValue()))
                .isEqualTo(h.get("output").stringValue()));
    }
}
