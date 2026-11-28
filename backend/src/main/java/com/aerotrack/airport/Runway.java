package com.aerotrack.airport;

/**
 * One physical runway with its two ends (OurAirports, public domain). Headings are true; end positions are the
 * thresholds. Any value may be null when the source does not have it.
 */
public record Runway(
        long id,
        String airportIdent,
        Integer lengthFt,
        boolean closed,
        String leIdent,
        Double leLat,
        Double leLon,
        Double leHeadingDeg,
        String heIdent,
        Double heLat,
        Double heLon,
        Double heHeadingDeg) {

    /** True heading for an end, falling back to the end's number x 10 (magnetic, close enough to vote on). */
    public static Double headingOf(String ident, Double heading) {
        if (heading != null) {
            return heading;
        }
        if (ident == null) {
            return null;
        }
        String digits = ident.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? null : (Integer.parseInt(digits) % 36) * 10.0;
    }

    public boolean hasGeometry() {
        return leLat != null && leLon != null && heLat != null && heLon != null;
    }
}
