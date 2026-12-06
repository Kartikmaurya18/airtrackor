package com.aerotrack.analytics;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Counts of the aircraft tracked right now, for the Analytics panel. */
@RestController
@ConditionalOnProperty(name = "aerotrack.analytics.enabled", havingValue = "true", matchIfMissing = true)
public class AnalyticsController {

    private final AnalyticsService service;

    public AnalyticsController(AnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/analytics/overview")
    public ResponseEntity<Map<String, Object>> overview() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.overview());
    }
}
