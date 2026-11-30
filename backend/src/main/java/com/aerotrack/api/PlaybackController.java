package com.aerotrack.api;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.history.HistoryRepository;
import com.aerotrack.history.HistoryRepository.AreaPoint;
import com.aerotrack.model.BoundingBox;
import com.aerotrack.provider.AircraftProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Playback (Week 4): what was recorded, and every recorded aircraft in a map area over a short time window.
 * The browser loads one window at a time and interpolates between the samples. Needs the "db" profile.
 */
@RestController
@RequestMapping("/api/v1/history")
public class PlaybackController {

    static final Duration MAX_SPAN = Duration.ofMinutes(30);
    static final int MAX_ROWS = 150_000;
    /** Field order of each row in {@link AreaResponse#rows()}: compact, like the live stream. */
    static final List<String> FIELDS = List.of("icao24", "timeMs", "lat", "lon", "altitudeBaroFt", "onGround",
            "groundSpeedKt", "trackDeg", "callsign");

    private final ObjectProvider<HistoryRepository> repository;
    private final AircraftProvider provider;
    private final AeroTrackProperties.History cfg;
    private final double maxBboxSpanDeg;

    public PlaybackController(ObjectProvider<HistoryRepository> repository, AircraftProvider provider,
                              AeroTrackProperties props) {
        this.repository = repository;
        this.provider = provider;
        this.cfg = props.history();
        this.maxBboxSpanDeg = props.realtime().maxBboxSpanDeg();
    }

    /**
     * What can be played back. {@code recording} is false when the current source may not be stored (adsb.fi's
     * terms): playback then only has older recordings of other sources, if any.
     */
    @GetMapping("/range")
    public RangeResponse range() {
        HistoryRepository repo = repo();
        HistoryRepository.Range r = repo.range();
        String current = provider.info().id();
        boolean recording = cfg.storeSources().contains(current);
        return new RangeResponse(r.oldest(), r.newest(), cfg.retention().toHours(), cfg.sampleInterval().toSeconds(),
                cfg.storeSources(), current, recording,
                recording ? null : "Positions from " + current + " are not stored: its terms do not allow it.");
    }

    /** Recorded positions in {@code bbox} (west,south,east,north) with from &lt;= time &lt; to, at most 30 minutes. */
    @GetMapping("/area")
    public AreaResponse area(@RequestParam String bbox,
                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        HistoryRepository repo = repo();
        BoundingBox box = BoundingBox.parse(bbox);
        if (box.north() - box.south() > maxBboxSpanDeg || box.east() - box.west() > maxBboxSpanDeg) {
            throw new IllegalArgumentException("bbox may span at most " + (int) maxBboxSpanDeg + " degrees");
        }
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (Duration.between(from, to).compareTo(MAX_SPAN) > 0) {
            throw new IllegalArgumentException("A request may cover at most " + MAX_SPAN.toMinutes() + " minutes");
        }
        List<AreaPoint> points = repo.area(box, from, to, MAX_ROWS + 1);
        boolean truncated = points.size() > MAX_ROWS;
        List<AreaPoint> page = truncated ? points.subList(0, MAX_ROWS) : points;
        List<List<Object>> rows = new ArrayList<>(page.size());
        for (AreaPoint p : page) {
            rows.add(Arrays.asList(p.icao24(), p.timeMs(), p.lat(), p.lon(), p.altitudeBaroFt(), p.onGround(),
                    p.groundSpeedKt(), p.trackDeg(), p.callsign()));
        }
        return new AreaResponse(from, to, rows.size(), truncated, FIELDS, rows, repo.gaps(from, to));
    }

    private HistoryRepository repo() {
        HistoryRepository repo = repository.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("Playback needs a database (start the server with the db profile).");
        }
        return repo;
    }

    public record RangeResponse(Instant oldest, Instant newest, long retentionHours, long sampleIntervalSeconds,
                                List<String> storedSources, String currentSource, boolean recording, String note) {
    }

    public record AreaResponse(Instant from, Instant to, int count, boolean truncated, List<String> fields,
                               List<List<Object>> rows, List<HistoryRepository.Gap> gaps) {
    }
}
