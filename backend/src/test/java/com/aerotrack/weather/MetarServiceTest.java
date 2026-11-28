package com.aerotrack.weather;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetarServiceTest {

    private static Map<String, Object> record(String raw, Object wdir, Object wspd, Object visib, Object clouds) {
        Map<String, Object> m = new HashMap<>();
        m.put("icaoId", raw.split(" ")[1]);
        m.put("obsTime", 1795896000);
        m.put("rawOb", raw);
        m.put("wdir", wdir);
        m.put("wspd", wspd);
        m.put("visib", visib);
        m.put("temp", 28);
        m.put("dewp", 16);
        m.put("altim", 1015);
        m.put("fltCat", "IFR");
        m.put("clouds", clouds);
        return m;
    }

    @Test
    void decodesTheMumbaiSmokeReport() {
        // Real report captured on 29 Nov 2026.
        Metar m = MetarService.decode(record("METAR VABB 282000Z 22004KT 2500 FU NSC 28/16 Q1015 NOSIG",
                220, 4, 1.55, List.of()));
        assertThat(m.visibilityM()).isEqualTo(2500);
        assertThat(m.weather()).containsExactly("smoke");
        assertThat(m.windDirDeg()).isEqualTo(220);
        assertThat(m.ceilingFt()).isNull();
        assertThat(m.lowVisibility()).isFalse();
        assertThat(m.summary()).isEqualTo("Wind 220° 4 kt · Visibility 2,500 m (smoke) · No low cloud ceiling · 28 °C");
    }

    @Test
    void fogWithLowCeilingIsLowVisibility() {
        Metar m = MetarService.decode(record("METAR VIDP 290030Z VRB02KT 0350 R28/0600 FG VV002 12/12 Q1021 BECMG 0800 BR",
                "VRB", 2, 0.22, List.of(Map.of("cover", "VV", "base", 200))));
        assertThat(m.windVariable()).isTrue();
        assertThat(m.visibilityM()).isEqualTo(350);
        assertThat(m.weather()).containsExactly("fog"); // the BECMG trend is not current weather
        assertThat(m.ceilingFt()).isEqualTo(200);
        assertThat(m.lowVisibility()).isTrue();
    }

    @Test
    void cavokAndCalm() {
        Metar m = MetarService.decode(record("METAR VOBL 290600Z 00000KT CAVOK 24/12 Q1018 NOSIG", 0, 0, "10+", List.of()));
        assertThat(m.visibilityM()).isEqualTo(10_000);
        assertThat(m.summary()).startsWith("Calm · Visibility 10 km+");
    }

    @Test
    void fallsBackToStatuteMilesWhenNoMetreGroup() {
        Metar m = MetarService.decode(record("METAR KJFK 290551Z 31012G20KT 10SM -RA BKN030 OVC050 10/05 A3002",
                310, 12, 10, List.of(Map.of("cover", "BKN", "base", 3000), Map.of("cover", "OVC", "base", 5000))));
        assertThat(m.visibilityM()).isEqualTo(10_000);
        assertThat(m.weather()).containsExactly("light rain");
        assertThat(m.ceilingFt()).isEqualTo(3000);
    }
}
