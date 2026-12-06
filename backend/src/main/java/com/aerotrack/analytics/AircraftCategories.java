package com.aerotrack.analytics;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Groups an ICAO aircraft type code (A320, B738, AT76 ...) into a few plain groups. The group comes only from the
 * type code the feed reported: no type code means "Not reported", and a code this table does not know means "Other".
 * Nothing is guessed from callsign, speed or altitude.
 */
public final class AircraftCategories {

    public static final String NARROW = "Narrow-body jet";
    public static final String WIDE = "Wide-body jet";
    public static final String REGIONAL = "Regional jet";
    public static final String TURBOPROP = "Turboprop";
    public static final String BUSINESS = "Business jet";
    public static final String HELICOPTER = "Helicopter";
    public static final String LIGHT = "Light / piston";
    public static final String OTHER = "Other type";
    public static final String NOT_REPORTED = "Not reported";

    private static final Set<String> WIDE_BODY = Set.of(
            "A30B", "A306", "A310", "A332", "A333", "A338", "A339", "A342", "A343", "A345", "A346", "A359", "A35K",
            "A388", "A124", "A225", "B741", "B742", "B743", "B744", "B748", "B762", "B763", "B764", "B772", "B773",
            "B77L", "B77W", "B778", "B779", "B788", "B789", "B78X", "MD11", "DC10", "IL96");
    private static final Set<String> NARROW_BODY = Set.of(
            "A318", "A319", "A320", "A321", "A19N", "A20N", "A21N", "BCS1", "BCS3", "B731", "B732", "B733", "B734",
            "B735", "B736", "B737", "B738", "B739", "B37M", "B38M", "B39M", "B3XM", "B752", "B753", "B712", "B722",
            "MD81", "MD82", "MD83", "MD87", "MD88", "MD90", "SU95", "C919", "T154");
    private static final Set<String> REGIONAL_JET = Set.of(
            "E170", "E175", "E75L", "E75S", "E190", "E195", "E290", "E295", "E19L", "F100", "F70", "RJ85", "RJ1H");
    private static final Set<String> TURBOPROPS = Set.of(
            "AT43", "AT44", "AT45", "AT46", "AT72", "AT73", "AT75", "AT76", "DH8A", "DH8B", "DH8C", "DH8D", "SF34",
            "SB20", "E120", "JS31", "JS32", "JS41", "B190", "BE20", "BE9L", "BE99", "PC12", "C208", "C212", "D328",
            "F50", "F27", "AN24", "AN26", "AN32", "DHC6", "TBM7", "TBM8", "TBM9", "P180");
    private static final Set<String> HELICOPTERS = Set.of(
            "R22", "R44", "R66", "B06", "B06T", "B407", "B412", "B429", "B505", "EC20", "EC30", "EC35", "EC45", "EC55",
            "EC75", "AS32", "AS35", "AS50", "AS55", "AS65", "A109", "A119", "A139", "A169", "A189", "S76", "S92",
            "S61", "S64", "H60", "H47", "MI8", "MI17", "MI26", "KA32");
    private static final Pattern BUSINESS_JET = Pattern.compile(
            "GLF.|GL[5-7]T|GLEX|LJ\\d\\d|FA\\d[0-9X]|F2TH|F900|C25[A-C]|C510|C525|C55\\d|C56X|C650|C680|C68A|C700|C750"
                    + "|E50P|E55P|E545|E550|H25[A-C]|HDJT|CL30|CL35|CL60|BD70|PRM1|ASTR|G150|G280|GALX|SF50|EA50|BE40|PC24");
    private static final Pattern LIGHT_PISTON = Pattern.compile(
            "C1\\d\\d|C2[01]0|PA\\d\\d|SR2[02]|DA\\d\\d|BE3\\d|BE58|M20.|AA5.|P28.|RV\\d+");

    private AircraftCategories() {
    }

    public static String of(String typeCode) {
        if (typeCode == null || typeCode.isBlank()) {
            return NOT_REPORTED;
        }
        String t = typeCode.trim().toUpperCase();
        if (WIDE_BODY.contains(t)) return WIDE;
        if (NARROW_BODY.contains(t)) return NARROW;
        if (REGIONAL_JET.contains(t) || t.startsWith("CRJ")) return REGIONAL;
        if (TURBOPROPS.contains(t)) return TURBOPROP;
        if (HELICOPTERS.contains(t)) return HELICOPTER;
        if (BUSINESS_JET.matcher(t).matches()) return BUSINESS;
        if (LIGHT_PISTON.matcher(t).matches()) return LIGHT;
        return OTHER;
    }
}
