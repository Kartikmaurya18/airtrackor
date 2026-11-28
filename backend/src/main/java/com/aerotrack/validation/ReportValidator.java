package com.aerotrack.validation;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.AircraftState;
import com.aerotrack.model.Geo;
import com.aerotrack.model.PositionReport;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Range and plausibility checks (HLD 3.1). Bad identity rejects the report. A bad position is stripped so the
 * remaining fields can still be merged; a bad optional field is set to null. Nothing is ever guessed.
 */
@Component
public class ReportValidator {

    private static final Pattern ICAO24 = Pattern.compile("~?[0-9a-f]{6}");
    private static final Duration MAX_FUTURE_SKEW = Duration.ofSeconds(30);
    private static final double MIN_JUMP_DISTANCE_NM = 2.0;
    private static final int MIN_ALTITUDE_FT = -1_500;
    private static final int MAX_ALTITUDE_FT = 80_000;

    private final double maxPlausibleSpeedKt;
    private final Duration jumpCheckWindow;

    public ReportValidator(AeroTrackProperties props) {
        this.maxPlausibleSpeedKt = props.state().maxPlausibleSpeedKt();
        this.jumpCheckWindow = props.state().jumpCheckWindow();
    }

    public Result validate(PositionReport report, AircraftState previous, Instant now) {
        Set<Issue> issues = EnumSet.noneOf(Issue.class);
        if (report.icao24() == null || !ICAO24.matcher(report.icao24()).matches()) {
            issues.add(Issue.BAD_IDENTITY);
            return new Result(report, issues, true);
        }

        PositionReport r = report;
        if (r.trackDeg() != null && (!Double.isFinite(r.trackDeg()) || r.trackDeg() < 0 || r.trackDeg() >= 360)) {
            issues.add(Issue.TRACK_OUT_OF_RANGE);
            r = r.withTrack(null);
        }
        if (r.groundSpeedKt() != null && (!Double.isFinite(r.groundSpeedKt()) || r.groundSpeedKt() < 0)) {
            issues.add(Issue.SPEED_OUT_OF_RANGE);
            r = r.withGroundSpeed(null);
        }
        if (r.altitudeBaroFt() != null && (r.altitudeBaroFt() < MIN_ALTITUDE_FT || r.altitudeBaroFt() > MAX_ALTITUDE_FT)) {
            issues.add(Issue.ALTITUDE_OUT_OF_RANGE);
            r = new PositionReport(r.icao24(), r.callsign(), r.registration(), r.typeCode(), r.lat(), r.lon(), null,
                    r.onGround(), r.groundSpeedKt(), r.trackDeg(), r.verticalRateFpm(), r.squawk(), r.positionTime(),
                    r.fieldsTime(), r.receivedTime(), r.source(), r.sourceType(), r.synthetic());
        }

        if (r.lat() != null || r.lon() != null) {
            Issue positionIssue = checkPosition(r, previous, now);
            if (positionIssue != null) {
                issues.add(positionIssue);
                r = r.withoutPosition();
            }
        }
        return new Result(r, issues, false);
    }

    private Issue checkPosition(PositionReport r, AircraftState previous, Instant now) {
        if (r.lat() == null || r.lon() == null || r.positionTime() == null) {
            return Issue.INCOMPLETE_POSITION;
        }
        double lat = r.lat();
        double lon = r.lon();
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180) {
            return Issue.LAT_LON_OUT_OF_RANGE;
        }
        if (r.positionTime().isAfter(now.plus(MAX_FUTURE_SKEW))) {
            return Issue.FUTURE_POSITION_TIME;
        }
        if (previous != null && r.positionTime().isAfter(previous.positionTime())
                && !previous.positionTime().isBefore(r.positionTime().minus(jumpCheckWindow))) {
            double nm = Geo.distanceNm(previous.lat(), previous.lon(), lat, lon);
            double hours = Duration.between(previous.positionTime(), r.positionTime()).toMillis() / 3_600_000.0;
            if (nm > MIN_JUMP_DISTANCE_NM && hours > 0 && nm / hours > maxPlausibleSpeedKt) {
                // Self-heals: once the previous fix is older than the jump-check window, the next fix is accepted.
                return Issue.POSITION_JUMP;
            }
        }
        return null;
    }

    public enum Issue {
        BAD_IDENTITY,
        INCOMPLETE_POSITION,
        LAT_LON_OUT_OF_RANGE,
        FUTURE_POSITION_TIME,
        POSITION_JUMP,
        TRACK_OUT_OF_RANGE,
        SPEED_OUT_OF_RANGE,
        ALTITUDE_OUT_OF_RANGE
    }

    /** @param rejected true when the whole report must be dropped */
    public record Result(PositionReport report, Set<Issue> issues, boolean rejected) {
    }
}
