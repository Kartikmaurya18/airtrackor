package com.aerotrack.analytics;

import com.aerotrack.airport.Airport;
import com.aerotrack.history.HistoryRepository.Point;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class FlightStatsTest {

    private static final Instant T0 = Instant.parse("2026-12-06T00:00:00Z");
    private static final Airport VABB = new Airport(1, "VABB", "large_airport", "Chhatrapati Shivaji Maharaj International",
            "VABB", "BOM", "Mumbai", "IN", "IN-MH", 39, true, 19.0887, 72.8679);

    private static Point p(int minute, double lat, Integer alt, Boolean ground, Double speed) {
        return new Point(T0.plusSeconds(minute * 60L), lat, 72.9, alt, ground, speed, 0.0, 0, "X", "synthetic", true);
    }

    private static Optional<Airport> noAirport(double lat, double lon) {
        return Optional.empty();
    }

    @Test
    void distanceTimeSpeedAndAltitudeFromKnownNumbers() {
        // Half a degree of latitude is 30 nm; 5 minutes apart is a 360 kt ground speed.
        var r = FlightStats.compute(List.of(
                p(0, 19.0, 10_000, false, 350.0),
                p(5, 19.5, 20_000, false, 360.0),
                p(10, 20.0, 30_000, false, 372.0)), FlightStatsTest::noAirport);

        assertThat(r.distanceNm()).isCloseTo(60.0, within(0.2));
        assertThat(r.durationSec()).isEqualTo(600);
        assertThat(r.coveredSec()).isEqualTo(600);
        assertThat(r.coveragePct()).isEqualTo(100);
        assertThat(r.airborneSec()).isEqualTo(600);
        assertThat(r.avgSpeedKt()).isBetween(359, 361);
        assertThat(r.maxSpeedKt()).isEqualTo(372);
        assertThat(r.avgAltitudeFt()).isEqualTo(20_000);   // (15,000 + 25,000) / 2, equal time on each leg
        assertThat(r.maxAltitudeFt()).isEqualTo(30_000);
    }

    @Test
    void aHoleInTheRecordingIsNotBridgedWithAStraightLine() {
        var r = FlightStats.compute(List.of(
                p(0, 19.0, 30_000, false, 400.0),
                p(30, 22.0, 30_000, false, 400.0)), FlightStatsTest::noAirport);

        assertThat(r.distanceNm()).isEqualTo(0.0);          // 180 nm apart, but nobody saw the 30 minutes between
        assertThat(r.coveredSec()).isZero();
        assertThat(r.coveragePct()).isZero();
        assertThat(r.avgSpeedKt()).isNull();
        assertThat(r.notes()).anyMatch(n -> n.contains("holes"));
    }

    @Test
    void missingAltitudeIsSkippedNotCountedAsZero() {
        var r = FlightStats.compute(List.of(
                p(0, 19.0, null, false, 300.0),
                p(2, 19.2, null, false, 300.0),
                p(4, 19.4, 30_000, false, 300.0),
                p(6, 19.6, 30_000, false, 300.0)), FlightStatsTest::noAirport);

        assertThat(r.avgAltitudeFt()).isEqualTo(30_000);    // only the last leg has both altitudes
        assertThat(r.maxAltitudeFt()).isEqualTo(30_000);
    }

    @Test
    void groundTimeIsNotAirborneTimeAndDoesNotLowerTheAverageSpeed() {
        var r = FlightStats.compute(List.of(
                p(0, 19.0887, 0, true, 0.0),
                p(2, 19.0887, 0, true, 0.0),
                p(4, 19.5, 20_000, false, 300.0),
                p(9, 20.0, 30_000, false, 360.0)), FlightStatsTest::noAirport);

        assertThat(r.airborneSec()).isEqualTo(300);          // only the last 5 minutes had two airborne points
        assertThat(r.avgSpeedKt()).isBetween(359, 361);
        assertThat(r.avgAltitudeFt()).isEqualTo(25_000);
        assertThat(r.maxAltitudeFt()).isEqualTo(30_000);     // the 0 ft on the ground does not count
    }

    @Test
    void departureAndArrivalOnlyWhenTheTrackStartsOrEndsOnTheGroundNearAnAirport() {
        var r = FlightStats.compute(List.of(
                p(0, 19.0887, 0, true, 0.0),
                p(4, 19.5, 20_000, false, 300.0),
                p(8, 20.0, 30_000, false, 360.0)), (lat, lon) -> lat < 19.1 ? Optional.of(VABB) : Optional.empty());

        assertThat(r.departure().airportCode()).isEqualTo("BOM");
        assertThat(r.departure().onGround()).isTrue();
        assertThat(r.arrival().airportCode()).isNull();      // the recording ends in the air: no guessed destination
        assertThat(r.arrival().note()).contains("ends in the air");
    }

    @Test
    void trackStartingInTheAirDoesNotInventADeparture() {
        var r = FlightStats.compute(List.of(
                p(0, 19.5, 20_000, false, 300.0),
                p(4, 20.0, 30_000, false, 360.0)), (lat, lon) -> Optional.of(VABB));

        assertThat(r.departure().airportCode()).isNull();
        assertThat(r.departure().note()).contains("starts in the air");
    }

    @Test
    void onGroundAwayFromAnyAirportIsSaidSo() {
        var r = FlightStats.compute(List.of(
                p(0, 19.0, 0, true, 0.0), p(3, 19.0, 0, true, 0.0)), FlightStatsTest::noAirport);
        assertThat(r.departure().airportCode()).isNull();
        assertThat(r.departure().note()).contains("not within");
    }

    @Test
    void oneOrNoPointsGiveNoInventedFigures() {
        var none = FlightStats.compute(List.of(), FlightStatsTest::noAirport);
        assertThat(none.points()).isZero();
        assertThat(none.distanceNm()).isNull();
        assertThat(none.departure()).isNull();

        var one = FlightStats.compute(List.of(p(0, 19.0, 10_000, false, 300.0)), FlightStatsTest::noAirport);
        assertThat(one.distanceNm()).isNull();
        assertThat(one.avgSpeedKt()).isNull();
        assertThat(one.notes()).anyMatch(n -> n.contains("at least two"));
    }
}
