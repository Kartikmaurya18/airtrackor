package com.aerotrack.analytics;

import com.aerotrack.model.AircraftState;
import com.aerotrack.provider.AircraftProvider;
import com.aerotrack.provider.SourceInfo;
import com.aerotrack.state.StateStore;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AnalyticsTest {

    private static AircraftState ac(String hex, String type, Integer alt, Boolean ground, double lat, double lon, boolean synthetic) {
        Instant t = Instant.parse("2026-12-06T00:00:00Z");
        return new AircraftState(hex, "X", null, type, lat, lon, alt, ground, 400.0, 90.0, 0, null, t, t, t,
                "test", "adsb_icao", synthetic, 1, List.of());
    }

    @Test
    void groupsTypeCodesAndNeverGuessesMissingOnes() {
        assertThat(AircraftCategories.of("A20N")).isEqualTo(AircraftCategories.NARROW);
        assertThat(AircraftCategories.of("b77w")).isEqualTo(AircraftCategories.WIDE);
        assertThat(AircraftCategories.of("E75L")).isEqualTo(AircraftCategories.REGIONAL);
        assertThat(AircraftCategories.of("CRJ9")).isEqualTo(AircraftCategories.REGIONAL);
        assertThat(AircraftCategories.of("AT76")).isEqualTo(AircraftCategories.TURBOPROP);
        assertThat(AircraftCategories.of("GLF6")).isEqualTo(AircraftCategories.BUSINESS);
        assertThat(AircraftCategories.of("C172")).isEqualTo(AircraftCategories.LIGHT);
        assertThat(AircraftCategories.of("EC35")).isEqualTo(AircraftCategories.HELICOPTER);
        assertThat(AircraftCategories.of("ZZZZ")).isEqualTo(AircraftCategories.OTHER);
        assertThat(AircraftCategories.of(null)).isEqualTo(AircraftCategories.NOT_REPORTED);
        assertThat(AircraftCategories.of("  ")).isEqualTo(AircraftCategories.NOT_REPORTED);
    }

    @Test
    void countryComesFromTheAddressBlockOnly() {
        assertThat(IcaoCountries.of("800abc", false)).isEqualTo("India");
        assertThat(IcaoCountries.of("A12345", false)).isEqualTo("United States");
        assertThat(IcaoCountries.of("896123", false)).isEqualTo("United Arab Emirates");
        assertThat(IcaoCountries.of("~123456", false)).isEqualTo(IcaoCountries.NON_ICAO);
        assertThat(IcaoCountries.of("f10001", true)).isEqualTo(IcaoCountries.SIMULATED);
        assertThat(IcaoCountries.of("f10001", false)).isEqualTo(IcaoCountries.OTHER); // unallocated block
    }

    @Test
    void countsEveryAircraftExactlyOncePerChart() {
        var provider = Mockito.mock(AircraftProvider.class);
        Mockito.when(provider.id()).thenReturn("test");
        Mockito.when(provider.info()).thenReturn(new SourceInfo("test", "Test", false, "", null, ""));
        var service = new AnalyticsService(Mockito.mock(StateStore.class), provider, Clock.systemUTC());

        List<AircraftState> all = List.of(
                ac("800001", "A20N", 35000, false, 19.2, 72.9, false),
                ac("800002", "A20N", 9999, false, 19.7, 72.1, false),
                ac("800003", "B77W", 40000, false, 28.5, 77.1, false),
                ac("a00001", null, null, false, 28.9, 77.9, false),
                ac("800004", "AT76", null, true, 19.05, 72.85, false));

        Map<String, Object> out = service.compute(all, Instant.parse("2026-12-06T00:00:00Z"));

        assertThat(out.get("total")).isEqualTo(5);
        assertThat(out.get("onGround")).isEqualTo(1);
        assertThat(out.get("airborne")).isEqualTo(4);
        assertThat(sum(out, "byType")).isEqualTo(5);
        assertThat(sum(out, "byAltitude")).isEqualTo(5);
        assertThat(sum(out, "byCountry")).isEqualTo(5);

        @SuppressWarnings("unchecked")
        var byAlt = (List<AnalyticsService.Count>) out.get("byAltitude");
        assertThat(byAlt).extracting(AnalyticsService.Count::label).containsExactly(AnalyticsService.ALTITUDE_BANDS);
        assertThat(byAlt.get(0).count()).isEqualTo(1);   // on the ground
        assertThat(byAlt.get(1).count()).isEqualTo(1);   // 9,999 ft is below 10,000
        assertThat(byAlt.get(4).count()).isEqualTo(1);   // 35,000 ft
        assertThat(byAlt.get(5).count()).isEqualTo(1);   // 40,000 ft and above
        assertThat(byAlt.get(6).count()).isEqualTo(1);   // altitude not reported, not counted as 0

        @SuppressWarnings("unchecked")
        var byType = (List<AnalyticsService.Count>) out.get("byType");
        assertThat(byType.get(byType.size() - 1).label()).isEqualTo(AircraftCategories.NOT_REPORTED);

        @SuppressWarnings("unchecked")
        var cells = (List<Map<String, Integer>>) out.get("cells");
        assertThat(cells.stream().mapToInt(c -> c.get("count")).sum()).isEqualTo(5);
    }

    @SuppressWarnings("unchecked")
    private static int sum(Map<String, Object> out, String key) {
        return ((List<AnalyticsService.Count>) out.get(key)).stream().mapToInt(AnalyticsService.Count::count).sum();
    }
}
