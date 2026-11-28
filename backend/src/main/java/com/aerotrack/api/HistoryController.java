package com.aerotrack.api;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.history.HistoryRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Stored, sampled positions for one aircraft (HLD: Phase 3). Needs the "db" profile. */
@RestController
public class HistoryController {

    private static final Pattern ICAO24 = Pattern.compile("~?[0-9a-f]{6}");
    private static final int MAX_LIMIT = 10_000;

    private final ObjectProvider<HistoryRepository> repository;
    private final Clock clock;
    private final Duration maxWindow;
    private final List<String> storedSources;

    public HistoryController(ObjectProvider<HistoryRepository> repository, Clock clock, AeroTrackProperties props) {
        this.repository = repository;
        this.clock = clock;
        this.maxWindow = props.history().maxWindow();
        this.storedSources = props.history().storeSources();
    }

    /**
     * Positions with from &lt;= time &lt; to, oldest first. Defaults to the last hour. If {@code truncated} is true,
     * ask again with {@code from = nextFrom}.
     */
    @GetMapping("/api/v1/aircraft/{icao24}/history")
    public HistoryResponse history(@PathVariable String icao24,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                   @RequestParam(defaultValue = "5000") int limit) {
        HistoryRepository repo = repository.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("History is not enabled on this server (start it with the db profile).");
        }
        String key = icao24.toLowerCase(Locale.ROOT);
        if (!ICAO24.matcher(key).matches()) {
            throw new IllegalArgumentException("icao24 must be 6 hex characters, optionally prefixed with ~");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        Instant end = to != null ? to : clock.instant();
        Instant start = from != null ? from : end.minus(Duration.ofHours(1));
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (Duration.between(start, end).compareTo(maxWindow) > 0) {
            throw new IllegalArgumentException("A request may cover at most " + maxWindow.toHours() + " hours");
        }
        List<HistoryRepository.Point> points = repo.positions(key, start, end, limit + 1);
        boolean truncated = points.size() > limit;
        List<HistoryRepository.Point> page = truncated ? points.subList(0, limit) : points;
        Instant nextFrom = truncated ? page.getLast().time().plusNanos(1_000) : null; // timestamptz has microseconds
        return new HistoryResponse(key, start, end, page.size(), truncated, nextFrom, storedSources, page,
                repo.gaps(start, end));
    }

    public record HistoryResponse(String icao24, Instant from, Instant to, int count, boolean truncated,
                                  Instant nextFrom, List<String> storedSources, List<HistoryRepository.Point> points,
                                  List<HistoryRepository.Gap> gaps) {
    }
}
