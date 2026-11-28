package com.aerotrack.state;

import com.aerotrack.TestProps;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.model.PositionReport;
import com.aerotrack.state.ApplyResult.Outcome;
import com.aerotrack.validation.ReportValidator;
import com.aerotrack.validation.ReportValidator.Issue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static com.aerotrack.TestProps.report;
import static org.assertj.core.api.Assertions.assertThat;

class InMemoryStateStoreTest {

    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");
    private InMemoryStateStore store;

    @BeforeEach
    void setUp() {
        AeroTrackProperties props = TestProps.defaults();
        Clock clock = Clock.fixed(T0.plusSeconds(5), ZoneOffset.UTC);
        store = new InMemoryStateStore(new ReportValidator(props), clock, props);
    }

    @Test
    void firstPositionAddsAircraft() {
        ApplyResult r = store.apply(report("801723", 19.0, 72.8, T0));
        assertThat(r.outcome()).isEqualTo(Outcome.ADDED);
        AircraftState s = store.get("801723").orElseThrow();
        assertThat(s.version()).isEqualTo(1);
        assertThat(s.trail()).hasSize(1);
    }

    @Test
    void reportWithoutCoordinatesNeverCreatesMarker() {
        PositionReport noPos = report("801723", 19.0, 72.8, T0).withoutPosition();
        assertThat(store.apply(noPos).outcome()).isEqualTo(Outcome.IGNORED_NO_POSITION);
        assertThat(store.size()).isZero();
    }

    @Test
    void samePositionTimeIsDuplicate() {
        store.apply(report("801723", 19.0, 72.8, T0));
        assertThat(store.apply(report("801723", 19.0, 72.8, T0)).outcome()).isEqualTo(Outcome.DUPLICATE);
        assertThat(store.get("801723").orElseThrow().version()).isEqualTo(1);
    }

    @Test
    void olderPositionNeverReplacesNewer() {
        store.apply(report("801723", 19.01, 72.8, T0.plusSeconds(2)));
        ApplyResult r = store.apply(report("801723", 19.00, 72.8, T0));
        assertThat(r.outcome()).isEqualTo(Outcome.OUT_OF_ORDER);
        assertThat(store.get("801723").orElseThrow().lat()).isEqualTo(19.01);
    }

    @Test
    void newerPositionUpdatesAndExtendsTrail() {
        store.apply(report("801723", 19.00, 72.8, T0));
        ApplyResult r = store.apply(report("801723", 19.01, 72.8, T0.plusSeconds(2)));
        assertThat(r.outcome()).isEqualTo(Outcome.UPDATED);
        AircraftState s = store.get("801723").orElseThrow();
        assertThat(s.lat()).isEqualTo(19.01);
        assertThat(s.version()).isEqualTo(2);
        assertThat(s.trail()).hasSize(2);
    }

