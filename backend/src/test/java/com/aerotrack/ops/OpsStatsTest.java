package com.aerotrack.ops;

import com.aerotrack.TestProps;
import com.aerotrack.state.StateStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"aerotrack.ingest.enabled=false",
        "aerotrack.flight-info.base-url=classpath:standing-data"})
@AutoConfigureMockMvc
class OpsStatsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    StateStore store;
    @Autowired
    OpsStats stats;

    @Test
    void reportsCurrentNumbersAndFailures() throws Exception {
        store.apply(TestProps.report("801723", 19.0886, 72.8517, Instant.now()));
        mvc.perform(get("/api/v1/aircraft/801723")).andExpect(status().isOk());

        mvc.perform(get("/api/v1/ops/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.aircraft").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.current.wsConnections").value(0))
                .andExpect(jsonPath("$.current.dataAgeSec").isNumber())
                .andExpect(jsonPath("$.failures.pollFailures").value(0))
                .andExpect(jsonPath("$.failures.apiServerErrors").value(0))
                .andExpect(jsonPath("$.totals.apiRequests").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.source.synthetic").value(true));
    }

    @Test
    void ratesComeFromCounterChangesOverTime() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var counter = io.micrometer.core.instrument.Counter.builder("aerotrack.ingest.reports")
                .tag("outcome", "updated").register(registry);
        var feed = org.mockito.Mockito.mock(com.aerotrack.ingest.FeedHealth.class);
        org.mockito.Mockito.when(feed.snapshot()).thenReturn(new com.aerotrack.ingest.FeedHealth.Snapshot(
                com.aerotrack.ingest.FeedHealth.Status.OK, null, Instant.EPOCH, null, null, 0, null, 0, 0, null));
        var clock = new MutableClock(Instant.parse("2026-12-06T00:00:00Z"));
        var fresh = new OpsStats(registry, feed, clock);

        fresh.sample();                    // first reading: nothing to compare with yet
        counter.increment(50);
        clock.advance(java.time.Duration.ofSeconds(5));
        fresh.sample();                    // 50 reports in 5 s

        var samples = fresh.samplesForTest();
        org.assertj.core.api.Assertions.assertThat(samples.get(0).reportsPerSec()).isNull();
        org.assertj.core.api.Assertions.assertThat(samples.get(1).reportsPerSec()).isEqualTo(10.0);
    }

    @Test
    void keepsOnlyTheLastTenMinutes() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var feed = org.mockito.Mockito.mock(com.aerotrack.ingest.FeedHealth.class);
        org.mockito.Mockito.when(feed.snapshot()).thenReturn(new com.aerotrack.ingest.FeedHealth.Snapshot(
                com.aerotrack.ingest.FeedHealth.Status.OK, null, Instant.EPOCH, null, null, 0, null, 0, 0, null));
        var clock = new MutableClock(Instant.parse("2026-12-06T00:00:00Z"));
        var fresh = new OpsStats(registry, feed, clock);
        for (int i = 0; i < OpsStats.KEEP + 30; i++) {
            fresh.sample();
            clock.advance(java.time.Duration.ofSeconds(5));
        }
        org.assertj.core.api.Assertions.assertThat(fresh.samplesForTest()).hasSize(OpsStats.KEEP);
    }

    private static final class MutableClock extends java.time.Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(java.time.Duration d) {
            now = now.plus(d);
        }

        @Override
        public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override
        public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void monitoringRequestsDoNotCountAsApiTraffic() throws Exception {
        mvc.perform(get("/api/v1/ops/stats")).andExpect(status().isOk());
        long before = ((Number) com.jayway.jsonpath.JsonPath.read(
                mvc.perform(get("/api/v1/ops/stats")).andReturn().getResponse().getContentAsString(),
                "$.totals.apiRequests")).longValue();
        mvc.perform(get("/api/v1/ops/stats")).andExpect(status().isOk());
        long after = ((Number) com.jayway.jsonpath.JsonPath.read(
                mvc.perform(get("/api/v1/ops/stats")).andReturn().getResponse().getContentAsString(),
                "$.totals.apiRequests")).longValue();
        org.assertj.core.api.Assertions.assertThat(after).isEqualTo(before);
    }
}
