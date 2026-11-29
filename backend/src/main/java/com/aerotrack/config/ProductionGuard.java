package com.aerotrack.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a server ("prod" profile) on anything but simulated traffic, unless private live mode is on
 * and the whole site is behind the password ({@link PrivateLiveMode}). The free adsb.fi data is for personal,
 * non-commercial use only; showing it publicly needs a licence, an explicit code change and review.
 * Live data is never stored, in any mode.
 */
@Component
@Profile("prod")
public class ProductionGuard implements InitializingBean {

    private final AeroTrackProperties props;
    private final Environment env;

    public ProductionGuard(AeroTrackProperties props, Environment env) {
        this.props = props;
        this.env = env;
    }

    @Override
    public void afterPropertiesSet() {
        check(props, PrivateLiveMode.allowed(env));
    }

    static void check(AeroTrackProperties props, boolean privateLive) {
        if (props.source() != AeroTrackProperties.SourceType.SYNTHETIC && !privateLive) {
            throw new IllegalStateException("The prod profile only allows aerotrack.source=synthetic: "
                    + props.source() + " data is not licensed for public display.");
        }
        if (!props.history().storeSources().stream().allMatch("synthetic"::equals)) {
            throw new IllegalStateException("The prod profile only allows storing synthetic history.");
        }
    }
}