    @Test
    void trailIsCappedAtConfiguredLength() {
        for (int i = 0; i < 10; i++) {
            store.apply(report("801723", 19.0 + i * 0.01, 72.8, T0.plusSeconds(i)));
        }
        AircraftState s = store.get("801723").orElseThrow();
        assertThat(s.trail()).hasSize(5);
        assertThat(s.trail().getLast().lat()).isEqualTo(19.09, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void newerFieldsMergeWithoutAPosition() {
        store.apply(report("801723", 19.0, 72.8, T0));
        PositionReport base = report("801723", 19.0, 72.8, T0);
        PositionReport fieldsOnly = new PositionReport("801723", "IGO999", null, null, null, null, 7000, null, null,
                null, null, "7700", null, T0.plusSeconds(3), T0.plusSeconds(3), "test", "adsb_icao", false);
        ApplyResult r = store.apply(fieldsOnly);
        assertThat(r.outcome()).isEqualTo(Outcome.UPDATED);
        AircraftState s = store.get("801723").orElseThrow();
        assertThat(s.callsign()).isEqualTo("IGO999");
        assertThat(s.squawk()).isEqualTo("7700");
        assertThat(s.altitudeBaroFt()).isEqualTo(7000);
        assertThat(s.registration()).isEqualTo(base.registration()); // missing in update: kept, never blanked
        assertThat(s.positionTime()).isEqualTo(T0);                   // position untouched
    }

    @Test
    void impossibleJumpIsRejectedButAircraftKept() {
        store.apply(report("801723", 19.0, 72.8, T0));
        ApplyResult r = store.apply(report("801723", 25.0, 72.8, T0.plusSeconds(2)));
        assertThat(r.issues()).contains(Issue.POSITION_JUMP);
        assertThat(store.get("801723").orElseThrow().lat()).isEqualTo(19.0);
    }

    @Test
    void outOfRangeCoordinatesAreStripped() {
        ApplyResult r = store.apply(report("801723", 95.0, 72.8, T0));
        assertThat(r.issues()).contains(Issue.LAT_LON_OUT_OF_RANGE);
        assertThat(r.outcome()).isEqualTo(Outcome.IGNORED_NO_POSITION);
    }

    @Test
    void badIdentityIsRejected() {
        assertThat(store.apply(report("XYZ", 19.0, 72.8, T0)).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(store.apply(report(null, 19.0, 72.8, T0)).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(store.size()).isZero();
    }

    @Test
    void evictsAfterRemovalThresholdAndReportsRemoval() {
        store.apply(report("801723", 19.0, 72.8, T0));
        store.apply(report("801724", 19.0, 72.8, T0.plusSeconds(3)));
        store.drainChanges();

        assertThat(store.evictExpired(T0.plusSeconds(61))).isEqualTo(1);
        ChangeSet changes = store.drainChanges();
        assertThat(changes.removed()).containsEntry("801723", RemovalReason.STALE);
        assertThat(store.get("801724")).isPresent();
    }

    @Test
    void drainCoalescesToNewestState() {
        store.apply(report("801723", 19.00, 72.8, T0));
        store.apply(report("801723", 19.01, 72.8, T0.plusSeconds(1)));
        store.apply(report("801723", 19.02, 72.8, T0.plusSeconds(2)));
        ChangeSet changes = store.drainChanges();
        assertThat(changes.changed()).singleElement().satisfies(s -> assertThat(s.lat()).isEqualTo(19.02));
        assertThat(store.drainChanges().isEmpty()).isTrue();
    }

    @Test
    void queryAndSearch() {
        store.apply(report("801723", 19.0, 72.8, T0));
        store.apply(report("8003b1", 28.5, 77.1, T0));
        assertThat(store.query(new BoundingBox(20, 18, 74, 72), 100)).extracting(AircraftState::icao24)
                .containsExactly("801723");
        assertThat(store.search("igo", 10)).hasSize(2);
        assertThat(store.search("8003", 10)).extracting(AircraftState::icao24).containsExactly("8003b1");
        assertThat(store.search("vtabc", 10)).hasSize(2); // registration ignoring the dash
    }

    @Test
    void gridIndexFollowsAircraftAcrossCellBoundaries() {
        store.apply(report("801723", 19.999, 72.999, T0));
        store.apply(report("801723", 20.001, 73.001, T0.plusSeconds(2))); // about 300 kt, into the next cell both ways
        assertThat(store.query(new BoundingBox(19.99, 19.0, 72.99, 72.0), 10)).isEmpty();
        assertThat(store.query(new BoundingBox(21, 20, 74, 73), 10)).extracting(AircraftState::icao24)
                .containsExactly("801723");
        assertThat(store.nearby(20.0, 73.0, 10, 10)).singleElement()
                .satisfies(n -> assertThat(n.distanceNm()).isLessThan(5));

        store.evictExpired(T0.plusSeconds(120));
        assertThat(store.query(new BoundingBox(21, 20, 74, 73), 10)).isEmpty();
    }

    @Test
    void largeAreaQueryReturnsEachAircraftOnce() {
        for (int i = 0; i < 200; i++) {
            store.apply(report(String.format("b%05x", i), 10 + (i % 20), 70 + (i / 20.0), T0));
        }
        List<AircraftState> all = store.query(new BoundingBox(40, 5, 90, 65), 1000);
        assertThat(all).hasSize(200).doesNotHaveDuplicates();
        assertThat(store.query(new BoundingBox(40, 5, 90, 65), 50)).hasSize(50);
    }
}
