package com.aerotrack.flightinfo;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Callsign normalisation, following the rules of the Virtual Radar Server standing data (routes/schema-01 README):
 * split into code and number, swap an IATA airline code for its ICAO code, strip leading zeros from the number,
 * and accept only numbers of the forms n, nn, nA, nnn, nnA, nAA, nnnn, nnnA, nnAA.
 */
public final class Callsigns {

    private static final Pattern SPLIT = Pattern.compile("^(?<code>[A-Z]{2,3}|[A-Z][0-9]|[0-9][A-Z])(?<number>\\d[A-Z0-9]*)$");
    private static final Pattern VALID_NUMBER = Pattern.compile("^(\\d{1,4}|\\d{1,3}[A-Z]|\\d{1,2}[A-Z]{2})$");

    /** A normalised callsign: {@code code} is the airline code used for lookups, {@code number} without zeros. */
    public record Normalised(String code, String number) {
        public String callsign() {
            return code + number;
        }
    }

    private Callsigns() {
    }

    /**
     * @param iataToIcao maps a 2-character IATA airline code to its ICAO code, or null if unknown
     */
    public static Optional<Normalised> normalise(String raw, Function<String, String> iataToIcao) {
        if (raw == null) {
            return Optional.empty();
        }
        String c = raw.trim().toUpperCase(Locale.ROOT).replace(" ", "");
        Matcher m = SPLIT.matcher(c);
        if (!m.matches()) {
            return Optional.empty();
        }
        String code = m.group("code");
        if (code.length() == 2) {
            String icao = iataToIcao.apply(code);
            if (icao != null) {
                code = icao;
            }
        }
        String number = m.group("number").replaceFirst("^0+", "");
        if (number.isEmpty() || !Character.isDigit(number.charAt(0))) {
            number = "0" + number;
        }
        if (!VALID_NUMBER.matcher(number).matches()) {
            return Optional.empty();
        }
        return Optional.of(new Normalised(code, number));
    }
}
