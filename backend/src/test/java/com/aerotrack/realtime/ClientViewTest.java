package com.aerotrack.realtime;

import com.aerotrack.TestProps;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.state.ChangeSet;
import com.aerotrack.state.InMemoryStateStore;
import com.aerotrack.state.RemovalReason;
import com.aerotrack.validation.ReportValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static com.aerotrack.TestProps.report;
import static org.assertj.core.api.Assertions.assertThat;

class ClientViewTest {

    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");
    private static final BoundingBox MUMBAI = new BoundingBox(20, 18, 74, 72);

    private InMemoryStateStore store;
    private ClientView view;

    @BeforeEach
    void setUp() {
        AeroTrackProperties props = TestProps.defaults();
        store = new InMemoryStateStore(new ReportValidator(props), Clock.fixed(T0.plusSeconds(120), ZoneOffset.UTC), props);
        view = new ClientView();
        store.apply(report("801723", 19.0, 72.8, T0));   // inside
        store.apply(report("8003b1", 28.5, 77.1, T0));   // Delhi, outside
        store.drainChanges();
    }

    private AircraftState move(String id, double lat, double lon, int second) {
        store.apply(report(id, lat, lon, T0.plusSeconds(second)));
        return store.get(id).orElseThrow();
    }

    @Test
    void subscribeProducesSnapshotOfViewportOnly() {
        view.subscribe("s1", MUMBAI);
        var out = (ClientView.Snapshot) view.next(store, 100);
        assertThat(out.subId()).isEqualTo("s1");
        assertThat(out.seq()).isEqualTo(1);
        assertThat(out.aircraft()).extracting(AircraftState::icao24).containsExactly("801723");
        assertThat(view.next(store, 100)).isNull();
    }

    @Test
    void changesInsideViewportBecomeUpdatesWithNewestStateOnly() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        AircraftState a1 = move("801723", 19.01, 72.8, 1);
        AircraftState a2 = move("801723", 19.02, 72.8, 2);
        view.merge(new ChangeSet(List.of(a1), Map.of()));
        view.merge(new ChangeSet(List.of(a2), Map.of())); // client was slow: a1 is superseded
        var out = (ClientView.Update) view.next(store, 100);
        assertThat(out.upserts()).singleElement().satisfies(s -> assertThat(s.lat()).isEqualTo(19.02));
        assertThat(out.seq()).isEqualTo(2);
        assertThat(view.supersededCount()).isEqualTo(1);
    }

    @Test
    void changesOutsideViewportAreNotSent() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        AircraftState delhi = move("8003b1", 28.51, 77.1, 1);
        assertThat(view.merge(new ChangeSet(List.of(delhi), Map.of()))).isFalse();
        assertThat(view.next(store, 100)).isNull();
    }

    @Test
    void aircraftLeavingViewportIsRemovedWithReason() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        // 1.2 degrees in 45 s is implausible, but the previous fix is outside the 30 s jump-check window.
        AircraftState gone = move("801723", 19.0, 74.01, 45);
        view.merge(new ChangeSet(List.of(gone), Map.of()));
        var out = (ClientView.Update) view.next(store, 100);
        assertThat(out.upserts()).isEmpty();
        assertThat(out.removes()).containsEntry("801723", RemovalReason.LEFT_VIEWPORT);
        assertThat(view.knownCount()).isZero();
    }

    @Test
    void staleRemovalOnlySentForAircraftTheClientHas() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        view.merge(new ChangeSet(List.of(), Map.of("801723", RemovalReason.STALE, "8003b1", RemovalReason.STALE)));
        var out = (ClientView.Update) view.next(store, 100);
        assertThat(out.removes()).containsExactly(Map.entry("801723", RemovalReason.STALE));
    }

    @Test
    void resubscribeDiscardsPendingAndSendsFreshSnapshot() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        view.merge(new ChangeSet(List.of(move("801723", 19.01, 72.8, 1)), Map.of()));
        view.subscribe("s2", new BoundingBox(29, 28, 78, 77));
        var out = (ClientView.Snapshot) view.next(store, 100);
        assertThat(out.subId()).isEqualTo("s2");
        assertThat(out.aircraft()).extracting(AircraftState::icao24).containsExactly("8003b1");
        assertThat(view.next(store, 100)).isNull();
    }

    @Test
    void snapshotIsCappedAndFlaggedTruncated() {
        store.apply(report("801724", 19.1, 72.9, T0));
        view.subscribe("s1", MUMBAI);
        var out = (ClientView.Snapshot) view.next(store, 1);
        assertThat(out.aircraft()).hasSize(1);
        assertThat(out.truncated()).isTrue();
    }

    @Test
    void zoomedOutClientGetsNewestStateOncePerInterval() {
        view.subscribe("s1", MUMBAI, 3_000);
        assertThat(view.next(store, 100, 0)).isInstanceOf(ClientView.Snapshot.class);

        view.merge(new ChangeSet(List.of(move("801723", 19.01, 72.8, 1)), Map.of()));
        assertThat(view.next(store, 100, 1_000)).isNull();          // too early: held back
        view.merge(new ChangeSet(List.of(move("801723", 19.02, 72.8, 2)), Map.of()));
        assertThat(view.next(store, 100, 2_999)).isNull();

        var out = (ClientView.Update) view.next(store, 100, 3_000);  // interval passed: newest state only
        assertThat(out.upserts()).singleElement().satisfies(s -> assertThat(s.lat()).isEqualTo(19.02));
        assertThat(view.next(store, 100, 3_001)).isNull();
    }

    @Test
    void indexedMergeMatchesWhenManyAircraftChange() {
        view.subscribe("s1", MUMBAI);
        view.next(store, 100);
        // 50 aircraft change elsewhere; only the one inside the viewport is sent.
        List<AircraftState> changed = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
            store.apply(report(String.format("a%05x", i), 25 + i * 0.1, 80, T0.plusSeconds(1)));
            changed.add(store.get(String.format("a%05x", i)).orElseThrow());
        }
        changed.add(move("801723", 19.01, 72.8, 1));
        view.merge(new ChangeSet(changed, Map.of()));
        var out = (ClientView.Update) view.next(store, 100);
        assertThat(out.upserts()).extracting(AircraftState::icao24).containsExactly("801723");
    }

    @Test
    void nothingIsSentBeforeSubscribe() {
        assertThat(view.merge(new ChangeSet(List.of(move("801723", 19.01, 72.8, 1)), Map.of()))).isFalse();
        assertThat(view.next(store, 100)).isNull();
    }
}
