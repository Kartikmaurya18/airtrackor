package com.aerotrack.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a public ("prod" profile) server on anything but simulated traffic. The free adsb.fi data is
 * for personal, non-commercial use only; a licensed source needs an explicit code change and review, not a
 * configuration slip.
 */
@Component
@Profile("prod")
public class ProductionGuard implements InitializingBean {

    private final AeroTrackProperties props;

    public ProductionGuard(AeroTrackProperties props) {
        this.props = props;
    }

    @Override
    public void afterPropertiesSet() {
        check(props);
    }

    static void check(AeroTrackProperties props) {
        if (props.source() != AeroTrackProperties.SourceType.SYNTHETIC) {
            throw new IllegalStateException("The prod profile only allows aerotrack.source=synthetic: "
                    + props.source() + " data is not licensed for public display.");
        }
        if (!props.history().storeSources().stream().allMatch("synthetic"::equals)) {
            throw new IllegalStateException("The prod profile only allows storing synthetic history.");
        }
    }
}
