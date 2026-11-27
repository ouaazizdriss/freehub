package com.freelancehub.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdsTest {

    @Test
    void ids_are_uuid_v7_and_time_ordered() {
        UUID a = Ids.uuidV7(1_700_000_000_000L);
        UUID b = Ids.uuidV7(1_700_000_000_001L);
        assertThat(a.version()).isEqualTo(7);
        assertThat(a.variant()).isEqualTo(2);
        assertThat(a.toString().compareTo(b.toString())).isNegative();
        assertThat(a.getMostSignificantBits() >>> 16).isEqualTo(1_700_000_000_000L);
    }

    @Test
    void previous_secrets_drop_short_and_current_ones() {
        String cur = "c".repeat(32);
        assertThat(Secrets.previous(" " + "a".repeat(32) + ", short," + cur + ",", cur)).containsExactly("a".repeat(32));
        assertThat(Secrets.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(Secrets.constantTimeEquals("abc", "abcd")).isFalse();
    }
}
