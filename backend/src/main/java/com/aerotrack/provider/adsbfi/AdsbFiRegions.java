package com.aerotrack.provider.adsbfi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The circles adsb.fi is asked about. One circle reaches at most 250 nm, so covering several cities means several
 * circles, asked one after another (the public limit is 1 request per second).
 *
 * <p>Configured with {@code aerotrack.adsbfi.regions} (env {@code AEROTRACK_ADSBFI_REGIONS}): empty (one circle from
 * lat/lon/dist-nm), {@code india-metros}, or a list {@code Name:lat:lon:distNm;Name:lat:lon:distNm}.
 */
public final class AdsbFiRegions {

    public static final int MAX_REGIONS = 8; // each one is a request per cycle, and every cycle must stay near the poll interval

    public record Region(String name, double lat, double lon, int distNm) {
        public Region {
            if (!(lat >= -90 && lat <= 90) || !(lon >= -180 && lon <= 180)) {
                throw new IllegalArgumentException("Region " + name + ": latitude must be -90..90 and longitude -180..180");
            }
            if (distNm < 1 || distNm > 250) {
                throw new IllegalArgumentException("Region " + name + ": distance must be 1..250 nm (adsb.fi's limit)");
            }
        }
    }

    /** The five big Indian airports' areas: Delhi, Mumbai, Bengaluru, Chennai, Kolkata. */
    static final List<Region> INDIA_METROS = List.of(
            new Region("Delhi", 28.5665, 77.1031, 250),
            new Region("Mumbai", 19.0896, 72.8656, 250),
            new Region("Bengaluru", 13.1986, 77.7066, 250),
            new Region("Chennai", 12.9941, 80.1709, 250),
            new Region("Kolkata", 22.6547, 88.4467, 250));

    private AdsbFiRegions() {
    }

    /** @param fallback the single circle used when {@code spec} is empty */
    public static List<Region> parse(String spec, Region fallback) {
        if (spec == null || spec.isBlank()) {
            return List.of(fallback);
        }
        String s = spec.trim();
        if (s.toLowerCase(Locale.ROOT).equals("india-metros")) {
            return INDIA_METROS;
        }
        List<Region> out = new ArrayList<>();
        for (String part : s.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            String[] f = part.trim().split(":");
            if (f.length != 4) {
                throw new IllegalArgumentException("Region '" + part.trim() + "' must be Name:lat:lon:distNm");
            }
            try {
                out.add(new Region(f[0].trim(), Double.parseDouble(f[1]), Double.parseDouble(f[2]), Integer.parseInt(f[3].trim())));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Region '" + part.trim() + "': lat, lon and distNm must be numbers");
            }
        }
        if (out.isEmpty()) {
            return List.of(fallback);
        }
        if (out.size() > MAX_REGIONS) {
            throw new IllegalArgumentException("At most " + MAX_REGIONS + " regions (one request each per cycle)");
        }
        return List.copyOf(out);
    }
}
