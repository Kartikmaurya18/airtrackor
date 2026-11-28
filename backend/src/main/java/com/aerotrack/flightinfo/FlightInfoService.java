package com.aerotrack.flightinfo;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.Geo;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Airline, probable flight number and route for an aircraft's callsign, from Virtual Radar Server's standing
 * data (CC0, community-maintained). Routes are what the callsign usually flies, not a schedule: they can be out of
 * date, so each answer says where it came from and whether the aircraft's position fits the route.
 */
@Service
public class FlightInfoService {

    public static final String SOURCE = "Virtual Radar Server standing data (CC0, community-maintained)";
    private static final String AIRLINES = "airlines/schema-01/airlines.csv";

    public record Airline(String code, String name, String icao, String iata) {
    }

    public record RouteAirport(String code, String icao, String iata, String name, String city, String country,
                               Double lat, Double lon) {
    }

    public enum RouteStatus {
        /** Route found for this callsign. */
        FOUND,
        /** Airline flight, but the community data has no route for this callsign. */
        NOT_FOUND,
        /** The data could not be fetched right now. */
        UNAVAILABLE,
        /** No lookup: simulated aircraft, no callsign, a registration used as callsign, or feature off. */
        NOT_APPLICABLE
    }

    /**
     * @param flightNumber IATA code + number derived from an all-digit callsign, e.g. "6E 5173"; null when the
     *                     callsign has letters (likely not the ticketed number). Still a best guess.
     * @param plausible    whether the aircraft's position fits the route; null if it could not be checked
     */
    public record FlightInfo(String callsign, String normalisedCallsign, Airline airline, String flightNumber,
                             RouteStatus routeStatus, List<RouteAirport> route, Boolean plausible, String note,
                             String source) {
    }

    private record Airlines(Map<String, Airline> byCode, Map<String, String> icaoByIata) {
    }

    private record Parsed<T>(StandingDataClient.CsvFile file, T value) {
    }

    private final StandingDataClient data;
    private final boolean enabled;
    private final ConcurrentHashMap<String, Parsed<?>> parsed = new ConcurrentHashMap<>();

    public FlightInfoService(StandingDataClient data, AeroTrackProperties props) {
        this.data = data;
        this.enabled = props.flightInfo().enabled();
    }

    public FlightInfo lookup(AircraftState s) {
        String callsign = s.callsign();
        if (!enabled) {
            return none(callsign, RouteStatus.NOT_APPLICABLE, "Flight information is switched off on this server.");
        }
        if (s.synthetic()) {
            return none(callsign, RouteStatus.NOT_APPLICABLE, "Simulated aircraft: no real airline or route.");
        }
        if (callsign == null) {
            return none(null, RouteStatus.NOT_APPLICABLE, "This aircraft is not broadcasting a callsign.");
        }
        Optional<Airlines> airlines = airlines();
        if (airlines.isEmpty()) {
            return none(callsign, RouteStatus.UNAVAILABLE, "Airline and route data is unavailable right now.");
        }
        Optional<Callsigns.Normalised> norm = Callsigns.normalise(callsign, airlines.get().icaoByIata()::get);
        Airline airline = norm.map(n -> airlines.get().byCode().get(n.code())).orElse(null);
        if (norm.isEmpty() || airline == null) {
            return none(callsign, RouteStatus.NOT_APPLICABLE,
                    "The callsign is not an airline flight number (for example a registration or private flight).");
        }
        Callsigns.Normalised n = norm.get();
        // Only all-digit callsign numbers are shown as a flight number. Letters (IGO552P, AIC3ZM) usually mean
        // an ATC callsign that differs from the ticketed flight number, so no number is guessed for those.
        String flightNumber = airline.iata() != null && n.number().chars().allMatch(Character::isDigit)
                ? airline.iata() + " " + n.number() : null;

        Optional<Map<String, String>> routes = routesFor(n);
        if (routes.isEmpty()) {
            return new FlightInfo(callsign, n.callsign(), airline, flightNumber, RouteStatus.UNAVAILABLE, List.of(),
                    null, "Route data is unavailable right now.", SOURCE);
        }
        String codes = routes.get().get(n.callsign());
        if (codes == null || codes.isBlank()) {
            return new FlightInfo(callsign, n.callsign(), airline, flightNumber, RouteStatus.NOT_FOUND, List.of(),
                    null, "No route is recorded for this callsign.", SOURCE);
        }
        List<RouteAirport> route = new ArrayList<>();
        for (String code : codes.split("-")) {
            route.add(airport(code.trim()));
        }
        Boolean plausible = plausible(route, s.lat(), s.lon());
        String note = Boolean.FALSE.equals(plausible)
                ? "The aircraft's position does not fit this route; the community data may be out of date."
                : "Usual route for this callsign from community data; it can be out of date.";
        return new FlightInfo(callsign, n.callsign(), airline, flightNumber, RouteStatus.FOUND, route, plausible,
                note, SOURCE);
    }

    /** "6E 5173" or "IGO05173" -> "IGO5173", for search. Empty if the text is not an airline flight. */
    public Optional<String> callsignFor(String query) {
        if (!enabled || Callsigns.normalise(query, code -> null).isEmpty()) {
            return Optional.empty(); // not shaped like a flight number: no need to load the airline table
        }
        return airlines().flatMap(a -> Callsigns.normalise(query, a.icaoByIata()::get)
                .filter(n -> a.byCode().containsKey(n.code()))
                .map(Callsigns.Normalised::callsign));
    }

