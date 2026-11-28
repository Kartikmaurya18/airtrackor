package com.aerotrack.provider.synthetic;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.Geo;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.SourceInfo;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Simulated traffic: the default source, safe for demos and load tests. Every value is generated and labelled
 * synthetic. ICAO24 addresses use the unallocated F1xxxx range and callsigns start with "SIM" so they cannot
 * be mistaken for real aircraft.
 *
 * <p>With {@code fault-rate > 0} it also emits duplicates, late (out-of-order) reports, reports without
 * coordinates and impossible jumps, to exercise validation.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.source", havingValue = "synthetic", matchIfMissing = true)
public class SyntheticProvider implements AircraftProvider {

    private static final String[] TYPES = {"A20N", "A320", "A321", "B738", "B38M", "AT76", "A359", "B77W", "B788", "E75L"};
    private static final double MAX_TICK_SECONDS = 10;
    private static final double GROUND_RADIUS_NM = 2.5;

    private final AeroTrackProperties.Synthetic cfg;
    private final Clock clock;
    private final Random random;
    private final List<SimAircraft> fleet = new ArrayList<>();
    private final AirportScenario scenario;
    private Instant lastTick;

    public SyntheticProvider(AeroTrackProperties props, Clock clock) {
        this.cfg = props.synthetic();
        this.clock = clock;
        this.random = new Random(cfg.seed());
        for (int i = 0; i < cfg.aircraftCount(); i++) {
            fleet.add(spawn(i));
        }
        this.scenario = cfg.scenario().enabled() ? new AirportScenario(cfg.scenario(), random) : null;
    }

    @Override
    public String id() {
        return "synthetic";
    }

    @Override
    public SourceInfo info() {
        return new SourceInfo(id(), "Synthetic traffic (simulated, not real aircraft)", true,
                "Simulated by AeroTrack", null, "All positions are generated for testing and demos.");
    }

    @Override
    public Duration pollInterval() {
        return cfg.pollInterval();
    }

    @Override
    public synchronized List<PositionReport> poll() {
        Instant now = clock.instant();
        double dt = lastTick == null ? 0 : Math.min(MAX_TICK_SECONDS, Duration.between(lastTick, now).toMillis() / 1000.0);
        lastTick = now;

        List<PositionReport> out = new ArrayList<>(fleet.size() + 8);
        for (SimAircraft a : fleet) {
            a.advance(dt);
            PositionReport report = a.report(now);
            out.add(report);
            injectFaults(a, report, out);
            a.lastReport = report;
        }
        if (scenario != null) {
            scenario.advance(dt);
            out.addAll(scenario.reports(now));
        }
        return out;
    }

    private void injectFaults(SimAircraft a, PositionReport report, List<PositionReport> out) {
        double p = cfg.faultRate();
        if (p <= 0) {
            return;
        }
        double r = random.nextDouble();
        if (r < p * 0.25) {
            out.add(report); // exact duplicate
        } else if (r < p * 0.5 && a.lastReport != null) {
            out.add(a.lastReport); // late, older report
        } else if (r < p * 0.75) {
            out.add(report.withoutPosition()); // no coordinates
        } else if (r < p) {
            double[] far = Geo.destination(report.lat(), report.lon(), random.nextDouble() * 360, 600);
            out.add(new PositionReport(report.icao24(), report.callsign(), report.registration(), report.typeCode(),
                    far[0], far[1], report.altitudeBaroFt(), report.onGround(), report.groundSpeedKt(),
                    report.trackDeg(), report.verticalRateFpm(), report.squawk(),
                    report.positionTime().plusMillis(500), report.fieldsTime(), report.receivedTime(),
                    report.source(), report.sourceType(), true)); // impossible jump
        }
    }

