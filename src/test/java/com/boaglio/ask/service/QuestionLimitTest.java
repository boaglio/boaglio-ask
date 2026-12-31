package com.boaglio.ask.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.boaglio.ask.config.AskProperties;

class QuestionLimitTest {

    /** 2 an hour, 3 a day. */
    static final AskProperties PROPS = new AskProperties("https://boaglio.com", "", "", "", "", "", Duration.ofHours(1), 2, 3);
    Instant now = Instant.parse("2026-12-30T10:00:00Z");
    final QuestionLimit limit = new QuestionLimit(PROPS, new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    @Test
    void limitsEachAddressByHourAndEverybodyByDay() {
        assertThat(limit.take("a")).isTrue();
        assertThat(limit.take("a")).isTrue();
        assertThat(limit.take("a")).isFalse();
        now = now.plus(Duration.ofHours(1));
        assertThat(limit.take("a")).isTrue();
        assertThat(limit.take("b")).as("the day is over").isFalse();
        now = now.plus(Duration.ofDays(1));
        assertThat(limit.take("b")).isTrue();
    }
}
