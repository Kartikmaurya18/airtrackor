package com.aerotrack.history;

import com.aerotrack.TestProps;
import com.aerotrack.model.AircraftState;
import com.aerotrack.state.ChangeSet;
import com.aerotrack.state.RemovalReason;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HistorySamplerTest {

    private static final Instant T0 = Instant.parse("2026-11-29T06:00:00Z");

    private final List<HistoryRow> written = new ArrayList<>();
    private final HistorySampler sampler;

    HistorySamplerTest() {
        HistoryWriter writer = mock(HistoryWriter.class);
        when(writer.offer(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> written.add(inv.getArgument(0)));
        sampler = new HistorySampler(writer, TestProps.defaults());
    }

    private static AircraftState state(String source, int second, double track, int altitude, Boolean onGround) {
        return new AircraftState("801723", "IGO1", null, null, 19.0, 72.8, altitude, onGround, 250.0, track, 0, null,
                T0.plusSeconds(second), T0.plusSeconds(second), T0.plusSeconds(second), source, source,
                "synthetic".equals(source), 1, List.of());
    }

    private void feed(AircraftState s) {
        sampler.onChanges(new ChangeSet(List.of(s), Map.of()));
    }

    @Test
    void recordsOnePointPerIntervalWhileNothingChanges() {
        for (int t = 0; t <= 30; t++) {
            feed(state("synthetic", t, 90, 5000, null));
        }
        assertThat(written).extracting(r -> r.positionTime().getEpochSecond() - T0.getEpochSecond())
                .containsExactly(0L, 10L, 20L, 30L);
    }

    @Test
    void recordsEarlyOnTurnClimbOrLanding() {
        feed(state("synthetic", 0, 90, 5000, null));
        feed(state("synthetic", 2, 110, 5000, null));    // 20 degree turn
        feed(state("synthetic", 4, 112, 6200, null));    // 1,200 ft climb
        feed(state("synthetic", 5, 112, 6300, null));    // nothing significant
        feed(state("synthetic", 6, 112, 6300, true));    // ground/air change
        assertThat(written).hasSize(4);
    }

    @Test
    void neverStoresSourcesWhoseTermsForbidIt() {
        feed(state("adsb.fi", 0, 90, 5000, null));
        assertThat(written).isEmpty();
    }

    @Test
    void forgetsRemovedAircraft() {
        feed(state("synthetic", 0, 90, 5000, null));
        sampler.onChanges(new ChangeSet(List.of(), Map.of("801723", RemovalReason.STALE)));
        feed(state("synthetic", 1, 90, 5000, null)); // seen again: first point of a new appearance
        assertThat(written).hasSize(2);
    }
}
