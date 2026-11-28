package com.aerotrack.api;

import com.aerotrack.ingest.FeedHealth;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Application and feed health. Actuator's /actuator/health stays available for infrastructure checks. */
@RestController
public class HealthController {

    private final FeedHealth feedHealth;

    public HealthController(FeedHealth feedHealth) {
        this.feedHealth = feedHealth;
    }

    @GetMapping("/api/v1/health")
    public HealthResponse health() {
        return new HealthResponse("UP", feedHealth.snapshot());
    }

    public record HealthResponse(String app, FeedHealth.Snapshot feed) {
    }
}
