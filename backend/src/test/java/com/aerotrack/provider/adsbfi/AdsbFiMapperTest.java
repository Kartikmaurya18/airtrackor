package com.aerotrack.provider.adsbfi;

import com.aerotrack.model.PositionReport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class AdsbFiMapperTest {

    private static final Instant RECEIVED = Instant.parse("2026-11-28T12:26:40Z");
    private final AdsbFiMapper mapper = new AdsbFiMapper();

    private Map<String, PositionReport> mapFixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/adsbfi/mumbai-sample.json")) {
            AdsbFiResponse response = JsonMapper.builder().build().readValue(in, AdsbFiResponse.class);
            List<PositionReport> reports = mapper.map(response, RECEIVED);
            return reports.stream().collect(Collectors.toMap(PositionReport::icao24, Function.identity()));
        }
    }

    @Test
    void mapsFieldsUnitsAndTimes() throws Exception {
        PositionReport r = mapFixture().get("801723");
        assertThat(r.callsign()).isEqualTo("IGO552P");
        assertThat(r.registration()).isEqualTo("VT-ITA");
        assertThat(r.typeCode()).isEqualTo("A20N");
        assertThat(r.lat()).isEqualTo(19.088373);
        assertThat(r.lon()).isEqualTo(72.851690);
        assertThat(r.altitudeBaroFt()).isEqualTo(500);
        assertThat(r.onGround()).isNull();
        assertThat(r.groundSpeedKt()).isEqualTo(157.2);
        assertThat(r.trackDeg()).isEqualTo(267.45);
        assertThat(r.verticalRateFpm()).isEqualTo(-704);
        assertThat(r.sourceType()).isEqualTo("adsb_icao");
        assertThat(r.source()).isEqualTo("adsb.fi");
        assertThat(r.synthetic()).isFalse();
        // anchored to local receive time: received minus seen_pos / seen
        assertThat(r.positionTime()).isEqualTo(RECEIVED.minusMillis(600));
        assertThat(r.fieldsTime()).isEqualTo(RECEIVED.minusMillis(500));
        assertThat(r.receivedTime()).isEqualTo(RECEIVED);
    }

    @Test
    void lowercasesHexAndFallsBackToGeomRate() throws Exception {
        PositionReport r = mapFixture().get("8003b1");
        assertThat(r).isNotNull();
        assertThat(r.verticalRateFpm()).isEqualTo(2656);
        assertThat(r.positionTime()).isEqualTo(RECEIVED.minusMillis(16_900));
    }

    @Test
    void groundAltitudeBecomesOnGroundWithNoAltitude() throws Exception {
        PositionReport r = mapFixture().get("800abc");
        assertThat(r.onGround()).isTrue();
        assertThat(r.altitudeBaroFt()).isNull();
        assertThat(r.registration()).isNull();
    }

    @Test
    void nonIcaoAddressIsKeptAndFlagged() throws Exception {
        PositionReport r = mapFixture().get("~2a0001");
        assertThat(r.nonIcao()).isTrue();
        assertThat(r.callsign()).isNull();
    }

    @Test
    void missingPositionAndBlankCallsignStayEmpty() throws Exception {
        PositionReport r = mapFixture().get("800def");
        assertThat(r.callsign()).isNull();
        assertThat(r.lat()).isNull();
        assertThat(r.positionTime()).isNull();
        assertThat(r.hasPosition()).isFalse();
        assertThat(r.altitudeBaroFt()).isEqualTo(36000);
    }

    @Test
    void entryWithoutHexIsDropped() throws Exception {
        assertThat(mapFixture()).hasSize(5);
    }

    @Test
    void providerTimeAcceptsSecondsAndMilliseconds() {
        Instant expected = Instant.ofEpochMilli(1795875998001L);
        assertThat(AdsbFiMapper.toInstant(1795875998.001, RECEIVED)).isEqualTo(expected);
        assertThat(AdsbFiMapper.toInstant(1795875998001.0, RECEIVED)).isEqualTo(expected);
        assertThat(AdsbFiMapper.toInstant(null, RECEIVED)).isEqualTo(RECEIVED);
    }

    @Test
    void reportsProviderClockSkew() {
        AdsbFiResponse response = new AdsbFiResponse(1795875998.001, List.of(), null);
        Instant received = Instant.ofEpochMilli(1795875994001L);
        assertThat(mapper.clockSkew(response, received)).isEqualTo(java.time.Duration.ofSeconds(4));
    }

    @Test
    void acceptsAcKey() throws Exception {
        String json = "{\"now\":1795875998001,\"ac\":[{\"hex\":\"801723\",\"lat\":19.0,\"lon\":72.8,\"seen_pos\":1.0}]}";
        AdsbFiResponse response = JsonMapper.builder().build().readValue(json, AdsbFiResponse.class);
        assertThat(mapper.map(response, RECEIVED)).hasSize(1);
    }
}
