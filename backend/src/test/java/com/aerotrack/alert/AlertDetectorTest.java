package com.aerotrack.alert;

import com.aerotrack.model.AircraftState;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AlertDetectorTest {

    static final String ID = "800abc";
    // Mumbai airport.
    static final double BOM_LAT = 19.0887;
    static final double BOM_LON = 72.8679;

    final AlertDetector detector = new AlertDetector(Duration.ofSeconds(15));
    final Map<String, AircraftState> sky = new HashMap<>();
    Instant now = Instant.parse("2026-12-01T06:00:00Z");
    final List<AlertRule> rules = new ArrayList<>();

    static AlertRule rule(long id, String kind) {
        return new AlertRule(id, 7L, kind, ID, null, null, null, null, null, null, null, null);
    }

    static AlertRule near(long id, double radiusNm) {
        return new AlertRule(id, 7L, "near_airport", ID, "My plane", "BOM", "Chhatrapati Shivaji Maharaj International Airport",
                BOM_LAT, BOM_LON, radiusNm, null, null);
    }

    static AircraftState state(Boolean onGround, Integer alt, double lat, double lon, Instant at, boolean synthetic) {
        return new AircraftState(ID, "AIC101 ", null, null, lat, lon, alt, onGround, null, null, null, null,
                at, at, at, "test", "adsb", synthetic, 1, List.of());
    }

    void ground() {
        sky.put(ID, state(true, null, BOM_LAT, BOM_LON, now, false));
    }

    void air(double lat, double lon) {
        sky.put(ID, state(null, 5000, lat, lon, now, false));
    }

    void air() {
        air(BOM_LAT, BOM_LON);
    }

    /** One check, 5 seconds after the previous one. Returns the messages that fired. */
    List<String> tick() {
        now = now.plusSeconds(5);
        // Keep the position live: the position time moves with the clock.
        sky.replaceAll((k, s) -> state(s.onGround(), s.altitudeBaroFt(), s.lat(), s.lon(), now, s.synthetic()));
        return detector.check(rules, id -> Optional.ofNullable(sky.get(id)), now).stream()
                .map(AlertDetector.Fired::message).toList();
    }

    @Test
    void takeoffFiresOnceAfterTheNewPhaseIsConfirmed() {
        rules.add(rule(1, "takeoff"));
        rules.add(rule(2, "landing"));
        ground();
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty(); // ground confirmed, but it is the first look: no "before"
        air();
        assertThat(tick()).isEmpty(); // one check is not enough
        assertThat(tick()).containsExactly("AIC101 took off");
        assertThat(tick()).isEmpty();
    }

    @Test
    void landingFires() {
        rules.add(rule(2, "landing"));
        air();
        tick();
        tick();
        ground();
        tick();
        assertThat(tick()).containsExactly("AIC101 landed");
    }

    @Test
    void aFlickeringOnGroundFlagDoesNotFire() {
        rules.add(rule(1, "takeoff"));
        rules.add(rule(2, "landing"));
        air();
        tick();
        tick();
        ground();
        assertThat(tick()).isEmpty();
        air();
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty();
    }

    @Test
    void notOnGroundWithoutAltitudeIsNotATakeoff() {
        rules.add(rule(1, "takeoff"));
        ground();
        tick();
        tick();
        sky.put(ID, state(false, null, BOM_LAT, BOM_LON, now, false));
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty();
    }

    @Test
    void appearsAfterBeingOutOfCoverage() {
        rules.add(rule(3, "appears"));
        air();
        assertThat(tick()).isEmpty(); // first look
        sky.clear();
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty();
        air();
        assertThat(tick()).containsExactly("AIC101 is being tracked again");
        assertThat(tick()).isEmpty();
    }

    @Test
    void stalePositionsAreIgnored() {
        rules.add(rule(1, "takeoff"));
        ground();
        tick();
        tick();
        now = now.plusSeconds(5);
        sky.put(ID, state(null, 5000, BOM_LAT, BOM_LON, now.minusSeconds(60), false));
        List<AlertRule> r = rules;
        for (int i = 0; i < 3; i++) {
            now = now.plusSeconds(5);
            assertThat(detector.check(r, id -> Optional.ofNullable(sky.get(id)), now)).isEmpty();
        }
    }

    @Test
    void nearAirportFiresOnEnteringAndNeedsToLeaveBeforeFiringAgain() {
        rules.add(near(4, 10));
        air(19.5, 72.87); // about 25 nm north
        assertThat(tick()).isEmpty();
        air(19.2, 72.87); // about 6.7 nm
        assertThat(tick()).containsExactly(
                "My plane is 6.7 nm from Chhatrapati Shivaji Maharaj International Airport (BOM)");
        air(19.26, 72.87); // about 10.3 nm: outside, but inside the 2 nm margin
        tick();
        now = now.plus(AlertDetector.COOLDOWN);
        air(19.2, 72.87);
        assertThat(tick()).isEmpty(); // never really left
    }

    @Test
    void aRuleFiresAtMostOncePerCooldown() {
        rules.add(near(4, 10));
        air(19.5, 72.87);
        tick();
        air(19.2, 72.87);
        assertThat(tick()).hasSize(1);
        air(19.5, 72.87);
        tick();
        air(19.2, 72.87);
        assertThat(tick()).isEmpty(); // re-entered within 10 minutes
        air(19.5, 72.87);
        tick();
        now = now.plus(AlertDetector.COOLDOWN);
        air(19.2, 72.87);
        assertThat(tick()).hasSize(1);
    }

    @Test
    void alreadyInsideWhenTheRuleStartsDoesNotFire() {
        rules.add(near(4, 10));
        air(19.2, 72.87);
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty();
    }

    @Test
    void simulatedAircraftAreMarked() {
        rules.add(rule(1, "takeoff"));
        sky.put(ID, state(true, null, BOM_LAT, BOM_LON, now, true));
        tick();
        tick();
        sky.put(ID, state(null, 3000, BOM_LAT, BOM_LON, now, true));
        tick();
        assertThat(tick()).containsExactly("AIC101 took off (simulated)");
    }

    @Test
    void deletedRulesAreForgotten() {
        rules.add(rule(1, "takeoff"));
        ground();
        tick();
        tick();
        rules.clear();
        air();
        assertThat(tick()).isEmpty();
        assertThat(tick()).isEmpty();
    }
}
