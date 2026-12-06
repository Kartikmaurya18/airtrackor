package com.aerotrack.provider.merged;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * The third source, the OpenSky Network (aerotrack.opensky.*). Used only together with aerotrack.source=adsbfi, so the
 * same private-use rules apply (OpenSky's free API is for research and non-commercial use). The area is the adsb.fi
 * single circle (lat, lon, dist-nm), like adsb.lol.
 *
 * @param clientId     optional; with clientSecret it signs in (OAuth2 client credentials) for the larger daily allowance
 * @param clientSecret never logged
 * @param pollInterval how often it is asked; must respect the daily credits (see {@link OpenSkyClient#minInterval()})
 * @param holdOff      how long the earlier sources must have been silent about an aircraft before OpenSky's position is used
 * @param maxAge       OpenSky often returns old positions; those older than this are dropped, never shown as live
 */
@ConfigurationProperties("aerotrack.opensky")
public record OpenSkyProperties(boolean enabled, String baseUrl, String authUrl, String clientId, String clientSecret,
                                Duration pollInterval, Duration holdOff, Duration maxAge) {

    public boolean signedIn() {
        return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
    }
}
