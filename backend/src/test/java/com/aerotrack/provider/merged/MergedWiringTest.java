package com.aerotrack.provider.merged;

import com.aerotrack.provider.AircraftProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** With both settings on, the merged provider is the one ingestion uses. No requests are made (ingestion off). */
@SpringBootTest(properties = {
        "aerotrack.source=adsbfi",
        "aerotrack.adsblol.enabled=true",
        "aerotrack.ingest.enabled=false",
        "aerotrack.weather.enabled=false",
})
class MergedWiringTest {

    @Autowired
    AircraftProvider provider;

    @Test
    void ingestionGetsTheMergedProvider() {
        assertThat(provider).isInstanceOf(MergedProvider.class);
        assertThat(provider.info().synthetic()).isFalse();
        assertThat(provider.info().usageNote()).contains("Not for public display");
    }
}
