package com.aerotrack.model;

/** Small spherical-earth helpers; accurate enough for plausibility checks and simulation. */
public final class Geo {

    public static final double EARTH_RADIUS_NM = 3440.065;

    private Geo() {
    }

    public static double distanceNm(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = p2 - p1;
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_NM * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Initial bearing from point 1 to point 2, degrees in [0, 360). */
    public static double bearingDeg(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return normalizeDeg(Math.toDegrees(Math.atan2(y, x)));
    }

    /** Destination after travelling distanceNm on an initial bearing; returns {lat, lon}. */
    public static double[] destination(double lat, double lon, double bearingDeg, double distanceNm) {
        double d = distanceNm / EARTH_RADIUS_NM;
        double b = Math.toRadians(bearingDeg);
        double p1 = Math.toRadians(lat);
        double l1 = Math.toRadians(lon);
        double p2 = Math.asin(Math.sin(p1) * Math.cos(d) + Math.cos(p1) * Math.sin(d) * Math.cos(b));
        double l2 = l1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(p1), Math.cos(d) - Math.sin(p1) * Math.sin(p2));
        return new double[]{Math.toDegrees(p2), ((Math.toDegrees(l2) + 540) % 360) - 180};
    }

    public static double normalizeDeg(double deg) {
        double r = deg % 360;
        return r < 0 ? r + 360 : r;
    }
}
