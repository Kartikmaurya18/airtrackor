package com.aerotrack.ops;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Live numbers about the server itself, for the monitoring page. No aircraft data and no secrets, but it shows how
 * busy the server is, so a public launch should switch it off with aerotrack.ops.enabled=false (then this
 * endpoint does not exist and the page hides its button).
 */
@RestController
@ConditionalOnProperty(name = "aerotrack.ops.enabled", havingValue = "true", matchIfMissing = true)
public class OpsController {

    private final OpsStats stats;

    public OpsController(OpsStats stats) {
        this.stats = stats;
    }

    @GetMapping("/api/v1/ops/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(stats.snapshot());
    }
}
