package com.aerotrack.provider.synthetic;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.Geo;
import com.aerotrack.model.PositionReport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Simulated airport traffic so the airport-status feature can be shown and tested without real data: arrivals
 * flying a 3 degree approach to one runway, some going around, aircraft holding in racetrack patterns, and
 * departures. Every aircraft is synthetic (F2xxxx addresses, SIM callsigns), like the rest of the simulator.
 */
final class AirportScenario {

    private enum Phase { TO_FINAL, FINAL, LANDED, GO_AROUND, HOLD, ROLL, CLIMB }

    private static final double TURN_RATE = 3.0;        // degrees per second (standard rate)
    private static final double GLIDE_FT_PER_NM = 318;  // 3 degree glide path

    private final AeroTrackProperties.Scenario cfg;
    private final Random random;
    private final double[] faf;      // final approach fix, 10 nm out on the extended centreline
    private final double[] holdFix;  // 18 nm north-east of the airport
    private final double holdInbound;
    private final List<Sim> sims = new ArrayList<>();
    private int nextId;

    private final class Sim {
        final String icao24;
        final String callsign;
        final String type;
        Phase phase;
        double lat;
        double lon;
        double track;
        double speed;
        double alt;
        int vrate;
        double timer;      // seconds in the current phase or leg
        int laps;
        int holdSlot;
        boolean turning;
        boolean goAround;

        Sim() {
            int id = nextId++;
            icao24 = String.format("f2%04x", id % 0x10000);
            callsign = "SIM" + (8000 + id % 2000);
            type = id % 3 == 0 ? "B738" : "A20N";
        }
    }

    AirportScenario(AeroTrackProperties.Scenario cfg, Random random) {
        this.cfg = cfg;
        this.random = random;
        double reciprocal = Geo.normalizeDeg(cfg.runwayHeadingDeg() + 180);
        this.faf = Geo.destination(cfg.thresholdLat(), cfg.thresholdLon(), reciprocal, 10);
        this.holdFix = Geo.destination(cfg.airportLat(), cfg.airportLon(), 45, 18);
        this.holdInbound = Geo.bearingDeg(holdFix[0], holdFix[1], cfg.airportLat(), cfg.airportLon());
        for (int i = 0; i < cfg.arrivals(); i++) {
            sims.add(newArrival(i / (double) Math.max(1, cfg.arrivals())));
        }
        for (int i = 0; i < cfg.holding(); i++) {
            sims.add(newHolder(i));
        }
        for (int i = 0; i < cfg.departures(); i++) {
            Sim s = newDeparture();
            s.timer = -i * 90.0; // stagger take-offs
            sims.add(s);
        }
    }

    // ---------- spawning ----------

    /** progress 0..1 spreads initial arrivals along the way in. */
    private Sim newArrival(double progress) {
        Sim s = new Sim();
        double bearing = 40 + random.nextDouble() * 100; // from the east side
        double[] p = Geo.destination(cfg.airportLat(), cfg.airportLon(), bearing, 35 - 20 * progress);
        s.lat = p[0];
        s.lon = p[1];
        s.track = Geo.bearingDeg(s.lat, s.lon, faf[0], faf[1]);
        s.speed = 250;
        s.alt = cfg.elevationFt() + 9_000 - 5_000 * progress;
        s.phase = Phase.TO_FINAL;
        s.goAround = random.nextDouble() < cfg.goAroundRate();
        return s;
    }

    private Sim newHolder(int slot) {
        Sim s = new Sim();
        s.holdSlot = slot;
        double[] p = Geo.destination(holdFix[0], holdFix[1], random.nextDouble() * 360, 1 + random.nextDouble() * 3);
        s.lat = p[0];
        s.lon = p[1];
        s.track = holdInbound;
        s.speed = 210;
        s.alt = cfg.elevationFt() + 8_000 + 1_000 * slot;
        s.phase = Phase.HOLD;
        s.timer = random.nextDouble() * 60;
        s.laps = 2 + random.nextInt(3);
        return s;
    }

    private Sim newDeparture() {
        Sim s = new Sim();
        s.lat = cfg.thresholdLat();
        s.lon = cfg.thresholdLon();
        s.track = cfg.runwayHeadingDeg();
        s.speed = 0;
        s.alt = cfg.elevationFt();
        s.phase = Phase.ROLL;
        return s;
    }

    // ---------- movement ----------

    void advance(double dt) {
        List<Sim> replace = new ArrayList<>();
        for (Sim s : List.copyOf(sims)) { // phases may remove their aircraft from `sims`
            s.timer += dt;
            switch (s.phase) {
                case TO_FINAL -> toFinal(s, dt);
                case FINAL -> onFinal(s, dt);
                case LANDED -> landed(s, dt, replace);
                case GO_AROUND -> goAround(s, dt);
                case HOLD -> hold(s, dt, replace);
                case ROLL -> roll(s, dt);
                case CLIMB -> climb(s, dt, replace);
            }
        }
        sims.addAll(replace);
    }

    private void toFinal(Sim s, double dt) {
        steerTo(s, faf[0], faf[1], dt);
        s.speed = approach(s.speed, 210, 2 * dt);
        double target = cfg.elevationFt() + 3_000;
        s.vrate = s.alt > target + 50 ? -1_500 : 0;
        s.alt = Math.max(target, s.alt + s.vrate * dt / 60.0);
        move(s, dt);
        if (Geo.distanceNm(s.lat, s.lon, faf[0], faf[1]) < 1.5) {
            s.phase = Phase.FINAL;
            s.timer = 0;
        }
    }

