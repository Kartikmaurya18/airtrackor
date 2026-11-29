package com.aerotrack.airport;

import com.aerotrack.TestProps;
import com.aerotrack.model.BoundingBox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/** Same answers as the PostgreSQL repository (PersistenceIntegrationTest), from the same sample files. */
class InMemoryAirportDirectoryTest {

    InMemoryAirportDirectory dir;

    @BeforeEach
    void load() throws Exception {
        dir = new InMemoryAirportDirectory(TestProps.defaults(), new DefaultResourceLoader());
        dir.load();
    }

    @Test
    void keepsOnlyConfiguredCountriesAndTypes() {
        assertThat(dir.all().map(Airport::ident)).containsExactlyInAnyOrder("VABB", "VIDP", "VOBL", "VA1X");
    }

    @Test
    void searchPutsExactCodesFirstThenBiggestAirports() {
        assertThat(dir.search("bom", 10)).extracting(Airport::ident).containsExactly("VABB");
        assertThat(dir.search("mumbai", 10)).extracting(Airport::ident).containsExactly("VABB", "VA1X");
        assertThat(dir.search("VAJJ", 10)).extracting(Airport::ident).containsExactly("VA1X"); // ICAO from gps_code
        assertThat(dir.search("international", 2)).hasSize(2);
    }

    @Test
    void byCodeAndBox() {
        assertThat(dir.byCode("del")).map(Airport::ident).contains("VIDP");
        assertThat(dir.byCode("XXX")).isEmpty();
        BoundingBox mumbai = new BoundingBox(19.5, 18.5, 73.5, 72.5);
        assertThat(dir.inBox(mumbai, 10)).extracting(Airport::ident).containsExactly("VABB", "VA1X");
        assertThat(dir.inBox(mumbai, 1)).extracting(Airport::ident).containsExactly("VABB");
    }

    @Test
    void runwaysLongestFirstOnlyForLoadedAirports() {
        assertThat(dir.runways("VABB")).extracting(Runway::lengthFt).containsExactly(11511, 9419);
        assertThat(dir.runways("KJFK")).isEmpty();
    }
}
