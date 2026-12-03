package com.aerotrack.api;

import com.aerotrack.config.AeroTrackProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;

/**
 * Per-client-address token bucket for /api/** (HLD 5: rate limits before any public release). Each address
 * gets {@code burst} requests at once and refills at {@code requestsPerMinute}. Over the limit: 429 with a
 * problem-detail body and Retry-After. The client address is the real one when the server runs behind the
 * reverse proxy with forward-headers-strategy=native (prod profile). See also {@link AccountWriteLimitFilter}.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.rate-limit.enabled", havingValue = "true")
public class RateLimitFilter extends OncePerRequestFilter {

    private final TokenBucketLimiter limiter;
    private final Counter rejected;

    public RateLimitFilter(AeroTrackProperties props, Clock clock, MeterRegistry registry) {
        this.limiter = new TokenBucketLimiter(props.rateLimit().requestsPerMinute(), props.rateLimit().burst(), clock);
        this.rejected = Counter.builder("aerotrack.api.rate.limited").tag("by", "address").register(registry);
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
        TokenBucketLimiter.reject(response, waitMs, "this address");
    }

    /** Returns 0 if a token was taken, otherwise milliseconds until one is available. */
    long take(String client) {
        return limiter.take(client);
    }
}
