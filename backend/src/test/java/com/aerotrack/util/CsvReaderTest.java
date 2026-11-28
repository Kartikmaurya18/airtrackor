package com.aerotrack.util;

import com.aerotrack.airport.Airport;
import com.aerotrack.airport.AirportImporter;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvReaderTest {

    private static CsvReader csv(String s) {
        return new CsvReader(new StringReader(s));
    }

    @Test
    void readsQuotedAndUnquotedFields() throws IOException {
        CsvReader r = csv("a,\"b, with comma\",\"say \"\"hi\"\"\",,last\r\n1,2\n");
        assertThat(r.next()).containsExactly("a", "b, with comma", "say \"hi\"", "", "last");
        assertThat(r.next()).containsExactly("1", "2");
        assertThat(r.next()).isNull();
    }

    @Test
    void quotedFieldMayContainLineBreaks() throws IOException {
        CsvReader r = csv("\"line1\nline2\",x");
        assertThat(r.next()).containsExactly("line1\nline2", "x");
        assertThat(r.next()).isNull();
    }

    @Test
    void skipsByteOrderMark() throws IOException {
        assertThat(csv((char) 0xFEFF + "Callsign,Code\nIGO1,IGO").next()).containsExactly("Callsign", "Code");
    }

    @Test
    void unterminatedQuoteIsAnError() {
        assertThatThrownBy(() -> csv("\"open,x").next()).isInstanceOf(IOException.class);
    }

    @Test
    void parsesAnOurAirportsRowAndFallsBackToGpsCode() {
        Map<String, Integer> col = Map.of("id", 0, "ident", 1, "type", 2, "name", 3, "latitude_deg", 4,
                "longitude_deg", 5, "elevation_ft", 6, "iso_country", 7, "scheduled_service", 8, "gps_code", 9);
        Airport a = AirportImporter.parse(
                List.of("42", "VA1X", "small_airport", "Juhu", "19.0981", "72.8342", "", "IN", "no", "VAJJ"), col);
        assertThat(a).isNotNull();
        assertThat(a.icaoCode()).isEqualTo("VAJJ");
        assertThat(a.elevationFt()).isNull();
        assertThat(a.iataCode()).isNull();
        assertThat(a.displayCode()).isEqualTo("VAJJ");
        assertThat(AirportImporter.parse(List.of("x"), col)).isNull(); // malformed rows are skipped
    }
}
