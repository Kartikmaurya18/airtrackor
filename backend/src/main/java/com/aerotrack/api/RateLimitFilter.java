package com.aerotrack.api;

import com.aerotrack.config.AeroTrackProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client-address token bucket for /api/** (HLD 5: rate limits before any public release). Each address
 * gets {@code burst} requests at once and refills at {@code requestsPerMinute}. Over the limit: 429 with a
 * problem-detail body and Retry-After. The client address is the real one when the server runs behind the
 * reverse proxy with forward-headers-strategy=native (prod profile).
 */
@Component
@ConditionalOnProperty(name = "aerotrack.rate-limit.enabled", havingValue = "true")
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_TRACKED_CLIENTS = 100_000;

    private static final class Bucket {
        double tokens;
        long updatedMs;

        Bucket(double tokens, long now) {
            this.tokens = tokens;
            this.updatedMs = now;
        }
    }

    private final double perMs;
    private final double burst;
    private final Clock clock;
    private final Counter rejected;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(AeroTrackProperties props, Clock clock, MeterRegistry registry) {
        this.perMs = props.rateLimit().requestsPerMinute() / 60_000.0;
        this.burst = props.rateLimit().burst();
        this.clock = clock;
        this.rejected = Counter.builder("aerotrack.api.rate.limited").register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long waitMs = take(request.getRemoteAddr());
        if (waitMs == 0) {
            chain.doFilter(request, response);
            return;
        }
        rejected.increment();
        long seconds = Math.max(1, (waitMs + 999) / 1000);
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", Long.toString(seconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Too many requests\",\"status\":429,"
                + "\"detail\":\"Too many requests from this address; try again in " + seconds + " s.\"}");
    }

    /** Returns 0 if a token was taken, otherwise milliseconds until one is available. */
    long take(String client) {
        long now = clock.millis();
        if (buckets.size() > MAX_TRACKED_CLIENTS) {
            buckets.entrySet().removeIf(e -> now - e.getValue().updatedMs > 600_000); // forget idle clients
        }
        Bucket b = buckets.computeIfAbsent(client, k -> new Bucket(burst, now));
        synchronized (b) {
            b.tokens = Math.min(burst, b.tokens + (now - b.updatedMs) * perMs);
            b.updatedMs = now;
            if (b.tokens >= 1) {
                b.tokens -= 1;
                return 0;
            }
            return (long) Math.ceil((1 - b.tokens) / perMs);
        }
    }
}
