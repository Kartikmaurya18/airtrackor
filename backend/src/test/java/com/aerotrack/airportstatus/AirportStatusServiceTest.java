package com.aerotrack.airportstatus;

import com.aerotrack.TestProps;
import com.aerotrack.airport.Airport;
import com.aerotrack.airport.Runway;
import com.aerotrack.airportstatus.AirportStatusService.AirportStatus;
import com.aerotrack.airportstatus.AirportStatusService.Level;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.Geo;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.synthetic.SyntheticProvider;
import com.aerotrack.state.InMemoryStateStore;
import com.aerotrack.validation.ReportValidator;
import com.aerotrack.weather.MetarService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AirportStatusServiceTest {

    static final Airport BOM = new Airport(1, "VABB", "large_airport", "Chhatrapati Shivaji Maharaj International",
            "VABB", "BOM", "Mumbai", "IN", "IN-MM", 39, true, 19.0887, 72.8679);
    static final List<Runway> RUNWAYS = List.of(
            new Runway(1, "VABB", 11511, false, "09", 19.0884, 72.848, 89.0, "27", 19.0889, 72.881104, 269.0),
            new Runway(2, "VABB", 9419, false, "14", 19.0985, 72.8573, 134.2, "32", 19.0801, 72.8772, 314.2));

    /** A clock the test moves forward. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-11-29T06:00:00Z");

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

    private final TestClock clock = new TestClock();
    private final TrackHistory history = new TrackHistory();
    private final AeroTrackProperties props = TestProps.defaults();
    private final AirportStatusService service = new AirportStatusService(history,
            new MetarService(props, JsonMapper.builder().build(), clock), clock);

    private void at(String id, int second, double lat, double lon, Integer alt, Boolean ground, Double track, Integer vrate) {
        Instant t = clock.now.plusSeconds(second);
        history.record(new AircraftState(id, "SIM" + id.substring(3), null, null, lat, lon, alt, ground, 150.0, track,
                vrate, null, t, t, t, "synthetic", "synthetic", true, 1, List.of()));
    }

    private AirportStatus statusAt(int second) {
        clock.now = clock.now.plusSeconds(second);
        return service.status(BOM, RUNWAYS, true);
    }

    @Test
    void detectsHoldingAndHowLongItHasLasted() {
        double[] fix = Geo.destination(BOM.lat(), BOM.lon(), 45, 18);
        for (int s = 0; s <= 600; s += 5) { // 10 minutes circling a 3 nm radius at 3 degrees per second
            double angle = (s * 1.0) % 360;
            double[] p = Geo.destination(fix[0], fix[1], angle, 3);
            at("f20001", s, p[0], p[1], 9_000, null, Geo.normalizeDeg(angle + 90), 0);
        }
        AirportStatus st = statusAt(600);
        assertThat(st.holding().count()).isEqualTo(1);
        assertThat(st.holding().longestMinutes()).isBetween(9, 11);
        assertThat(st.level()).isEqualTo(Level.DELAYS_LIKELY); // holding 10 minutes
        assertThat(st.inbound()).isZero();
    }

    @Test
    void straightFlightIsNotHolding() {
        for (int s = 0; s <= 600; s += 5) {
            double[] p = Geo.destination(BOM.lat(), BOM.lon(), 0, 40 - s * 0.04);
            at("f20002", s, p[0], p[1], 9_000, null, 180.0, 0);
        }
        assertThat(statusAt(600).holding().count()).isZero();
    }

    @Test
    void arrivalOnRunway27() {
        // From 10 nm east, on the extended centreline, 3 degree glide path, touching down at the threshold.
        for (int s = 0; s <= 240; s += 5) {
            double nm = 10 - s * (10.0 / 240);
            double[] p = Geo.destination(19.0889, 72.881104, 89, nm);
            boolean landed = nm < 0.2;
            at("f20003", s, p[0], p[1], landed ? null : (int) (39 + nm * 318), landed ? true : null, 269.0, -800);
        }
        AirportStatus st = statusAt(240);
        assertThat(st.last15Minutes().arrivals()).isEqualTo(1);
        assertThat(st.runways()).first().satisfies(r -> {
            assertThat(r.runway()).isEqualTo("27");
            assertThat(r.arrivals()).isPositive();
        });
    }

    @Test
    void departureFromRunway27() {
        for (int s = 0; s <= 180; s += 5) {
            double nm = s * (8.0 / 180);
            double[] p = Geo.destination(19.0889, 72.881104, 269, nm);
            boolean ground = s < 20;
            at("f20004", s, p[0], p[1], ground ? null : 39 + (s - 20) * 35, ground ? true : null, 269.0, 2_000);
        }
        AirportStatus st = statusAt(180);
        assertThat(st.last15Minutes().departures()).isEqualTo(1);
        assertThat(st.last15Minutes().arrivals()).isZero();
        assertThat(st.runways()).first().satisfies(r -> assertThat(r.departures()).isPositive());
    }

    @Test
    void goAroundIsNotCountedAsArrivalOrDeparture() {
        int s = 0;
        for (; s <= 200; s += 5) { // approach down to about 300 ft
            double nm = 6 - s * (5.0 / 200);
            double[] p = Geo.destination(19.0889, 72.881104, 89, nm);
            at("f20005", s, p[0], p[1], (int) (39 + Math.max(260, nm * 318)), null, 269.0, -800);
        }
        for (int c = 5; c <= 120; c += 5) { // climb away to about 3,000 ft
            double[] p = Geo.destination(19.0889, 72.881104, 269, c * 0.02);
            at("f20005", s + c, p[0], p[1], 300 + c * 25, null, 269.0, 2_000);
        }
        AirportStatus st = statusAt(s + 120);
        assertThat(st.last15Minutes().goArounds()).isEqualTo(1);
        assertThat(st.last15Minutes().arrivals()).isZero();
        assertThat(st.last15Minutes().departures()).isZero();
    }

    @Test
    void noAircraftMeansNoData() {
        AirportStatus st = statusAt(0);
        assertThat(st.level()).isEqualTo(Level.NO_DATA);
        assertThat(st.headline()).contains("Coverage may be missing");
    }

    @Test
    void simulatedMumbaiScenarioShowsHoldingRunway27AndMovements() {
        // 15 simulated minutes of the scenario, through the real store and history.
        AeroTrackProperties.Synthetic base = props.synthetic();
        AeroTrackProperties scenarioProps = new AeroTrackProperties(props.source(), props.freshness(), props.state(),
                new AeroTrackProperties.Synthetic(1, base.centerLat(), base.centerLon(), base.radiusNm(),
                        base.pollInterval(), 7, 0, TestProps.scenario(true)),
                props.adsbfi(), props.realtime(), props.history(), props.airports(), props.flightInfo(), props.weather(),
                props.rateLimit());
        SyntheticProvider sim = new SyntheticProvider(scenarioProps, clock);
        InMemoryStateStore store = new InMemoryStateStore(new ReportValidator(scenarioProps), clock, scenarioProps);
        for (int s = 0; s < 15 * 60; s++) {
            for (PositionReport r : sim.poll()) {
                store.apply(r);
            }
            history.onChanges(store.drainChanges());
            clock.now = clock.now.plus(Duration.ofSeconds(1));
        }
        AirportStatus st = service.status(BOM, RUNWAYS, true);
        assertThat(st.holding().count()).isGreaterThanOrEqualTo(3);
        assertThat(st.runwayInUse()).isEqualTo("27");
        assertThat(st.last15Minutes().arrivals()).isPositive();
        assertThat(st.last15Minutes().departures()).isPositive();
        assertThat(st.level()).isEqualTo(Level.DELAYS_LIKELY);
        assertThat(st.notes()).anyMatch(n -> n.contains("simulated"));
    }
}
