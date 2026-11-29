package com.aerotrack.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class PrivateLiveModeTest {

    private static String sourceAfter(MockEnvironment env) {
        new PrivateLiveMode(new DeferredLogs()).postProcessEnvironment(env, new SpringApplication());
        return env.getProperty("aerotrack.source");
    }

    private static MockEnvironment prodLive() {
        MockEnvironment env = new MockEnvironment().withProperty("aerotrack.source", "adsbfi");
        env.setActiveProfiles("prod");
        return env;
    }

    @Test
    void liveDataNeedsBothTheSwitchAndThePassword() {
        assertThat(sourceAfter(prodLive()
                .withProperty("aerotrack.private-live", "true").withProperty("SITE_PASSWORD", "on")))
                .isEqualTo("adsbfi");
        assertThat(sourceAfter(prodLive()
                .withProperty("aerotrack.private-live", "true").withProperty("SITE_PASSWORD", "off")))
                .isEqualTo("synthetic");
        assertThat(sourceAfter(prodLive().withProperty("aerotrack.private-live", "true"))) // password unset
                .isEqualTo("synthetic");
        assertThat(sourceAfter(prodLive().withProperty("SITE_PASSWORD", "on"))) // switch unset
                .isEqualTo("synthetic");
    }

    @Test
    void developmentIsUnrestricted() {
        MockEnvironment env = new MockEnvironment().withProperty("aerotrack.source", "adsbfi");
        assertThat(sourceAfter(env)).isEqualTo("adsbfi");
    }
}
