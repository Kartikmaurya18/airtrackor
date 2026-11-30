package com.aerotrack.api;

import com.aerotrack.TestProps;
import com.aerotrack.state.StateStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Ingestion disabled so the store holds only what the test puts in it. */
@SpringBootTest(properties = {"aerotrack.ingest.enabled=false",
        "aerotrack.flight-info.base-url=classpath:standing-data"})
@AutoConfigureMockMvc
class AircraftControllerTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    StateStore store;

    @BeforeEach
    void seed() {
        Instant now = Instant.now();
        store.apply(TestProps.report("801723", 19.0886, 72.8517, now));
        store.apply(TestProps.report("8003b1", 28.5562, 77.1000, now));
    }

    @Test
    void listsAircraftInsideBbox() throws Exception {
        mvc.perform(get("/api/v1/aircraft").param("bbox", "72,18,74,20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.aircraft[0].icao24").value("801723"))
                .andExpect(jsonPath("$.aircraft[0].freshness").value("LIVE"))
                .andExpect(jsonPath("$.source.synthetic").value(true));
    }

    @Test
    void searchesByCallsignOrHex() throws Exception {
        mvc.perform(get("/api/v1/aircraft").param("q", "8003"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.aircraft[0].icao24").value("8003b1"));
    }

    @Test
    void returnsDetailsWithTrail() throws Exception {
        mvc.perform(get("/api/v1/aircraft/801723"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aircraft.callsign").value("IGO552P"))
                .andExpect(jsonPath("$.trail.length()").value(1));
    }

    @Test
    void unknownAircraftIs404ProblemDetail() throws Exception {
        mvc.perform(get("/api/v1/aircraft/abcdef"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not found"));
    }

    @Test
    void invalidBboxIs400() throws Exception {
        mvc.perform(get("/api/v1/aircraft").param("bbox", "74,18,72,20"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").exists());
        mvc.perform(get("/api/v1/aircraft").param("bbox", "a,b,c"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/aircraft/not-hex"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void databaseFeaturesAnswer503WithoutTheDbProfile() throws Exception {
        mvc.perform(get("/api/v1/airports").param("q", "BOM"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Feature not enabled"));
        mvc.perform(get("/api/v1/aircraft/801723/history"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/history/range"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void nearbyReturnsClosestFirst() throws Exception {
        mvc.perform(get("/api/v1/aircraft/nearby").param("lat", "19.0896").param("lon", "72.8656").param("radius", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aircraft[0].aircraft.icao24").value("801723"))
                .andExpect(jsonPath("$.aircraft[0].distanceNm").isNumber());
    }

    @Test
    void flightInfoAndFlightNumberSearch() throws Exception {
        // Seeded aircraft use callsign IGO552P with a non-synthetic test source.
        mvc.perform(get("/api/v1/aircraft/801723/flight"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flight.airline.name").value("IndiGo Airlines"))
                .andExpect(jsonPath("$.flight.flightNumber").doesNotExist())
                .andExpect(jsonPath("$.flight.routeStatus").value("NOT_FOUND"));
        mvc.perform(get("/api/v1/aircraft").param("q", "6E 552P"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));
    }

    @Test
    void healthReportsFeedAndSource() throws Exception {
        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app").value("UP"))
                .andExpect(jsonPath("$.feed.source.id").value("synthetic"))
                .andExpect(jsonPath("$.feed.status").value("STARTING"));
    }
}
