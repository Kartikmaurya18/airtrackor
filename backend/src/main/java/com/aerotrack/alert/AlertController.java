package com.aerotrack.alert;

import com.aerotrack.account.CurrentAccount;
import com.aerotrack.airport.Airport;
import com.aerotrack.airport.AirportDirectory;
import com.aerotrack.api.FeatureDisabledException;
import com.aerotrack.api.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * The signed-in user's alert rules and the alerts they produced (shown in the app; checked by
 * {@link AlertEngine}). 401 when signed out; changes need the CSRF header.
 */
@RestController
@RequestMapping("/api/v1/me/alerts")
public class AlertController {

    static final int PAGE = 50;

    private final ObjectProvider<AlertRepository> alerts;
    private final ObjectProvider<AlertEngine> engine;
    private final ObjectProvider<AirportDirectory> airports;

    public AlertController(ObjectProvider<AlertRepository> alerts, ObjectProvider<AlertEngine> engine,
                           ObjectProvider<AirportDirectory> airports) {
        this.alerts = alerts;
        this.engine = engine;
        this.airports = airports;
    }

    @GetMapping
    public List<AlertRule.View> rules(HttpServletRequest request) {
        return repo().rules(user(request)).stream().map(AlertRule::view).toList();
    }

    @PostMapping
    public AlertRule.View add(@RequestBody(required = false) AlertRule.New body, HttpServletRequest request) {
        long user = user(request);
        AlertRule.New r = AlertRule.validated(body);
        String name = null;
        Double lat = null;
        Double lon = null;
        if (r.airportCode() != null) {
            AirportDirectory directory = airports.getIfAvailable();
            if (directory == null) {
                throw new FeatureDisabledException("Airport alerts need the airport list, which is not loaded on this server.");
            }
            Airport a = directory.byCode(r.airportCode())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown airport " + r.airportCode()));
            name = a.name();
            lat = a.lat();
            lon = a.lon();
        }
        AlertRule saved = repo().addRule(user, r, name, lat, lon);
        engine.ifAvailable(e -> e.added(saved));
        return saved.view();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id, HttpServletRequest request) {
        AlertRule gone = repo().deleteRule(user(request), id)
                .orElseThrow(() -> new NotFoundException("No alert " + id));
        engine.ifAvailable(e -> e.removed(gone));
        return ResponseEntity.noContent().build();
    }

    /**
     * Alerts newer than `after` (all recent ones if absent), newest first. The app polls this; when nothing new has
     * fired, the answer comes from memory (unread: null means "unchanged").
     */
    @GetMapping("/events")
    public Events events(@RequestParam(required = false) Long after, HttpServletRequest request) {
        long user = user(request);
        AlertRepository repo = repo();
        AlertEngine e = engine.getIfAvailable();
        Long latest = e == null ? null : e.latestEventId(user);
        if (after != null && latest != null && latest <= after) {
            return new Events(List.of(), null);
        }
        return new Events(repo.events(user, after, PAGE), repo.unread(user));
    }

    @PostMapping("/events/read")
    public ResponseEntity<Void> read(@RequestBody(required = false) ReadUpTo body, HttpServletRequest request) {
        long user = user(request);
        if (body == null || body.upTo() == null) {
            throw new IllegalArgumentException("upTo is required");
        }
        repo().markRead(user, body.upTo());
        return ResponseEntity.noContent().build();
    }

    public record Events(List<AlertEvent> events, Long unread) {
    }

    public record ReadUpTo(Long upTo) {
    }

    private static long user(HttpServletRequest request) {
        Long id = CurrentAccount.id(request);
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to use alerts");
        }
        return id;
    }

    private AlertRepository repo() {
        AlertRepository repo = alerts.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("Alerts need a database (db profile).");
        }
        return repo;
    }
}
