package com.aerotrack.flightinfo;

import com.aerotrack.TestProps;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.flightinfo.FlightInfoService.FlightInfo;
import com.aerotrack.flightinfo.FlightInfoService.RouteAirport;
import com.aerotrack.flightinfo.FlightInfoService.RouteStatus;
import com.aerotrack.model.AircraftState;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses the classpath fixtures under standing-data/ (same layout and format as the real repository). */
class FlightInfoServiceTest {

    private final AeroTrackProperties props = TestProps.defaults();
    private final FlightInfoService service = new FlightInfoService(
            new StandingDataClient(props, new DefaultResourceLoader(), Clock.systemUTC()), props);

    private static AircraftState aircraft(String callsign, double lat, double lon, boolean synthetic) {
        Instant t = Instant.parse("2026-11-29T06:00:00Z");
        return new AircraftState("801736", callsign, null, null, lat, lon, 5000, null, 250.0, 10.0, 0, null,
                t, t, t, synthetic ? "synthetic" : "adsb.fi", "adsb_icao", synthetic, 1, List.of());
    }

    @Test
    void findsAirlineFlightNumberAndRoute() {
        FlightInfo f = service.lookup(aircraft("IGO5173", 19.3, 72.9, false)); // just north of Mumbai
        assertThat(f.airline().name()).isEqualTo("IndiGo Airlines");
        assertThat(f.flightNumber()).isEqualTo("6E 5173");
        assertThat(f.routeStatus()).isEqualTo(RouteStatus.FOUND);
        assertThat(f.route()).extracting(RouteAirport::iata).containsExactly("BOM", "UDR");
        assertThat(f.route()).extracting(RouteAirport::city).containsExactly("Mumbai", "Udaipur");
        assertThat(f.plausible()).isTrue();
        assertThat(f.source()).contains("CC0");
    }

    @Test
    void flagsARouteThatDoesNotFitThePosition() {
        FlightInfo f = service.lookup(aircraft("IGO5173", 22.65, 88.45, false)); // over Kolkata
        assertThat(f.routeStatus()).isEqualTo(RouteStatus.FOUND);
        assertThat(f.plausible()).isFalse();
        assertThat(f.note()).contains("does not fit");
    }

    @Test
    void suffixedCallsignIsNotMatchedToADifferentFlight() {
        FlightInfo f = service.lookup(aircraft("IGO552P", 19.1, 72.9, false));
        assertThat(f.airline().iata()).isEqualTo("6E");
        assertThat(f.flightNumber()).isNull(); // letters: an ATC callsign, not the ticketed flight number
        assertThat(f.routeStatus()).isEqualTo(RouteStatus.NOT_FOUND); // IGO552 exists, but is not assumed
    }

    @Test
    void leadingZerosAndSplitRouteFiles() {
        FlightInfo f = service.lookup(aircraft("BAW0138", 25.0, 60.0, false)); // BAW routes are split by digit
        assertThat(f.normalisedCallsign()).isEqualTo("BAW138");
        assertThat(f.route()).extracting(RouteAirport::icao).containsExactly("VABB", "EGLL");
        assertThat(f.plausible()).isTrue();
    }

    @Test
    void simulatedAircraftNeverGetRealData() {
        FlightInfo f = service.lookup(aircraft("IGO5173", 19.3, 72.9, true));
        assertThat(f.routeStatus()).isEqualTo(RouteStatus.NOT_APPLICABLE);
        assertThat(f.airline()).isNull();
        assertThat(f.note()).contains("Simulated");
    }

    @Test
    void registrationsAndMissingCallsignsAreNotFlights() {
        assertThat(service.lookup(aircraft("VTABC", 19, 72, false)).routeStatus()).isEqualTo(RouteStatus.NOT_APPLICABLE);
        assertThat(service.lookup(aircraft(null, 19, 72, false)).routeStatus()).isEqualTo(RouteStatus.NOT_APPLICABLE);
        assertThat(service.lookup(aircraft("QQQ123", 19, 72, false)).airline()).isNull(); // unknown airline
    }

    @Test
    void flightNumbersMapToCallsignsForSearch() {
        assertThat(service.callsignFor("6E 5173")).contains("IGO5173");
        assertThat(service.callsignFor("6e5173")).contains("IGO5173");
        assertThat(service.callsignFor("IGO05173")).contains("IGO5173");
        assertThat(service.callsignFor("ZZ123")).isEmpty(); // ZZ is used by two airlines: ambiguous
        assertThat(service.callsignFor("mumbai")).isEmpty();
    }

    @Test
    void callsignNormalisationFollowsTheStandingDataRules() {
        Map<String, String> iata = Map.of("U2", "EZY");
        assertThat(Callsigns.normalise("EZY0001", iata::get)).get().extracting(Callsigns.Normalised::callsign).isEqualTo("EZY1");
        assertThat(Callsigns.normalise("EZY0000", iata::get)).get().extracting(Callsigns.Normalised::callsign).isEqualTo("EZY0");
        assertThat(Callsigns.normalise("EZY00AB", iata::get)).get().extracting(Callsigns.Normalised::callsign).isEqualTo("EZY0AB");
        assertThat(Callsigns.normalise("U21234", iata::get)).get().extracting(Callsigns.Normalised::callsign).isEqualTo("EZY1234");
        assertThat(Callsigns.normalise("EZY12345", iata::get)).isEmpty(); // more than four characters
        assertThat(Callsigns.normalise("EZY1ABC", iata::get)).isEmpty();
    }
}
