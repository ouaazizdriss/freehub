package com.freelancehub.gdpr.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Sorties attendues : celles de {@code JSON.stringify(valeur, null, 2)} et de {@code Date.prototype.toJSON} (Node 24). */
class JsJsonTest {

    private static String number(double d) {
        StringBuilder out = new StringBuilder();
        JsJson.number(out, d);
        return out.toString();
    }

    @Test
    void indents_like_json_stringify_with_two_spaces() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("d", null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", List.of());
        m.put("b", Map.of());
        m.put("c", List.of(1, inner, true, "x"));
        assertThat(JsJson.stringify(m)).isEqualTo("""
                {
                  "a": [],
                  "b": {},
                  "c": [
                    1,
                    {
                      "d": null
                    },
                    true,
                    "x"
                  ]
                }""");
    }

    @Test
    void numbers_follow_number_to_string() {
        assertThat(number(0.000001)).isEqualTo("0.000001");
        assertThat(number(1.5e-6)).isEqualTo("0.0000015");
        assertThat(number(1e-7)).isEqualTo("1e-7");
        assertThat(number(-5e-7)).isEqualTo("-5e-7");
        assertThat(number(0.1 + 0.2)).isEqualTo("0.30000000000000004");
        assertThat(number(123.456)).isEqualTo("123.456");
        assertThat(number(100.0)).isEqualTo("100");
        assertThat(number(1e21)).isEqualTo("1e+21");
        assertThat(number(2.5e25)).isEqualTo("2.5e+25");
        assertThat(number(1.2345678901234568e20)).isEqualTo("123456789012345680000");
        assertThat(number(-0.0)).isEqualTo("0");
        assertThat(number(Double.NaN)).isEqualTo("null");
        assertThat(JsJson.stringify(new BigInteger("9007199254740993"))).isEqualTo("9007199254740992");
        assertThat(JsJson.stringify(9007199254740991L)).isEqualTo("9007199254740991");
    }

    @Test
    void strings_are_quoted_like_quote_json_string() {
        assertThat(JsJson.stringify("a\"b\\c\n\t\u0001\u007f é")).isEqualTo("\"a\\\"b\\\\c\\n\\t\\u0001\u007f é\"");
        assertThat(JsJson.stringify("\ud800x\udc00")).isEqualTo("\"\\ud800x\\udc00\"");
        assertThat(JsJson.stringify("😀")).isEqualTo("\"😀\"");
    }

    @Test
    void dates_are_iso_utc_with_milliseconds() {
        assertThat(JsJson.iso(Instant.parse("2026-11-24T10:22:33Z"))).isEqualTo("2026-11-24T10:22:33.000Z");
        assertThat(JsJson.iso(Instant.parse("2026-11-24T10:22:33.123456Z"))).isEqualTo("2026-11-24T10:22:33.123Z");
        assertThat(JsJson.iso(LocalDate.of(2026, 10, 1))).isEqualTo("2026-10-01T00:00:00.000Z");
        assertThat(JsJson.iso((Instant) null)).isNull();
    }
}
