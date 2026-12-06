package com.aerotrack.provider.merged;

import com.aerotrack.provider.AircraftProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** All three sources on: the merged provider is the one ingestion uses. No requests are made (ingestion off). */
@SpringBootTest(properties = {"aerotrack.source=adsbfi", "aerotrack.adsblol.enabled=true",
        "aerotrack.opensky.enabled=true", "aerotrack.ingest.enabled=false", "aerotrack.weather.enabled=false"})
class OpenSkyWiringTest {

    @Autowired
    AircraftProvider provider;

    @Test
    void ingestionGetsTheMergedProviderWithAllThreeSources() {
        assertThat(provider).isInstanceOf(MergedProvider.class);
        assertThat(provider.id()).isEqualTo("adsb.fi+adsb.lol+opensky");
        assertThat(provider.info().attribution()).contains("OpenSky Network");
    }
}
