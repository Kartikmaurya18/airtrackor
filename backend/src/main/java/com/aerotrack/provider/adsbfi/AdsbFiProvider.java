package com.aerotrack.provider.adsbfi;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.provider.SourceInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * adsb.fi open data, area query. Terms: personal, non-commercial use only; 1 request per second on public
 * endpoints; credit and link required. Use for the private prototype only.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.source", havingValue = "adsbfi")
public class AdsbFiProvider implements AircraftProvider {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AdsbFiProvider.class);

    /** The public limit is 1 request per second; stay just above it. */
    static final Duration MIN_SPACING = Duration.ofMillis(1100);

    private final AeroTrackProperties.AdsbFi cfg;
    private final AdsbFiMapper mapper;
    private final Clock clock;
    private final RestClient client;
    private final List<AdsbFiRegions.Region> regions;
    private volatile boolean skewLogged;
    private long lastRequestNanos;

    public AdsbFiProvider(AeroTrackProperties props, AdsbFiMapper mapper, Clock clock,
                          @Value("${aerotrack.adsbfi.regions:}") String regionsSpec) {
        this.cfg = props.adsbfi();
        this.regions = AdsbFiRegions.parse(regionsSpec,
                new AdsbFiRegions.Region("default", cfg.lat(), cfg.lon(), cfg.distNm()));
        if (regions.size() > 1) {
            log.info("adsb.fi: {} regions, asked one after another: {}", regions.size(),
                    regions.stream().map(AdsbFiRegions.Region::name).toList());
        }
        this.mapper = mapper;
        this.clock = clock;
        if (cfg.pollInterval().compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("aerotrack.adsbfi.poll-interval must be at least 1s (provider limit)");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(cfg.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(cfg.timeout());
        this.client = RestClient.builder()
                .baseUrl(cfg.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, cfg.userAgent())
                .requestFactory(factory)
                .build();
    }

    @Override
    public String id() {
        return AdsbFiMapper.SOURCE;
    }

    @Override
    public SourceInfo info() {
        return new SourceInfo(id(), "adsb.fi live data (private prototype)", false,
                "Data: adsb.fi", "https://adsb.fi",
                "Personal, non-commercial use only. Not for public display.");
    }

    @Override
    public Duration pollInterval() {
        return cfg.pollInterval();
    }

    /** The circles asked about (one, or one per city). */
    public List<AdsbFiRegions.Region> regions() {
        return regions;
    }

    /**
     * Asks each region in turn (never faster than the provider's 1 request per second) and merges the answers: an
     * aircraft seen in two overlapping circles appears once, with its newest position. If some regions fail the rest
     * still count; only when every region fails is the poll a failure (which triggers back-off).
     */
    @Override
    public List<PositionReport> poll() throws ProviderException {
        Map<String, PositionReport> merged = new LinkedHashMap<>();
        ProviderException firstFailure = null;
        int failed = 0;
        for (AdsbFiRegions.Region region : regions) {
            try {
                for (PositionReport r : fetch(region)) {
                    merged.merge(r.icao24(), r, (x, y) -> y.positionTime().isAfter(x.positionTime()) ? y : x);
                }
            } catch (ProviderException e) {
                failed++;
                if (firstFailure == null) {
                    firstFailure = e;
                }
                log.warn("adsb.fi region {} failed: {}", region.name(), e.getMessage());
            }
        }
        if (failed == regions.size()) {
            throw firstFailure;
        }
        return new java.util.ArrayList<>(merged.values());
    }

    private List<PositionReport> fetch(AdsbFiRegions.Region region) throws ProviderException {
        throttle();
        try {
            AdsbFiResponse body = client.get()
                    .uri("/v2/lat/{lat}/lon/{lon}/dist/{dist}", region.lat(), region.lon(), region.distNm())
                    .retrieve()
                    .body(AdsbFiResponse.class);
            Instant receivedAt = clock.instant();
            Duration skew = mapper.clockSkew(body, receivedAt);
            if (Math.abs(skew.toMillis()) > 2_000 && !skewLogged) {
                log.info("adsb.fi clock differs from local clock by {} ms; times are anchored to local receive time", skew.toMillis());
                skewLogged = true;
            }
            return mapper.map(body, receivedAt);
        } catch (RestClientResponseException e) {
            Duration retryAfter = parseRetryAfter(e.getResponseHeaders());
            throw new ProviderException("adsb.fi HTTP " + e.getStatusCode().value(), e, retryAfter);
        } catch (RestClientException e) {
            throw new ProviderException("adsb.fi request failed: " + e.getMessage(), e);
        }
    }

    /** At least {@link #MIN_SPACING} between two requests, whichever region or poll they belong to. */
    private void throttle() {
        long wait = MIN_SPACING.toNanos() - (System.nanoTime() - lastRequestNanos);
        if (lastRequestNanos != 0 && wait > 0) {
            try {
                Thread.sleep(Duration.ofNanos(wait));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestNanos = System.nanoTime();
    }

    static Duration parseRetryAfter(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds >= 0 ? Duration.ofSeconds(Math.min(seconds, 3600)) : null;
        } catch (NumberFormatException e) {
            return null; // HTTP-date form: fall back to our own backoff
        }
    }
}
