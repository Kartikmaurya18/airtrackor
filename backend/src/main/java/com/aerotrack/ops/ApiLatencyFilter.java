package com.aerotrack.ops;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Times every /api/** request into one timer with percentiles (Spring's own per-URI timers cannot be combined into
 * one 95th percentile) and counts server errors. The monitoring page's own requests are left out, so watching
 * the dashboard does not change the numbers on it.
 */
@Component
public class ApiLatencyFilter extends OncePerRequestFilter {

    static final String LATENCY = "aerotrack.api.latency";
    static final String SERVER_ERRORS = "aerotrack.api.errors";

    private final Timer latency;
    private final Counter serverErrors;

    public ApiLatencyFilter(MeterRegistry registry) {
        this.latency = Timer.builder(LATENCY).description("Time to answer /api requests")
                .publishPercentiles(0.5, 0.95).register(registry);
        this.serverErrors = Counter.builder(SERVER_ERRORS).description("/api requests that ended in a server error (5xx except 503, which means a feature is off) or an exception")
                .register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !uri.startsWith("/api/") || uri.startsWith("/api/v1/ops");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
            // 503 is this API's deliberate answer when a database feature is switched off (see
            // FeatureDisabledException), not a malfunction, so it is not counted as an error.
            int status = response.getStatus();
            if (status >= 500 && status != 503) {
                serverErrors.increment();
            }
        } catch (ServletException | IOException | RuntimeException e) {
            serverErrors.increment();
            throw e;
        } finally {
            latency.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }
}
