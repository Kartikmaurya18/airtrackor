package com.aerotrack.provider.adsbfi;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.provider.SourceInfo;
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
import java.util.List;

/**
 * adsb.fi open data, area query. Terms: personal, non-commercial use only; 1 request per second on public
 * endpoints; credit and link required. Use for the private prototype only.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.source", havingValue = "adsbfi")
public class AdsbFiProvider implements AircraftProvider {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AdsbFiProvider.class);

    private final AeroTrackProperties.AdsbFi cfg;
    private final AdsbFiMapper mapper;
    private final Clock clock;
    private final RestClient client;
    private volatile boolean skewLogged;

    public AdsbFiProvider(AeroTrackProperties props, AdsbFiMapper mapper, Clock clock) {
        this.cfg = props.adsbfi();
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

    @Override
    public List<PositionReport> poll() throws ProviderException {
        try {
            AdsbFiResponse body = client.get()
                    .uri("/v2/lat/{lat}/lon/{lon}/dist/{dist}", cfg.lat(), cfg.lon(), cfg.distNm())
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
