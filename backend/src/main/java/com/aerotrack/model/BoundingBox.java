package com.aerotrack.model;

/**
 * Map area in degrees. Crossing the antimeridian is not supported (not needed for India); west must be &lt;= east.
 */
public record BoundingBox(double north, double south, double east, double west) {

    public BoundingBox {
        if (!Double.isFinite(north) || !Double.isFinite(south) || !Double.isFinite(east) || !Double.isFinite(west)) {
            throw new IllegalArgumentException("bbox values must be finite numbers");
        }
        if (south < -90 || north > 90 || south > north) {
            throw new IllegalArgumentException("bbox latitude must satisfy -90 <= south <= north <= 90");
        }
        if (west < -180 || east > 180 || west > east) {
            throw new IllegalArgumentException("bbox longitude must satisfy -180 <= west <= east <= 180");
        }
    }

    /** Parses "west,south,east,north" (the common GeoJSON / OGC order). */
    public static BoundingBox parse(String csv) {
        String[] parts = csv.split(",");
        if (parts.length != 4) {
            throw new IllegalArgumentException("bbox must be west,south,east,north");
        }
        try {
            double west = Double.parseDouble(parts[0].trim());
            double south = Double.parseDouble(parts[1].trim());
            double east = Double.parseDouble(parts[2].trim());
            double north = Double.parseDouble(parts[3].trim());
            return new BoundingBox(north, south, east, west);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bbox values must be numbers");
        }
    }

    public boolean contains(double lat, double lon) {
        return lat >= south && lat <= north && lon >= west && lon <= east;
    }

    public double latSpan() {
        return north - south;
    }

    public double lonSpan() {
        return east - west;
    }
}
