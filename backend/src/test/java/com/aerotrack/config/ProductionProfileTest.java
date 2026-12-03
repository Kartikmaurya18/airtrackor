package com.aerotrack.config;

import com.aerotrack.TestProps;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The prod profile (without the database): rate limits on, metrics hidden, simulated traffic only. */
@ActiveProfiles("prod")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
        "AEROTRACK_PUBLIC_ORIGINS=https://aerotrack.example.test",
        "AEROTRACK_RATE_LIMIT_BURST=3",
        "management.prometheus.metrics.export.enabled=true",   // tests switch exporters off by default
        "aerotrack.ingest.enabled=false",
})
class ProductionProfileTest {

    @Autowired
    MockMvc mvc;

    @Test
    void apiIsRateLimitedPerAddress() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/v1/health").with(r -> { r.setRemoteAddr("203.0.113.7"); return r; }))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/v1/health").with(r -> { r.setRemoteAddr("203.0.113.7"); return r; }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.title").value("Too many requests"));
        // Another address is unaffected.
        mvc.perform(get("/api/v1/health").with(r -> { r.setRemoteAddr("203.0.113.8"); return r; }))
                .andExpect(status().isOk());
    }

    @Test
    void onlyHealthAndPrometheusAreExposedFromActuator() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        // For the monitoring stack inside the server's network; the web server does not route /actuator.
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aerotrack_feed_delayed")));
        for (String hidden : new String[]{"metrics", "env", "info", "heapdump", "loggers", "beans"}) {
            mvc.perform(get("/actuator/" + hidden)).andExpect(status().isNotFound());
        }
    }

    @Test
    void guardRejectsLiveDataAndStoringIt() {
        AeroTrackProperties base = TestProps.defaults();
        AeroTrackProperties live = new AeroTrackProperties(AeroTrackProperties.SourceType.ADSBFI, base.freshness(),
                base.state(), base.synthetic(), base.adsbfi(), base.realtime(), base.history(), base.airports(),
                base.flightInfo(), base.weather(), base.rateLimit());
        assertThatThrownBy(() -> ProductionGuard.check(live, false)).hasMessageContaining("not licensed for public display");
        ProductionGuard.check(live, true); // private live mode: allowed

        AeroTrackProperties.History h = base.history();
        AeroTrackProperties storing = new AeroTrackProperties(base.source(), base.freshness(), base.state(),
                base.synthetic(), base.adsbfi(), base.realtime(),
                new AeroTrackProperties.History(h.enabled(), h.sampleInterval(), h.significantTrackChangeDeg(),
                        h.significantAltitudeChangeFt(), Duration.ofDays(7), List.of("synthetic", "adsb.fi"),
                        h.queueCapacity(), h.batchSize(), h.flushInterval(), h.maxWindow()),
                base.airports(), base.flightInfo(), base.weather(), base.rateLimit());
        assertThatThrownBy(() -> ProductionGuard.check(storing, true)).hasMessageContaining("synthetic history");
        assertThatThrownBy(() -> ProductionGuard.checkAuth(new com.aerotrack.account.AuthProperties(null, null, true)))
                .hasMessageContaining("dev-login");
    }

    @Test
    void guardRequiresSafeMailSettingsWhenAnSmtpServerIsConfigured() {
        String secret = "0123456789abcdef0123456789abcdef";
        // No SMTP server: e-mail alerts are simply off, nothing to check.
        ProductionGuard.checkMail(null, new com.aerotrack.mail.MailProperties("", "", "", 20));
        ProductionGuard.checkMail("", new com.aerotrack.mail.MailProperties("", "", "", 20));
        // Complete and safe.
        ProductionGuard.checkMail("smtp.example.com",
                new com.aerotrack.mail.MailProperties("a@example.com", "https://site.example.com/", secret, 20));
        // Missing pieces, plain http and a short secret are refused.
        assertThatThrownBy(() -> ProductionGuard.checkMail("smtp.example.com",
                new com.aerotrack.mail.MailProperties("a@example.com", "", secret, 20)))
                .hasMessageContaining("must be set too");
        assertThatThrownBy(() -> ProductionGuard.checkMail("smtp.example.com",
                new com.aerotrack.mail.MailProperties("a@example.com", "http://site.example.com", secret, 20)))
                .hasMessageContaining("https://");
        assertThatThrownBy(() -> ProductionGuard.checkMail("smtp.example.com",
                new com.aerotrack.mail.MailProperties("a@example.com", "https://site.example.com", "short", 20)))
                .hasMessageContaining("32 characters");
    }
}