    private FlightInfo none(String callsign, RouteStatus status, String note) {
        return new FlightInfo(callsign, null, null, null, status, List.of(), null, note, SOURCE);
    }

    // ---------- data files ----------

    private Optional<Airlines> airlines() {
        return data.get(AIRLINES).map(file -> cached(AIRLINES, file, () -> {
            Map<String, Integer> col = columns(file.header());
            Map<String, Airline> byCode = new HashMap<>();
            Map<String, String> icaoByIata = new HashMap<>();
            Map<String, Integer> iataUses = new HashMap<>();
            for (List<String> row : file.rows()) {
                String code = cell(row, col, "code");
                if (code == null) {
                    continue;
                }
                Airline a = new Airline(code, cell(row, col, "name"), cell(row, col, "icao"), cell(row, col, "iata"));
                byCode.put(code, a);
                if (a.iata() != null && a.icao() != null) {
                    iataUses.merge(a.iata(), 1, Integer::sum);
                    icaoByIata.put(a.iata(), a.icao());
                }
            }
            // IATA codes get reused (often by defunct airlines): only swap when the code is unambiguous.
            iataUses.forEach((iata, uses) -> {
                if (uses > 1) {
                    icaoByIata.remove(iata);
                }
            });
            return new Airlines(byCode, icaoByIata);
        }));
    }

    /** Callsign -> hyphen-separated airport codes, for the file holding this callsign. */
    private Optional<Map<String, String>> routesFor(Callsigns.Normalised n) {
        String folder = "routes/schema-01/" + n.code().charAt(0) + "/" + n.code();
        Optional<StandingDataClient.CsvFile> file = data.get(folder + "-all.csv");
        String path = folder + "-all.csv";
        if (file.isPresent() && file.get().rows().isEmpty()) { // airlines with over 10,000 routes are split by digit
            path = folder + "-" + n.number().charAt(0) + ".csv";
            file = data.get(path);
        }
        String key = path;
        return file.map(f -> cached(key, f, () -> {
            Map<String, Integer> col = columns(f.header());
            Map<String, String> routes = new HashMap<>();
            for (List<String> row : f.rows()) {
                String callsign = cell(row, col, "callsign");
                String codes = cell(row, col, "airportcodes");
                if (callsign != null && codes != null) {
                    routes.put(callsign, codes);
                }
            }
            return routes;
        }));
    }

    private RouteAirport airport(String code) {
        if (code.length() >= 2) {
            String path = "airports/schema-01/" + code.charAt(0) + "/" + code.substring(0, 2) + ".csv";
            Optional<Map<String, RouteAirport>> airports = data.get(path).map(f -> cached(path, f, () -> {
                Map<String, Integer> col = columns(f.header());
                Map<String, RouteAirport> byCode = new HashMap<>();
                for (List<String> row : f.rows()) {
                    String c = cell(row, col, "code");
                    if (c != null) {
                        byCode.put(c, new RouteAirport(c, cell(row, col, "icao"), cell(row, col, "iata"),
                                cell(row, col, "name"), cell(row, col, "location"), cell(row, col, "countryiso2"),
                                number(cell(row, col, "latitude")), number(cell(row, col, "longitude"))));
                    }
                }
                return byCode;
            }));
            RouteAirport a = airports.map(m -> m.get(code)).orElse(null);
            if (a != null) {
                return a;
            }
        }
        return new RouteAirport(code, code.length() == 4 ? code : null, code.length() == 3 ? code : null,
                null, null, null, null, null);
    }

    /**
     * The position fits if, for some leg A-B, the detour via the aircraft is short:
     * d(A,P) + d(P,B) <= 1.2 * d(A,B) + 60 nm. Null when coordinates are missing.
     */
    static Boolean plausible(List<RouteAirport> route, double lat, double lon) {
        if (route.size() < 2 || route.stream().anyMatch(a -> a.lat() == null || a.lon() == null)) {
            return null;
        }
        for (int i = 0; i + 1 < route.size(); i++) {
            RouteAirport a = route.get(i);
            RouteAirport b = route.get(i + 1);
            double leg = Geo.distanceNm(a.lat(), a.lon(), b.lat(), b.lon());
            double via = Geo.distanceNm(a.lat(), a.lon(), lat, lon) + Geo.distanceNm(lat, lon, b.lat(), b.lon());
            if (via <= 1.2 * leg + 60) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, StandingDataClient.CsvFile file, java.util.function.Supplier<T> build) {
        Parsed<?> p = parsed.get(key);
        if (p != null && p.file() == file) { // same file object from the client cache: reuse the parsed form
            return (T) p.value();
        }
        T value = build.get();
        parsed.put(key, new Parsed<>(file, value));
        return value;
    }

    private static Map<String, Integer> columns(List<String> header) {
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        return col;
    }

    private static String cell(List<String> row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        if (i == null || i >= row.size()) {
            return null;
        }
        String v = row.get(i).trim();
        return v.isEmpty() ? null : v;
    }

    private static Double number(String s) {
        try {
            return s == null ? null : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