    private SimAircraft spawn(int index) {
        SimAircraft a = new SimAircraft();
        a.icao24 = String.format("f%05x", 0x10000 + index);
        a.callsign = "SIM" + (100 + index % 9900);
        a.registration = "SIM-" + (char) ('A' + index % 26) + (char) ('A' + (index / 26) % 26) + (char) ('A' + (index / 676) % 26);
        a.typeCode = TYPES[index % TYPES.length];
        a.onGround = random.nextDouble() < 0.05;
        double radius = a.onGround ? GROUND_RADIUS_NM : cfg.radiusNm();
        double[] p = Geo.destination(cfg.centerLat(), cfg.centerLon(), random.nextDouble() * 360,
                radius * Math.sqrt(random.nextDouble()));
        a.lat = p[0];
        a.lon = p[1];
        a.track = random.nextDouble() * 360;
        if (a.onGround) {
            a.speedKt = 5 + random.nextDouble() * 15;
            a.altitudeFt = 0;
        } else {
            a.speedKt = 220 + random.nextDouble() * 260;
            a.altitudeFt = 3_000 + random.nextInt(36) * 1_000;
        }
        a.targetAltitudeFt = a.altitudeFt;
        return a;
    }

    /** Mutable simulation state for one aircraft. Only touched from the polling thread. */
    private final class SimAircraft {
        String icao24;
        String callsign;
        String registration;
        String typeCode;
        boolean onGround;
        double lat;
        double lon;
        double track;
        double speedKt;
        int altitudeFt;
        int targetAltitudeFt;
        int verticalRateFpm;
        double turnRateDegPerSec;
        double turnSecondsLeft;
        PositionReport lastReport;

        void advance(double dt) {
            if (dt <= 0) {
                return;
            }
            double limit = onGround ? GROUND_RADIUS_NM : cfg.radiusNm();
            double fromCenter = Geo.distanceNm(cfg.centerLat(), cfg.centerLon(), lat, lon);
            if (fromCenter > limit) {
                // Steer back toward the centre so traffic stays in the area.
                double toCenter = Geo.bearingDeg(lat, lon, cfg.centerLat(), cfg.centerLon());
                double diff = ((toCenter - track + 540) % 360) - 180;
                turnRateDegPerSec = Math.signum(diff) * 3;
                turnSecondsLeft = Math.abs(diff) / 3;
            } else if (turnSecondsLeft <= 0 && random.nextDouble() < 0.02 * dt) {
                turnRateDegPerSec = (random.nextBoolean() ? 1 : -1) * (1.5 + random.nextDouble() * 1.5);
                turnSecondsLeft = 10 + random.nextDouble() * 30;
            }
            if (turnSecondsLeft > 0) {
                double t = Math.min(dt, turnSecondsLeft);
                track = Geo.normalizeDeg(track + turnRateDegPerSec * t);
                turnSecondsLeft -= t;
            }

            double[] next = Geo.destination(lat, lon, track, speedKt * dt / 3600.0);
            lat = next[0];
            lon = next[1];

            if (!onGround) {
                if (altitudeFt == targetAltitudeFt && random.nextDouble() < 0.005 * dt) {
                    targetAltitudeFt = 3_000 + random.nextInt(36) * 1_000;
                }
                int diff = targetAltitudeFt - altitudeFt;
                verticalRateFpm = diff == 0 ? 0 : (diff > 0 ? 1_500 : -1_500);
                int step = (int) Math.round(verticalRateFpm * dt / 60.0);
                altitudeFt = Math.abs(step) >= Math.abs(diff) ? targetAltitudeFt : altitudeFt + step;
                if (altitudeFt == targetAltitudeFt) {
                    verticalRateFpm = 0;
                }
            }
        }

        PositionReport report(Instant now) {
            // Real feeds deliver positions that are already a little old; simulate 0-2 s of age.
            Instant positionTime = now.minusMillis(random.nextInt(2_000));
            Instant fieldsTime = now.minusMillis(random.nextInt(1_000));
            return new PositionReport(icao24, callsign, registration, typeCode,
                    round(lat, 6), round(lon, 6),
                    onGround ? null : altitudeFt,
                    onGround ? Boolean.TRUE : null,
                    round(speedKt, 1), round(track, 2),
                    onGround ? null : verticalRateFpm,
                    null, positionTime, fieldsTime, now, "synthetic", "synthetic", true);
        }
    }

    private static double round(double v, int places) {
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }
}
