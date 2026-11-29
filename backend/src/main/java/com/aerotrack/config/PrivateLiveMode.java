package com.aerotrack.config;

import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;

import java.util.Locale;
import java.util.Map;

/**
 * Private live mode: real aircraft (adsb.fi) on a server, for the owner's personal, non-commercial use only.
 *
 * <p>On a "prod" server, live data is allowed only when BOTH are set:
 * <ul>
 *   <li>{@code aerotrack.private-live=true} (env {@code AEROTRACK_PRIVATE_LIVE}), an explicit choice, and</li>
 *   <li>{@code SITE_PASSWORD=on}: the whole site is behind the login, so only the owner sees the data.</li>
 * </ul>
 * Otherwise the source is switched back to simulated traffic before any bean is created, with a warning: turning
 * the password off can never publish live data. {@link ProductionGuard} checks the same rule again.
 */
public class PrivateLiveMode implements EnvironmentPostProcessor, Ordered {

    public static final String ENABLED = "aerotrack.private-live";
    public static final String SITE_PASSWORD = "SITE_PASSWORD";

    private final Log log;

    public PrivateLiveMode(DeferredLogFactory logs) {
        this.log = logs.getLog(PrivateLiveMode.class);
    }

    /** True when live data may be shown on this server (private live mode on and the site behind the password). */
    public static boolean allowed(Environment env) {
        return env.getProperty(ENABLED, Boolean.class, false)
                && "on".equalsIgnoreCase(env.getProperty(SITE_PASSWORD, "off").trim());
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        if (!env.matchesProfiles("prod")) {
            return; // development: no restriction
        }
        String source = env.getProperty("aerotrack.source", "synthetic").trim().toLowerCase(Locale.ROOT);
        if (source.equals("synthetic")) {
            return;
        }
        if (allowed(env)) {
            log.warn("PRIVATE LIVE MODE: showing " + source + " data behind the site password, for personal, "
                    + "non-commercial use only. Never turn the password off in this mode.");
            return;
        }
        env.getPropertySources().addFirst(new MapPropertySource("aerotrack-private-live-fallback",
                Map.of("aerotrack.source", "synthetic")));
        log.warn("aerotrack.source=" + source + " requested, but live data needs " + ENABLED
                + "=true and SITE_PASSWORD=on on a server: using simulated traffic instead.");
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE; // after the config files and profiles are loaded
    }
}
