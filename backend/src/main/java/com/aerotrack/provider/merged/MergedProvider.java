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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/**
 * adsb.fi plus slower second sources (adsb.lol, OpenSky), merged by {@link SourceMerger}. adsb.fi is polled as usual;
 * each second source only when its own, much longer interval has passed (daily request quotas). A failure of a second
 * source never affects the first: it is logged and that source is asked again later. Sources are merged in order, so
 * a later source fills only what adsb.fi and the earlier ones left empty. Private live mode only, like adsb.fi itself.
 */
@Component
@Primary
@ConditionalOnExpression("'${aerotrack.source:synthetic}'.equalsIgnoreCase('adsbfi') and "
        + "(${aerotrack.adsblol.enabled:false} or ${aerotrack.opensky.enabled:false})")
public class MergedProvider implements AircraftProvider {

    private static final Logger log = LoggerFactory.getLogger(MergedProvider.class);
    static final Duration MIN_SECOND_INTERVAL = Duration.ofMinutes(3);

    /** One poll of a source. */
    interface Fetch {
        List<PositionReport> poll() throws ProviderException;
    }

    /**
     * A slower source.
     *
     * @param name        shown in logs and in the source label (adsb.lol, OpenSky)
     * @param propertyKey the setting that holds its interval, for the error message
     * @param minInterval the shortest allowed interval (its daily quota)
     */
    record Secondary(String name, String propertyKey, Fetch fetch, Duration interval, Duration minInterval,
                     Duration holdOff) {
    }

    private static final class SecondaryState {
        final Secondary source;
        final SourceMerger merger;
        Instant nextPoll = Instant.EPOCH;
        /** The request that is under way or waiting to be collected; null when there is none. */
        FutureTask<List<PositionReport>> pending;

        SecondaryState(Secondary source) {
            this.source = source;
            this.merger = new SourceMerger(source.holdOff());
        }
    }

    private final Fetch primary;
    private final List<SecondaryState> secondaries = new ArrayList<>();
    private final Duration primaryInterval;
    private final Clock clock;
    private final Executor background;
    private final String id;

    @Autowired
    public MergedProvider(AdsbFiProvider adsbfi, AeroTrackProperties props, AdsbLolProperties lol,
                          OpenSkyProperties openSky, AdsbFiMapper mapper, Clock clock) {
        this(adsbfi::poll, adsbfi.pollInterval(), clock, secondariesFor(adsbfi, props, lol, openSky, mapper, clock),
                task -> Thread.ofVirtual().name("second-source").start(task));
    }

    private static List<Secondary> secondariesFor(AdsbFiProvider adsbfi, AeroTrackProperties props, AdsbLolProperties lol,
                                                  OpenSkyProperties openSky, AdsbFiMapper mapper, Clock clock) {
        List<Secondary> list = new ArrayList<>();
        if (lol.enabled()) {
            list.add(new Secondary("adsb.lol", "aerotrack.adsblol.poll-interval",
                    new AdsbLolClient(lol, props.adsbfi(), mapper, clock)::poll, lol.pollInterval(),
                    MIN_SECOND_INTERVAL, lol.holdOff()));
        }
        if (openSky.enabled()) {
            List<OpenSkyClient.Box> boxes = adsbfi.regions().stream()
                    .map(r -> OpenSkyClient.boxAround(r.lat(), r.lon(), r.distNm())).toList();
            OpenSkyClient client = new OpenSkyClient(openSky, props.adsbfi(), boxes, clock);
            list.add(new Secondary("OpenSky", "aerotrack.opensky.poll-interval", client::poll,
                    openSky.pollInterval(), client.minInterval(), openSky.holdOff()));
        }
        return list;
    }

