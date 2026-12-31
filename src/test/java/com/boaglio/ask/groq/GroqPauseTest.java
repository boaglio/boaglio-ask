package com.boaglio.ask.groq;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.openai.core.http.Headers;
import com.openai.errors.RateLimitException;

class GroqPauseTest {

    Instant now = Instant.parse("2026-12-31T10:00:00Z");
    final GroqPause pause = new GroqPause(new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    static RuntimeException limit(String retryAfter) {
        var headers = Headers.builder();
        if (retryAfter != null) {
            headers.put("Retry-After", retryAfter);
        }
        return RateLimitException.builder().headers(headers.build()).build();
    }

    @ParameterizedTest
    @CsvSource({"20,20", "1500,1500", "0.4,1", "36000,3600", ",60", "0,60", "-5,60", "NaN,60", "soon,60"})
    void waitsForTheTimeThatGroqAsks(String retryAfter, long seconds) {
        assertThat(pause.startIfLimit(new IllegalStateException(limit(retryAfter)))).isTrue();
        assertThat(pause.secondsLeft()).isEqualTo(seconds);
        now = now.plusSeconds(seconds).minusMillis(1);
        assertThat(pause.active()).isTrue();
        now = now.plusMillis(1);
        assertThat(pause.active()).isFalse();
        assertThat(pause.secondsLeft()).isZero();
    }

    @Test
    void otherErrorsDoNotStartAPause() {
        assertThat(pause.startIfLimit(new IllegalStateException("connection reset"))).isFalse();
        assertThat(pause.active()).isFalse();
    }
}
