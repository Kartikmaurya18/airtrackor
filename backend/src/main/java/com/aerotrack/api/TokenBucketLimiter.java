package com.aerotrack.api;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token bucket per key (a client address, an account): each key may make {@code burst} requests at once and then
 * {@code perMinute} per minute. Idle keys are forgotten when too many are tracked.
 */
public final class TokenBucketLimiter {

    private static final int MAX_TRACKED_KEYS = 100_000;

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
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public TokenBucketLimiter(int perMinute, int burst, Clock clock) {
        this.perMs = perMinute / 60_000.0;
        this.burst = burst;
        this.clock = clock;
    }

    /** Returns 0 if a token was taken, otherwise milliseconds until one is available. */
    public long take(String key) {
        long now = clock.millis();
        if (buckets.size() > MAX_TRACKED_KEYS) {
            buckets.entrySet().removeIf(e -> now - e.getValue().updatedMs > 600_000); // forget idle keys
        }
        Bucket b = buckets.computeIfAbsent(key, k -> new Bucket(burst, now));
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

    /** The 429 answer shared by the limiters: problem-detail JSON with Retry-After. */
    static void reject(jakarta.servlet.http.HttpServletResponse response, long waitMs, String who) throws java.io.IOException {
        long seconds = Math.max(1, (waitMs + 999) / 1000);
        response.setStatus(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", Long.toString(seconds));
        response.setContentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Too many requests\",\"status\":429,"
                + "\"detail\":\"Too many requests from " + who + "; try again in " + seconds + " s.\"}");
    }
}
