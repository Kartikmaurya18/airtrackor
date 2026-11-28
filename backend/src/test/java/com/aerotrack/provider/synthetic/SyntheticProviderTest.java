package com.aerotrack.provider.synthetic;

import com.aerotrack.TestProps;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.state.ApplyResult;
import com.aerotrack.state.InMemoryStateStore;
import com.aerotrack.validation.ReportValidator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SyntheticProviderTest {

    /** A clock the test can move forward. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-28T12:00:00Z");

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
            return now;
        }
    }

    @Test
    void producesLabelledSyntheticAircraftThatMove() {
        MutableClock clock = new MutableClock();
        SyntheticProvider provider = new SyntheticProvider(TestProps.synthetic(100, 0), clock);

        List<PositionReport> first = provider.poll();
        clock.now = clock.now.plusSeconds(5);
        List<PositionReport> second = provider.poll();

        assertThat(first).hasSize(100);
        assertThat(first).allSatisfy(r -> {
            assertThat(r.synthetic()).isTrue();
            assertThat(r.source()).isEqualTo("synthetic");
            assertThat(r.callsign()).startsWith("SIM");
            assertThat(r.icao24()).matches("f[0-9a-f]{5}");
            assertThat(r.hasPosition()).isTrue();
        });
        long moved = java.util.stream.IntStream.range(0, 100)
                .filter(i -> !first.get(i).lat().equals(second.get(i).lat())).count();
        assertThat(moved).isGreaterThan(90);
    }

    @Test
    void faultInjectionExercisesValidation() {
        MutableClock clock = new MutableClock();
        AeroTrackProperties props = TestProps.synthetic(500, 1.0);
        SyntheticProvider provider = new SyntheticProvider(props, clock);
        InMemoryStateStore store = new InMemoryStateStore(new ReportValidator(props), clock, props);

        Map<ApplyResult.Outcome, Integer> counts = new EnumMap<>(ApplyResult.Outcome.class);
        for (int i = 0; i < 5; i++) {
            for (PositionReport r : provider.poll()) {
                counts.merge(store.apply(r).outcome(), 1, Integer::sum);
            }
            clock.now = clock.now.plus(Duration.ofSeconds(1));
        }
        assertThat(store.size()).isEqualTo(500);
        assertThat(counts.getOrDefault(ApplyResult.Outcome.DUPLICATE, 0)).isPositive();
        assertThat(counts.getOrDefault(ApplyResult.Outcome.OUT_OF_ORDER, 0)).isPositive();
    }
}