    private void onFinal(Sim s, double dt) {
        steerTo(s, cfg.thresholdLat(), cfg.thresholdLon(), dt);
        s.speed = approach(s.speed, 145, 2 * dt);
        double dist = Geo.distanceNm(s.lat, s.lon, cfg.thresholdLat(), cfg.thresholdLon());
        double glide = cfg.elevationFt() + 50 + dist * GLIDE_FT_PER_NM;
        s.vrate = (int) Math.round(-s.speed / 60.0 * GLIDE_FT_PER_NM);
        s.alt = Math.min(s.alt, glide);
        move(s, dt);
        if (s.goAround && s.alt - cfg.elevationFt() < 400) {
            s.phase = Phase.GO_AROUND;
            s.timer = 0;
            s.goAround = false;
        } else if (dist < 0.3) {
            s.phase = Phase.LANDED;
            s.timer = 0;
            s.track = cfg.runwayHeadingDeg();
            s.alt = cfg.elevationFt();
            s.vrate = 0;
        }
    }

    private void landed(Sim s, double dt, List<Sim> replace) {
        s.speed = Math.max(15, s.speed - 4 * dt);
        move(s, dt);
        if (s.timer > 60) { // vacated: a new arrival enters the system
            sims.remove(s); // safe: advance() iterates over a copy
            replace.add(newArrival(0));
        }
    }

    private void goAround(Sim s, double dt) {
        turnTowards(s, cfg.runwayHeadingDeg(), dt);
        s.speed = approach(s.speed, 190, 3 * dt);
        double target = cfg.elevationFt() + 3_000;
        s.vrate = s.alt < target ? 2_000 : 0;
        s.alt = Math.min(target, s.alt + s.vrate * dt / 60.0);
        move(s, dt);
        if (s.timer > 120) { // vectored round for another approach
            s.phase = Phase.TO_FINAL;
            s.timer = 0;
        }
    }

    /** Racetrack: one minute straight, a 180 degree turn, one minute back, another turn. */
    private void hold(Sim s, double dt, List<Sim> replace) {
        s.speed = 210;
        s.vrate = 0;
        if (!s.turning) {
            if (s.timer >= 60) {
                s.turning = true;
                s.timer = 0;
            }
        } else {
            s.track = Geo.normalizeDeg(s.track + TURN_RATE * dt);
            if (s.timer * TURN_RATE >= 180) {
                s.turning = false;
                s.timer = 0;
                double inboundDiff = Math.abs(((s.track - holdInbound + 540) % 360) - 180);
                if (inboundDiff < 90 && --s.laps <= 0) { // leave the hold towards the airport
                    s.phase = Phase.TO_FINAL;
                    replace.add(newHolder(s.holdSlot)); // keep the stack full
                }
            }
        }
        move(s, dt);
        if (Geo.distanceNm(s.lat, s.lon, holdFix[0], holdFix[1]) > 6 && !s.turning && s.phase == Phase.HOLD) {
            steerTo(s, holdFix[0], holdFix[1], dt); // drifted: fly back to the fix
        }
    }

    private void roll(Sim s, double dt) {
        if (s.timer < 0) {
            return; // waiting for its slot
        }
        s.speed = Math.min(160, s.speed + 4.5 * dt);
        move(s, dt);
        if (s.speed >= 160) {
            s.phase = Phase.CLIMB;
            s.timer = 0;
        }
    }

    private void climb(Sim s, double dt, List<Sim> replace) {
        s.speed = approach(s.speed, 280, 2 * dt);
        s.vrate = 2_000;
        s.alt += s.vrate * dt / 60.0;
        if (s.alt - cfg.elevationFt() > 6_000) {
            turnTowards(s, (cfg.runwayHeadingDeg() + 60) % 360, dt);
        }
        move(s, dt);
        if (Geo.distanceNm(s.lat, s.lon, cfg.airportLat(), cfg.airportLon()) > 45) {
            sims.remove(s);
            Sim next = newDeparture();
            next.timer = -random.nextInt(60);
            replace.add(next);
        }
    }

    // ---------- helpers ----------

    private void steerTo(Sim s, double lat, double lon, double dt) {
        turnTowards(s, Geo.bearingDeg(s.lat, s.lon, lat, lon), dt);
    }

    private void turnTowards(Sim s, double heading, double dt) {
        double diff = ((heading - s.track + 540) % 360) - 180;
        double step = Math.max(-TURN_RATE * dt, Math.min(TURN_RATE * dt, diff));
        s.track = Geo.normalizeDeg(s.track + step);
    }

    private static void move(Sim s, double dt) {
        double[] p = Geo.destination(s.lat, s.lon, s.track, s.speed * dt / 3600.0);
        s.lat = p[0];
        s.lon = p[1];
    }

    private static double approach(double value, double target, double step) {
        return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
    }

    List<PositionReport> reports(Instant now) {
        List<PositionReport> out = new ArrayList<>(sims.size());
        for (Sim s : sims) {
            if (s.phase == Phase.ROLL && s.timer < 0) {
                continue; // not yet at the runway
            }
            boolean ground = s.phase == Phase.LANDED || s.phase == Phase.ROLL;
            Instant t = now.minusMillis(random.nextInt(1_500));
            out.add(new PositionReport(s.icao24, s.callsign, "SIM-" + s.icao24.substring(2).toUpperCase(), s.type,
                    round(s.lat), round(s.lon),
                    ground ? null : (int) Math.round(s.alt), ground ? Boolean.TRUE : null,
                    Math.round(s.speed * 10) / 10.0, Math.round(s.track * 100) / 100.0,
                    ground ? null : s.vrate, null, t, t, now, "synthetic", "synthetic", true));
        }
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 1e6) / 1e6;
    }
}
