package com.aerotrack.alert;

import com.aerotrack.account.AccountDeleted;
import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.mail.AlertMailer;
import com.aerotrack.state.StateStore;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks every alert rule against the live picture every 5 seconds and stores the alerts that fire. Rules are
 * kept in memory (loaded once, then updated as users add or delete them), so an idle server does not query the
 * database: on Neon that keeps the free compute allowance for real work.
 *
 * Runs only while the server runs: on Render's free plan the server sleeps after 15 minutes without visitors, and
 * nothing is checked while it sleeps. One server instance only (rules and state are in this process).
 */
@Component
@ConditionalOnProperty(name = "aerotrack.accounts.enabled", havingValue = "true")
public class AlertEngine {

    private static final Logger log = LoggerFactory.getLogger(AlertEngine.class);
    static final Duration KEEP_EVENTS_FOR = Duration.ofDays(7);

    private final AlertRepository repo;
    private final StateStore store;
    private final Clock clock;
    private final AlertDetector detector;
    private final ObjectProvider<AlertMailer> mailer;
    private final MeterRegistry registry;

    private final Map<Long, AlertRule> rules = new ConcurrentHashMap<>();
    private final Map<Long, Long> latestEventId = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    public AlertEngine(AlertRepository repo, StateStore store, AeroTrackProperties props, Clock clock,
                       ObjectProvider<AlertMailer> mailer, MeterRegistry registry) {
        this.registry = registry;
        this.mailer = mailer;
        this.repo = repo;
        this.store = store;
        this.clock = clock;
        this.detector = new AlertDetector(props.freshness().liveFor());
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    public void check() {
        try {
            if (!loaded) {
                load();
            }
            if (rules.isEmpty()) {
                return;
            }
            Instant now = clock.instant();
            List<AlertDetector.Fired> fired;
            synchronized (detector) {
                fired = detector.check(new ArrayList<>(rules.values()), store::get, now);
            }
            for (AlertDetector.Fired f : fired) {
                try {
                    long id = repo.recordEvent(f.rule(), f.message(), f.lat(), f.lon(), now);
                    latestEventId.merge(f.rule().userId(), id, Math::max);
                    registry.counter("aerotrack.alerts.fired", "kind", f.rule().kind()).increment();
                    mailer.ifAvailable(m -> m.alertFired(f.rule().userId(), f.message(), now));
                } catch (DataIntegrityViolationException gone) {
                    rules.remove(f.rule().id()); // deleted meanwhile (rule or account)
                } catch (DataAccessException e) {
                    // One alert lost; keep going so the others are stored.
                    log.warn("Alert not stored ({}): {}", f.message(), e.getMostSpecificCause().getMessage());
                }
            }
        } catch (DataAccessException e) {
            log.warn("Alert check skipped: database unavailable ({})", e.getMostSpecificCause().getMessage());
        }
    }

    @Scheduled(cron = "0 17 * * * *", zone = "UTC")
    public void prune() {
        try {
            int n = repo.prune(clock.instant().minus(KEEP_EVENTS_FOR));
            if (n > 0) {
                log.info("Deleted {} old alerts", n);
            }
        } catch (DataAccessException e) {
            log.warn("Alert cleanup skipped: {}", e.getMostSpecificCause().getMessage());
        }
    }

    private void load() {
        Map<Long, AlertRule> fresh = new ConcurrentHashMap<>();
        repo.allRules().forEach(r -> fresh.put(r.id(), r));
        Map<Long, Long> latest = repo.latestEventIds();
        // Rules added through the API while loading are already in `rules`; keep them.
        fresh.forEach(rules::putIfAbsent);
        latest.forEach((user, id) -> latestEventId.merge(user, id, Math::max));
        loaded = true;
        log.info("Alert rules loaded: {}", rules.size());
    }

    void added(AlertRule rule) {
        rules.put(rule.id(), rule);
    }

    void removed(AlertRule rule) {
        rules.remove(rule.id());
    }

    @EventListener
    public void accountDeleted(AccountDeleted e) {
        rules.values().removeIf(r -> r.userId() == e.accountId());
        latestEventId.remove(e.accountId());
    }

    /**
     * Newest alert id for the user, if known without asking the database (null: unknown, ask the database). Used
     * by the app's polling: "anything after 41?" is answered from memory.
     */
    Long latestEventId(long userId) {
        if (!loaded) {
            return null;
        }
        return latestEventId.getOrDefault(userId, 0L);
    }

    int ruleCount() {
        return rules.size();
    }
}
