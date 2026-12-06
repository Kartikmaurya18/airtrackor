package com.aerotrack.provider.merged;

import com.aerotrack.model.PositionReport;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * OpenSky state vectors to {@link PositionReport}s. A state is an array:
 * 0 icao24, 1 callsign, 2 country, 3 time_position (s), 4 last_contact (s), 5 longitude, 6 latitude,
 * 7 barometric altitude (m), 8 on_ground, 9 velocity (m/s), 10 true track (deg), 11 vertical rate (m/s),
 * 12 sensors, 13 geometric altitude (m), 14 squawk, 15 spi, 16 position_source (0 ADS-B, 1 ASTERIX, 2 MLAT, 3 FLARM).
 *
 * <p>Rules: a state without a position or a position time is dropped (nothing is invented); a position older than
 * {@code maxAge} is dropped, because OpenSky often returns old ones and they must never look live; a position time in
 * the future (clock difference) is held at the receive time. Missing speed, track and rates stay missing.
 */
final class OpenSkyMapper {

    static final String SOURCE = "OpenSky";
    private static final double M_TO_FT = 3.28084;
    private static final double MS_TO_KT = 1.943844;
    private static final double MS_TO_FPM = 196.8504;

    private OpenSkyMapper() {
    }

    static List<PositionReport> map(OpenSkyResponse response, Instant receivedAt, Duration maxAge) {
        List<PositionReport> out = new ArrayList<>();
        if (response == null || response.states() == null) {
            return out;
        }
        for (List<Object> s : response.states()) {
            PositionReport r = one(s, receivedAt, maxAge);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    private static PositionReport one(List<Object> s, Instant receivedAt, Duration maxAge) {
        if (s == null || s.size() < 17) {
            return null;
        }
        String hex = text(s, 0);
        Double lon = number(s, 5);
        Double lat = number(s, 6);
        Double timePosition = number(s, 3);
        if (hex == null || lon == null || lat == null || timePosition == null) {
            return null;
        }
        hex = hex.trim().toLowerCase(Locale.ROOT);
        if (!hex.matches("[0-9a-f]{6}")) {
            return null;
        }
        Instant positionTime = Instant.ofEpochSecond(timePosition.longValue());
        if (positionTime.isAfter(receivedAt)) {
            positionTime = receivedAt;
        }
        if (Duration.between(positionTime, receivedAt).compareTo(maxAge) > 0) {
            return null;
        }
        Double altM = number(s, 7);
        Double velocity = number(s, 9);
        Double vertical = number(s, 11);
        String callsign = text(s, 1);
        Number source = s.get(16) instanceof Number n ? n : null;
        return new PositionReport(hex, callsign == null || callsign.isBlank() ? null : callsign.trim(), null, null, lat, lon,
                altM == null ? null : (int) Math.round(altM * M_TO_FT),
                s.get(8) instanceof Boolean b ? b : null,
                velocity == null ? null : Math.round(velocity * MS_TO_KT * 10.0) / 10.0,
                number(s, 10),
                vertical == null ? null : (int) Math.round(vertical * MS_TO_FPM),
                text(s, 14), positionTime, positionTime, receivedAt, SOURCE,
                switch (source == null ? -1 : source.intValue()) {
                    case 0 -> "adsb_icao";
                    case 2 -> "mlat";
                    case 1 -> "asterix";
                    case 3 -> "flarm";
                    default -> "opensky";
                }, false);
    }

    private static String text(List<Object> s, int i) {
        return s.get(i) instanceof String t ? t : null;
    }

    private static Double number(List<Object> s, int i) {
        return s.get(i) instanceof Number n ? n.doubleValue() : null;
    }
}
