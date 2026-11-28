package com.aerotrack.airport;

/** An airport from OurAirports (public domain). Codes may be null (many small airfields have no IATA code). */
public record Airport(
        long id,
        String ident,
        String type,
        String name,
        String icaoCode,
        String iataCode,
        String municipality,
        String isoCountry,
        String isoRegion,
        Integer elevationFt,
        boolean scheduledService,
        double lat,
        double lon) {

    /** The code people use: IATA if any, otherwise ICAO, otherwise the OurAirports ident. */
    public String displayCode() {
        if (iataCode != null) {
            return iataCode;
        }
        return icaoCode != null ? icaoCode : ident;
    }
}
