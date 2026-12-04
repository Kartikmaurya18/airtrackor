package com.aerotrack.provider.merged;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.provider.SourceInfo;
import com.aerotrack.provider.adsbfi.AdsbFiMapper;
import com.aerotrack.provider.adsbfi.AdsbFiProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * adsb.fi plus adsb.lol, merged by {@link SourceMerger}. adsb.fi is polled as usual; adsb.lol only when its own,
 * much longer interval has passed (daily request quota). A failure of the second source never affects the first:
 * it is logged and asked again later. Private live mode only, like adsb.fi itself.
 */
@Component
@Primary
@ConditionalOnExpression("'${aerotrack.source:synthetic}'.equalsIgnoreCase('adsbfi') and ${aerotrack.adsblol.enabled:false}")
public class MergedProvider implements AircraftProvider {

    private static final Logger log = LoggerFactory.getLogger(MergedProvider.class);
    static final Duration MIN_SECOND_INTERVAL = Duration.ofMinutes(3);

    /** One poll of a source. */
    interface Fetch {
        List<PositionReport> poll() throws ProviderException;
    }

    private final Fetch primary;
    private final Fetch secondary;
    private final Duration primaryInterval;
    private final Duration secondInterval;
    private final SourceMerger merger;
    private final Clock clock;
    private Instant nextSecondPoll = Instant.EPOCH;

    @Autowired
    public MergedProvider(AdsbFiProvider adsbfi, AeroTrackProperties props, AdsbLolProperties lol, AdsbFiMapper mapper,
                          Clock clock) {
        this(adsbfi::poll, new AdsbLolClient(lol, props.adsbfi(), mapper, clock)::poll, adsbfi.pollInterval(),
                lol.pollInterval(), lol.holdOff(), clock);
    }

    MergedProvider(Fetch primary, Fetch secondary, Duration primaryInterval, Duration secondInterval, Duration holdOff,
                   Clock clock) {
        if (secondInterval.compareTo(MIN_SECOND_INTERVAL) < 0) {
            throw new IllegalArgumentException("aerotrack.adsblol.poll-interval must be at least 3m (daily request quota)");
        }
        this.primary = primary;
        this.secondary = secondary;
        this.primaryInterval = primaryInterval;
        this.secondInterval = secondInterval;
        this.merger = new SourceMerger(holdOff);
        this.clock = clock;
    }

    @Override
    public String id() {
        return "adsb.fi+adsb.lol";
    }

    @Override
    public SourceInfo info() {
        return new SourceInfo(id(), "adsb.fi and adsb.lol live data (private prototype)", false,
                "Data: adsb.fi and adsb.lol (ODbL)", "https://adsb.fi",
                "Personal, non-commercial use only. Not for public display.");
    }

    @Override
    public Duration pollInterval() {
        return primaryInterval;
    }

    @Override
    public List<PositionReport> poll() throws ProviderException {
        List<PositionReport> first = primary.poll(); // a failure here is the feed failing, as before
        List<PositionReport> second = List.of();
        Instant now = clock.instant();
        if (!now.isBefore(nextSecondPoll)) {
            nextSecondPoll = now.plus(secondInterval);
            try {
                second = secondary.poll();
            } catch (ProviderException e) {
                Duration wait = e.retryAfter().filter(r -> r.compareTo(secondInterval) > 0).orElse(secondInterval);
                nextSecondPoll = now.plus(wait);
                log.warn("Second source failed: {}. Asking again in {} s", e.getMessage(), wait.toSeconds());
            }
        }
        List<PositionReport> merged = merger.merge(first, second, now);
        if (!second.isEmpty()) {
            log.info("Second source: {} reports, {} used to fill gaps", second.size(), merged.size() - first.size());
        }
        return merged;
    }
}
