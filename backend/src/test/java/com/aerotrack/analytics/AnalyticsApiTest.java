package com.aerotrack.analytics;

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
class AnalyticsApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    StateStore store;

    @Test
    void overviewCountsWhatTheServerHolds() throws Exception {
        store.apply(TestProps.report("801777", 19.0886, 72.8517, Instant.now()));
        mvc.perform(get("/api/v1/analytics/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.byType").isArray())
                .andExpect(jsonPath("$.byAltitude.length()").value(7))
                .andExpect(jsonPath("$.byCountry").isArray())
                .andExpect(jsonPath("$.cells").isArray())
                .andExpect(jsonPath("$.source.id").exists());
    }
}
