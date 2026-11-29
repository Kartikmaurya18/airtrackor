package com.aerotrack.api;

import com.aerotrack.TestProps;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    static final class TestClock extends Clock {
        long ms = Instant.parse("2026-11-29T06:00:00Z").toEpochMilli();

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(ms);
        }
    }

    @Test
    void burstThenRefillAtTheConfiguredRate() {
        TestClock clock = new TestClock();
        // TestProps: 60 per minute (one per second), burst 3
        RateLimitFilter f = new RateLimitFilter(TestProps.defaults(), clock, new SimpleMeterRegistry());
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isBetween(1L, 1000L); // empty: wait about a second
        assertThat(f.take("b")).isZero();               // other clients have their own bucket

        clock.ms += 1_000;
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isPositive();

        clock.ms += 60_000; // refills, but never beyond the burst
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isZero();
        assertThat(f.take("a")).isPositive();
    }
}
