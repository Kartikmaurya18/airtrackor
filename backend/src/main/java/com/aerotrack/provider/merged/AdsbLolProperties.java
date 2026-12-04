package com.aerotrack.provider.merged;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * The second source, adsb.lol (aerotrack.adsblol.*). Used only together with aerotrack.source=adsbfi, so the same
 * private-use rules apply. The area is the adsb.fi one.
 *
 * @param pollInterval at least 3 minutes: adsb.lol allows about 500 requests a day
 * @param holdOff      how long the primary source must have been silent about an aircraft before the second
 *                     source's position is used
 */
@ConfigurationProperties("aerotrack.adsblol")
public record AdsbLolProperties(boolean enabled, String baseUrl, Duration pollInterval, Duration holdOff) {
}
