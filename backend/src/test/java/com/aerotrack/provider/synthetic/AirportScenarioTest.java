package com.aerotrack.provider.synthetic;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.Geo;
import com.aerotrack.model.PositionReport;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/** The simulated Mumbai traffic: departures wait in plain sight and take off one after another. */
class AirportScenarioTest {

    // Same numbers as application.yml (runway 27 at Mumbai).
    static final AeroTrackProperties.Scenario CFG =
            new AeroTrackProperties.Scenario(true, 19.0887, 72.8679, 39, 19.0889, 72.881104, 269, 6, 4, 6, 0.1);

    static boolean onGround(PositionReport r) {
        return Boolean.TRUE.equals(r.onGround());
    }

    @Test
    void departuresWaitVisiblyAtTheRunwayAndCarryNoAltitude() {
        AirportScenario scenario = new AirportScenario(CFG, new Random(7));
        List<PositionReport> waiting = scenario.reports(Instant.now()).stream().filter(AirportScenarioTest::onGround).toList();

        assertThat(waiting).hasSize(CFG.departures());
        for (PositionReport r : waiting) {
            assertThat(r.callsign()).startsWith("SIM");
            assertThat(r.synthetic()).isTrue();
            assertThat(r.altitudeBaroFt()).isNull();
            assertThat(r.groundSpeedKt()).isZero();
            // Queued at the runway's start, behind the threshold: not out on the map somewhere.
            assertThat(Geo.distanceNm(r.lat(), r.lon(), CFG.thresholdLat(), CFG.thresholdLon())).isBetween(0.1, 1.5);
        }
        // Standing in a line, not on top of each other: every pair is at least 0.15 nm apart.
        for (int i = 0; i < waiting.size(); i++) {
            for (int j = i + 1; j < waiting.size(); j++) {
                assertThat(Geo.distanceNm(waiting.get(i).lat(), waiting.get(i).lon(), waiting.get(j).lat(), waiting.get(j).lon()))
                        .isGreaterThan(0.15);
            }
        }
    }

    /** Ground, then airborne with an altitude, is exactly what take-off alerts look for. */
    @Test
    void takeOffsKeepComingEvenlyAboutEveryMinuteAndAHalf() {
        AirportScenario scenario = new AirportScenario(CFG, new Random(11));
        Instant now = Instant.parse("2026-12-02T06:00:00Z");
        Map<String, Boolean> wasOnGround = new HashMap<>();
        List<Integer> takeOffAt = new ArrayList<>();

        for (int second = 0; second < 30 * 60; second++) {
            scenario.advance(1.0);
            for (PositionReport r : scenario.reports(now.plusSeconds(second))) {
                boolean ground = onGround(r);
                Boolean before = wasOnGround.put(r.icao24(), ground);
                if (Boolean.TRUE.equals(before) && !ground) {
                    assertThat(r.altitudeBaroFt()).as("airborne report has an altitude").isNotNull();
                    takeOffAt.add(second);
                }
            }
        }

        assertThat(takeOffAt).as("take-offs in 30 minutes").hasSizeGreaterThanOrEqualTo(20);
        assertThat(takeOffAt.get(0)).as("first take-off").isLessThan(90);
        int longestGap = 0;
        for (int i = 1; i < takeOffAt.size(); i++) {
            longestGap = Math.max(longestGap, takeOffAt.get(i) - takeOffAt.get(i - 1));
        }
        assertThat(longestGap).as("longest wait between take-offs (s)").isLessThanOrEqualTo(100);
    }

    /** Whoever the user picks from the queue leaves in order: the first one waiting is the first to go. */
    @Test
    void theQueueLeavesInOrder() {
        AirportScenario scenario = new AirportScenario(CFG, new Random(3));
        Instant now = Instant.parse("2026-12-02T06:00:00Z");
        List<String> queue = scenario.reports(now).stream().filter(AirportScenarioTest::onGround).map(PositionReport::icao24).toList();
        assertThat(queue).hasSize(6);

        Map<String, Integer> airborneAt = new HashMap<>();
        for (int second = 1; second <= 8 * 60; second++) {
            scenario.advance(1.0);
            for (PositionReport r : scenario.reports(now.plusSeconds(second))) {
                if (queue.contains(r.icao24()) && !onGround(r)) {
                    airborneAt.putIfAbsent(r.icao24(), second);
                }
            }
        }
        assertThat(airborneAt).as("all six waiting aircraft took off within 8 minutes").hasSize(6);
        List<Integer> times = queue.stream().map(airborneAt::get).toList();
        assertThat(times).isSorted();
    }
}
