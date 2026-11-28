package com.aerotrack.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * All tunables in one place. Values live in application.yml; thresholds are the HLD's
 * proposed starting points and are expected to be tuned.
 */
@Validated
@ConfigurationProperties("aerotrack")
public record AeroTrackProperties(
        @NotNull SourceType source,
        @NotNull @Valid Freshness freshness,
        @NotNull @Valid State state,
        @NotNull @Valid Synthetic synthetic,
        @NotNull @Valid AdsbFi adsbfi,
        @NotNull @Valid Realtime realtime,
        @NotNull @Valid History history,
        @NotNull @Valid Airports airports,
        @NotNull @Valid FlightInfo flightInfo) {

    public enum SourceType { SYNTHETIC, ADSBFI }

    public record Freshness(
            @NotNull Duration liveFor,
            @NotNull Duration removeAfter,
            @NotNull Duration feedDelayedAfter) {
    }

    public record State(
            @Min(1) @Max(1000) int trailLength,
            @DecimalMin("100") double maxPlausibleSpeedKt,
            @NotNull Duration jumpCheckWindow) {
    }

    public record Synthetic(
            @Min(1) @Max(100_000) int aircraftCount,
            @DecimalMin("-90") @DecimalMax("90") double centerLat,
            @DecimalMin("-180") @DecimalMax("180") double centerLon,
            @DecimalMin("5") @DecimalMax("1500") double radiusNm,
            @NotNull Duration pollInterval,
            long seed,
            @DecimalMin("0") @DecimalMax("1") double faultRate) {
    }

    public record AdsbFi(
            @NotBlank String baseUrl,
            @DecimalMin("-90") @DecimalMax("90") double lat,
            @DecimalMin("-180") @DecimalMax("180") double lon,
            @Min(1) @Max(250) int distNm,
            @NotNull Duration pollInterval,
            @NotNull Duration timeout,
            @NotBlank String userAgent) {
    }

    public record Realtime(
            @NotNull Duration batchInterval,
            @NotNull Duration heartbeatInterval,
            @Min(1) int maxSessions,
            @NotNull Duration sendTimeout,
            @DecimalMin("0.01") @DecimalMax("360") double maxBboxSpanDeg,
            @Min(1) int maxSnapshotAircraft,
            @Min(256) int maxInboundMessageBytes,
            @Min(1) int maxSubscribesPer10s,
            @NotEmpty List<String> allowedOrigins,
            @NotNull List<@Valid LodTier> lod) {

        /** Update interval for a client zoomed out below the given zoom; first matching tier wins. */
        public long updateIntervalMs(Double zoom) {
            if (zoom == null) {
                return 0;
            }
            for (LodTier t : lod) {
                if (zoom < t.belowZoom()) {
                    return t.updateInterval().toMillis();
                }
            }
            return 0;
        }
    }

    /** Level of detail: clients zoomed out below belowZoom get updates at most every updateInterval. */
    public record LodTier(@DecimalMin("0") double belowZoom, @NotNull Duration updateInterval) {
    }

    /** Sampled position history in PostgreSQL (Phase 3). Only sources listed in storeSources are stored. */
    public record History(
            boolean enabled,
            @NotNull Duration sampleInterval,
            @DecimalMin("1") double significantTrackChangeDeg,
            @Min(1) int significantAltitudeChangeFt,
            @NotNull Duration retention,
            @NotNull List<String> storeSources,
            @Min(1000) int queueCapacity,
            @Min(1) int batchSize,
            @NotNull Duration flushInterval,
            @NotNull Duration maxWindow) {
    }

    /** Airport reference data from OurAirports (public domain). */
    public record Airports(
            boolean enabled,
            boolean importOnStart,
            @NotBlank String csvUrl,
            @NotEmpty List<String> countries,
            @NotEmpty List<String> types) {
    }

    /**
     * Airline names and routes from Virtual Radar Server's standing data (CC0, community-maintained), fetched
     * per file when an aircraft is selected and cached in memory.
     */
    public record FlightInfo(
            boolean enabled,
            @NotBlank String baseUrl,
            @NotNull Duration cacheTtl,
            @NotNull Duration timeout) {
    }
}
