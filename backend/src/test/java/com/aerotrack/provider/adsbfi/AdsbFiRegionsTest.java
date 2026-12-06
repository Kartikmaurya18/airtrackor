package com.aerotrack.provider.adsbfi;

import com.aerotrack.provider.adsbfi.AdsbFiRegions.Region;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdsbFiRegionsTest {

    private static final Region DEFAULT = new Region("default", 19.0896, 72.8656, 100);

    @Test
    void emptyMeansTheSingleConfiguredCircle() {
        assertThat(AdsbFiRegions.parse("", DEFAULT)).containsExactly(DEFAULT);
        assertThat(AdsbFiRegions.parse(null, DEFAULT)).containsExactly(DEFAULT);
        assertThat(AdsbFiRegions.parse("  ", DEFAULT)).containsExactly(DEFAULT);
    }

    @Test
    void indiaMetrosCoversTheFiveCities() {
        List<Region> r = AdsbFiRegions.parse("India-Metros", DEFAULT);
        assertThat(r).extracting(Region::name).containsExactly("Delhi", "Mumbai", "Bengaluru", "Chennai", "Kolkata");
        assertThat(r).allMatch(x -> x.distNm() == 250);
    }

    @Test
    void parsesAnExplicitList() {
        List<Region> r = AdsbFiRegions.parse("Pune:18.58:73.92:120; Goa:15.38:73.83:80;", DEFAULT);
        assertThat(r).containsExactly(new Region("Pune", 18.58, 73.92, 120), new Region("Goa", 15.38, 73.83, 80));
    }

    @Test
    void refusesWhatAdsbFiOrTheRateLimitWouldRefuse() {
        assertThatThrownBy(() -> AdsbFiRegions.parse("X:19:72:300", DEFAULT)).hasMessageContaining("1..250");
        assertThatThrownBy(() -> AdsbFiRegions.parse("X:99:72:100", DEFAULT)).hasMessageContaining("latitude");
        assertThatThrownBy(() -> AdsbFiRegions.parse("X:19:72", DEFAULT)).hasMessageContaining("Name:lat:lon:distNm");
        assertThatThrownBy(() -> AdsbFiRegions.parse("X:a:b:100", DEFAULT)).hasMessageContaining("numbers");
        String nine = String.join(";", java.util.Collections.nCopies(9, "X:19:72:100"));
        assertThatThrownBy(() -> AdsbFiRegions.parse(nine, DEFAULT)).hasMessageContaining("At most");
    }
}