    /** One second source, as before OpenSky was added. */
    MergedProvider(Fetch primary, Fetch secondary, Duration primaryInterval, Duration secondInterval, Duration holdOff,
                   Clock clock) {
        this(primary, primaryInterval, clock, List.of(new Secondary("adsb.lol", "aerotrack.adsblol.poll-interval",
                secondary, secondInterval, MIN_SECOND_INTERVAL, holdOff)));
    }

    /** Second sources asked on the calling thread, so tests see the answer in the same poll. */
    MergedProvider(Fetch primary, Duration primaryInterval, Clock clock, List<Secondary> seconds) {
        this(primary, primaryInterval, clock, seconds, Runnable::run);
    }

    MergedProvider(Fetch primary, Duration primaryInterval, Clock clock, List<Secondary> seconds,
                   Executor background) {
        StringBuilder name = new StringBuilder("adsb.fi");
        for (Secondary s : seconds) {
            if (s.interval().compareTo(s.minInterval()) < 0) {
                throw new IllegalArgumentException(s.propertyKey() + " must be at least " + describe(s.minInterval())
                        + " (daily request quota)");
            }
            secondaries.add(new SecondaryState(s));
            name.append('+').append(s.name().toLowerCase(java.util.Locale.ROOT));
        }
        this.primary = primary;
        this.primaryInterval = primaryInterval;
        this.clock = clock;
        this.background = background;
        this.id = name.toString();
    }

    private static String describe(Duration d) {
        return d.toSeconds() % 60 == 0 ? d.toMinutes() + "m" : d.toSeconds() + "s";
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public SourceInfo info() {
        List<String> names = new ArrayList<>(List.of("adsb.fi"));
        boolean openSky = false;
        for (SecondaryState s : secondaries) {
            names.add(s.source.name());
            openSky |= s.source.name().equals("OpenSky");
        }
        String attribution = "Data: adsb.fi" + (names.contains("adsb.lol") ? ", adsb.lol (ODbL)" : "")
                + (openSky ? ", The OpenSky Network (opensky-network.org)" : "");
        return new SourceInfo(id(), String.join(" and ", names) + " live data (private prototype)", false,
                attribution, "https://adsb.fi", "Personal, non-commercial use only. Not for public display.");
    }

    @Override
    public Duration pollInterval() {
        return primaryInterval;
    }

    @Override
    public List<PositionReport> poll() throws ProviderException {
        List<PositionReport> merged = primary.poll(); // a failure here is the feed failing, as before
        Instant now = clock.instant();
        for (SecondaryState s : secondaries) {
            // A second source can take a long time (or time out), so the map never waits for it: it is asked in
            // the background and its answer is used by the first poll that finds it ready.
            if (s.pending == null && !now.isBefore(s.nextPoll)) {
                s.nextPoll = now.plus(s.source.interval());
                Fetch fetch = s.source.fetch();
                s.pending = new FutureTask<>(fetch::poll);
                background.execute(s.pending);
            }
            List<PositionReport> got = collect(s, now);
            int before = merged.size();
            merged = s.merger.merge(merged, got, now);
            if (!got.isEmpty()) {
                log.info("{}: {} reports, {} used to fill gaps", s.source.name(), got.size(), merged.size() - before);
            }
        }
        return merged;
    }

    /** The finished answer of a second source, or nothing while it is still being fetched. */
    private List<PositionReport> collect(SecondaryState s, Instant now) {
        if (s.pending == null || !s.pending.isDone()) {
            return List.of();
        }
        FutureTask<List<PositionReport>> done = s.pending;
        s.pending = null;
        try {
            return done.get();
        } catch (ExecutionException e) {
            Duration wait = s.source.interval();
            if (e.getCause() instanceof ProviderException failure) {
                wait = failure.retryAfter().filter(r -> r.compareTo(s.source.interval()) > 0).orElse(wait);
            }
            s.nextPoll = now.plus(wait);
            log.warn("{} failed: {}. Asking again in {} s", s.source.name(), e.getCause().getMessage(), wait.toSeconds());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return List.of();
    }
}
