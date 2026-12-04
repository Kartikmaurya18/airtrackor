package com.aerotrack.provider.merged;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import com.aerotrack.provider.adsbfi.AdsbFiMapper;
import com.aerotrack.provider.adsbfi.AdsbFiResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** adsb.lol area query. Same readsb JSON as adsb.fi, so the same mapper, with its own source name. */
class AdsbLolClient {

    static final String SOURCE = "adsb.lol";

    private final AeroTrackProperties.AdsbFi area;
    private final AdsbFiMapper mapper;
    private final Clock clock;
    private final RestClient client;

    AdsbLolClient(AdsbLolProperties props, AeroTrackProperties.AdsbFi area, AdsbFiMapper mapper, Clock clock) {
        this.area = area;
        this.mapper = mapper;
        this.clock = clock;
        // HTTP/1.1 on purpose: over HTTP/2 this server took about 20 s per request (measured 4 Dec 2026), over
        // HTTP/1.1 about 1 s.
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(area.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(area.timeout());
        this.client = RestClient.builder()
                .baseUrl(props.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, area.userAgent())
                .requestFactory(factory)
                .build();
    }

    List<PositionReport> poll() throws ProviderException {
        try {
            AdsbFiResponse body = client.get()
                    .uri("/v2/lat/{lat}/lon/{lon}/dist/{dist}", area.lat(), area.lon(), area.distNm())
                    .retrieve()
                    .body(AdsbFiResponse.class);
            return mapper.map(body, clock.instant()).stream().map(r -> r.withSource(SOURCE)).toList();
        } catch (RestClientResponseException e) {
            Duration retryAfter = retryAfter(e.getResponseHeaders());
            throw new ProviderException("adsb.lol HTTP " + e.getStatusCode().value(), e, retryAfter);
        } catch (RestClientException e) {
            throw new ProviderException("adsb.lol request failed: " + e.getMessage(), e);
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        try {
            return value == null ? null : Duration.ofSeconds(Math.min(Math.max(0, Long.parseLong(value.trim())), 86_400));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
