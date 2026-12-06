package com.aerotrack.provider.merged;

import com.aerotrack.config.AeroTrackProperties;
import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OpenSky Network area query (GET /states/all with a bounding box). The box is the square around the configured
 * circle. OpenSky charges "credits" by box size (1 up to 25 square degrees, 2 up to 100, 3 up to 400, 4 above) against a
 * daily allowance (400 anonymous, 4,000 signed in), so {@link #minInterval()} refuses an interval that would run out
 * of credits before the day ends. Signing in uses OAuth2 client credentials; the secret is never logged.
 */
class OpenSkyClient {

    private static final Logger log = LoggerFactory.getLogger(OpenSkyClient.class);
    static final int ANONYMOUS_CREDITS_PER_DAY = 400;
    static final int SIGNED_IN_CREDITS_PER_DAY = 4_000;
    /** Spend at most this share of the day's credits; the rest is a safety margin (restarts, retries). */
    static final double CREDIT_SHARE = 0.9;

    record Box(double lamin, double lomin, double lamax, double lomax) {
        double squareDegrees() {
            return (lamax - lamin) * (lomax - lomin);
        }
    }

    private final OpenSkyProperties props;
    private final List<Box> boxes;
    private final Clock clock;
    private final RestClient client;
    private final RestClient authClient;
    private String token;
    private Instant tokenUntil = Instant.EPOCH;

    /** One circle (the single adsb.fi centre). */
    OpenSkyClient(OpenSkyProperties props, AeroTrackProperties.AdsbFi area, Clock clock) {
        this(props, area, List.of(boxAround(area.lat(), area.lon(), area.distNm())), clock);
    }

    /** One box per city circle; each is a request (and its credits) per cycle. */
    OpenSkyClient(OpenSkyProperties props, AeroTrackProperties.AdsbFi area, List<Box> boxes, Clock clock) {
        this.props = props;
        this.clock = clock;
        this.boxes = List.copyOf(boxes);
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(area.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(area.timeout());
        this.client = RestClient.builder().baseUrl(props.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, area.userAgent()).requestFactory(factory).build();
        this.authClient = props.signedIn()
                ? RestClient.builder().defaultHeader(HttpHeaders.USER_AGENT, area.userAgent()).requestFactory(factory).build()
                : null;
    }

    static Box boxAround(double lat, double lon, int radiusNm) {
        double dLat = radiusNm / 60.0;
        double dLon = radiusNm / (60.0 * Math.cos(Math.toRadians(lat)));
        return new Box(Math.max(-90, lat - dLat), Math.max(-180, lon - dLon), Math.min(90, lat + dLat),
                Math.min(180, lon + dLon));
    }

    /** Credits one request costs for a box of this size. */
    static int creditCost(double squareDegrees) {
        return squareDegrees <= 25 ? 1 : squareDegrees <= 100 ? 2 : squareDegrees <= 400 ? 3 : 4;
    }

    /** The shortest interval that stays within the day's credits for this box and sign-in state. */
    Duration minInterval() {
        int perDay = props.signedIn() ? SIGNED_IN_CREDITS_PER_DAY : ANONYMOUS_CREDITS_PER_DAY;
        int creditsPerCycle = boxes.stream().mapToInt(b -> creditCost(b.squareDegrees())).sum();
        double cyclesPerDay = perDay * CREDIT_SHARE / creditsPerCycle;
        return Duration.ofSeconds((long) Math.ceil(86_400 / cyclesPerDay));
    }

    /**
     * Asks each box in turn and merges the answers: an aircraft seen in two overlapping boxes appears once, with its
     * newest position. If some boxes fail the rest still count; only when all fail is the poll a failure.
     */
    List<PositionReport> poll() throws ProviderException {
        Map<String, PositionReport> merged = new java.util.LinkedHashMap<>();
        ProviderException firstFailure = null;
        int failed = 0;
        for (Box box : boxes) {
            try {
                for (PositionReport r : pollBox(box)) {
                    merged.merge(r.icao24(), r, (x, y) -> y.positionTime().isAfter(x.positionTime()) ? y : x);
                }
            } catch (ProviderException e) {
                failed++;
                if (firstFailure == null) {
                    firstFailure = e;
                }
                if (boxes.size() > 1) {
                    log.warn("OpenSky area failed: {}", e.getMessage());
                }
            }
        }
        if (failed == boxes.size()) {
            throw firstFailure;
        }
        return new java.util.ArrayList<>(merged.values());
    }

    private List<PositionReport> pollBox(Box box) throws ProviderException {
        try {
            RestClient.RequestHeadersSpec<?> request = client.get().uri(
                    "/states/all?lamin={a}&lomin={b}&lamax={c}&lomax={d}",
                    f4(box.lamin()), f4(box.lomin()), f4(box.lamax()), f4(box.lomax()));
            String bearer = bearerToken();
            if (bearer != null) {
                request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
            }
            var entity = request.retrieve().toEntity(OpenSkyResponse.class);
            String remaining = entity.getHeaders().getFirst("X-Rate-Limit-Remaining");
            if (remaining != null) {
                log.info("OpenSky credits left today: {}", remaining);
            }
            return OpenSkyMapper.map(entity.getBody(), clock.instant(), props.maxAge());
        } catch (RestClientResponseException e) {
            throw new ProviderException("OpenSky HTTP " + e.getStatusCode().value(), e,
                    retryAfter(e.getResponseHeaders()));
        } catch (RestClientException e) {
            throw new ProviderException("OpenSky request failed: " + e.getMessage(), e);
        }
    }

    /** null when not signed in (anonymous access). */
    private String bearerToken() throws ProviderException {
        if (authClient == null) {
            return null;
        }
        Instant now = clock.instant();
        if (token != null && now.isBefore(tokenUntil)) {
            return token;
        }
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("client_id", props.clientId());
            form.add("client_secret", props.clientSecret());
            Map<String, Object> body = authClient.post().uri(props.authUrl())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (body == null || !(body.get("access_token") instanceof String t)) {
                throw new ProviderException("OpenSky sign-in returned no token", new IllegalStateException("no token"));
            }
            long seconds = body.get("expires_in") instanceof Number n ? n.longValue() : 300;
            token = t;
            tokenUntil = now.plusSeconds(Math.max(30, seconds - 60)); // renew a minute early
            return token;
        } catch (RestClientResponseException e) {
            // The answer may describe the secret's problem; report only the status.
            throw new ProviderException("OpenSky sign-in failed: HTTP " + e.getStatusCode().value(), e);
        } catch (RestClientException e) {
            throw new ProviderException("OpenSky sign-in request failed", e);
        }
    }

    private static String f4(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }

    private static Duration retryAfter(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst("X-Rate-Limit-Retry-After-Seconds");
        if (value == null) {
            value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        }
        try {
            return value == null ? null : Duration.ofSeconds(Math.min(Math.max(0, Long.parseLong(value.trim())), 86_400));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
