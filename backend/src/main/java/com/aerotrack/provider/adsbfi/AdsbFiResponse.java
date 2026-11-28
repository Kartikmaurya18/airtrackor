package com.aerotrack.provider.adsbfi;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Subset of the adsb.fi open-data response (readsb format). The v2 endpoint returns the list under
 * "aircraft"; other versions use "ac". Both are accepted.
 *
 * @param now provider time. Observed in seconds (e.g. 1795875998.001) on 28 Nov 2026; earlier notes recorded
 *            milliseconds. The mapper accepts both.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AdsbFiResponse(Double now, List<Aircraft> aircraft, List<Aircraft> ac) {

    public List<Aircraft> entries() {
        if (aircraft != null) {
            return aircraft;
        }
        return ac != null ? ac : List.of();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Aircraft(
            String hex,
            String type,
            String flight,
            String r,
            String t,
            @JsonProperty("alt_baro") Object altBaro,
            Double gs,
            Double track,
            @JsonProperty("baro_rate") Double baroRate,
            @JsonProperty("geom_rate") Double geomRate,
            String squawk,
            Double lat,
            Double lon,
            @JsonProperty("seen_pos") Double seenPos,
            Double seen) {
    }
}
