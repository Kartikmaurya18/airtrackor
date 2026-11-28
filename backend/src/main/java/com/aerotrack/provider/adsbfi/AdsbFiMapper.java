package com.aerotrack.provider.adsbfi;

import com.aerotrack.model.PositionReport;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Converts adsb.fi fields, units and timestamps to the internal model. Pure; unit-tested with fixtures.
 *
 * <p>Times are anchored to our receive time: {@code positionTime = receivedAt - seen_pos}. The provider's own
 * clock ("now") was observed 4-5 s ahead of the local clock, which made positions look like they came from the
 * future. Ages stay correct this way, at the cost of ignoring request latency (well under a second).
 * See docs/decision-log.md D-005. {@link #clockSkew} reports the difference for monitoring.
 */
@Component
public class AdsbFiMapper {

    static final String SOURCE = "adsb.fi";
    /** Anything above this is milliseconds since the epoch; below it, seconds (year ~5138 in seconds). */
    private static final double MILLIS_THRESHOLD = 1e11;

    public List<PositionReport> map(AdsbFiResponse response, Instant receivedAt) {
        if (response == null) {
            return List.of();
        }
        List<PositionReport> out = new ArrayList<>(response.entries().size());
        for (AdsbFiResponse.Aircraft a : response.entries()) {
            PositionReport r = map(a, receivedAt);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    PositionReport map(AdsbFiResponse.Aircraft a, Instant receivedAt) {
        String hex = trimToNull(a.hex());
        if (hex == null) {
            return null;
        }
        Integer altitude = null;
        Boolean onGround = null;
        if (a.altBaro() instanceof Number n) {
            altitude = (int) Math.round(n.doubleValue());
        } else if (a.altBaro() instanceof String s && s.trim().equalsIgnoreCase("ground")) {
            onGround = Boolean.TRUE;
        }

        Instant positionTime = null;
        if (a.lat() != null && a.lon() != null && a.seenPos() != null) {
            positionTime = receivedAt.minusMillis(Math.round(a.seenPos() * 1000));
        }
        Instant fieldsTime = a.seen() != null ? receivedAt.minusMillis(Math.round(a.seen() * 1000)) : receivedAt;

        Double rate = a.baroRate() != null ? a.baroRate() : a.geomRate();
        return new PositionReport(
                hex.toLowerCase(Locale.ROOT),
                trimToNull(a.flight()),
                trimToNull(a.r()),
                trimToNull(a.t()),
                a.lat(), a.lon(),
                altitude, onGround,
                a.gs(), a.track(),
                rate == null ? null : (int) Math.round(rate),
                trimToNull(a.squawk()),
                positionTime, fieldsTime, receivedAt,
                SOURCE, trimToNull(a.type()), false);
    }

    /** Provider clock minus local clock at receipt; positive means the provider is ahead. */
    public java.time.Duration clockSkew(AdsbFiResponse response, Instant receivedAt) {
        if (response == null || response.now() == null) {
            return java.time.Duration.ZERO;
        }
        return java.time.Duration.between(receivedAt, toInstant(response.now(), receivedAt));
    }

    static Instant toInstant(Double now, Instant fallback) {
        if (now == null || !Double.isFinite(now) || now <= 0) {
            return fallback;
        }
        long millis = now > MILLIS_THRESHOLD ? Math.round(now) : Math.round(now * 1000);
        return Instant.ofEpochMilli(millis);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
