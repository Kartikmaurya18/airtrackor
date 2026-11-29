package com.aerotrack.api;

import com.aerotrack.airport.InMemoryAirportDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Airports and airport status without a database (the Render free-plan setup). */
@SpringBootTest(properties = {"aerotrack.ingest.enabled=false", "aerotrack.weather.enabled=false",
        "aerotrack.airports.in-memory=true",
        "aerotrack.airports.csv-url=classpath:airports/sample.csv",
        "aerotrack.airports.runways-csv-url=classpath:airports/runways-sample.csv"})
@AutoConfigureMockMvc
class InMemoryAirportsApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    InMemoryAirportDirectory directory;

    @Test
    void searchAndStatusWorkWithoutTheDbProfile() throws Exception {
        directory.load(); // the startup load runs in the background; load now so the test does not race it
        mvc.perform(get("/api/v1/airports").param("q", "BOM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.airports[0].ident").value("VABB"));
        mvc.perform(get("/api/v1/airports").param("bbox", "72.5,18.5,73.5,19.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));
        mvc.perform(get("/api/v1/airports/BOM/status"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/aircraft/801723/history"))
                .andExpect(status().isServiceUnavailable()); // history still needs the database
    }
}
