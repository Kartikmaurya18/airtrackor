package com.aerotrack.analytics;

import java.util.Optional;

/**
 * The country an aircraft is REGISTERED in, read from the block its 24-bit ICAO address falls in (ICAO Annex 10).
 * That is not where it flies or where the airline is based. Only the larger blocks are listed; an address outside
 * them is "Other registration". Simulated aircraft use the unallocated F1xxxx range on purpose, so they never get a
 * country. Verify the table against Annex 10 Volume III before relying on it for anything but a chart.
 */
public final class IcaoCountries {

    public static final String SIMULATED = "Simulated (no country)";
    public static final String NON_ICAO = "Non-ICAO address";
    public static final String OTHER = "Other registration";

    private record Block(int from, int to, String country) {
    }

    private static final Block[] BLOCKS = {
            new Block(0x008000, 0x00FFFF, "South Africa"),
            new Block(0x010000, 0x017FFF, "Egypt"),
            new Block(0x06A000, 0x06A3FF, "Qatar"),
            new Block(0x0D0000, 0x0D7FFF, "Mexico"),
            new Block(0x100000, 0x1FFFFF, "Russia"),
            new Block(0x300000, 0x33FFFF, "Italy"),
            new Block(0x340000, 0x37FFFF, "Spain"),
            new Block(0x380000, 0x3BFFFF, "France"),
            new Block(0x3C0000, 0x3FFFFF, "Germany"),
            new Block(0x400000, 0x43FFFF, "United Kingdom"),
            new Block(0x440000, 0x447FFF, "Austria"),
            new Block(0x448000, 0x44FFFF, "Belgium"),
            new Block(0x480000, 0x487FFF, "Netherlands"),
            new Block(0x4B0000, 0x4B7FFF, "Switzerland"),
            new Block(0x4B8000, 0x4BFFFF, "Turkey"),
            new Block(0x710000, 0x717FFF, "Saudi Arabia"),
            new Block(0x718000, 0x71FFFF, "South Korea"),
            new Block(0x750000, 0x757FFF, "Malaysia"),
            new Block(0x760000, 0x767FFF, "Pakistan"),
            new Block(0x768000, 0x76FFFF, "Singapore"),
            new Block(0x770000, 0x777FFF, "Sri Lanka"),
            new Block(0x780000, 0x7BFFFF, "China"),
            new Block(0x7C0000, 0x7FFFFF, "Australia"),
            new Block(0x800000, 0x83FFFF, "India"),
            new Block(0x840000, 0x87FFFF, "Japan"),
            new Block(0x880000, 0x887FFF, "Thailand"),
            new Block(0x894000, 0x894FFF, "Bahrain"),
            new Block(0x896000, 0x896FFF, "United Arab Emirates"),
            new Block(0x8A0000, 0x8A7FFF, "Indonesia"),
            new Block(0xA00000, 0xAFFFFF, "United States"),
            new Block(0xC00000, 0xC3FFFF, "Canada"),
            new Block(0xE40000, 0xE7FFFF, "Brazil"),
    };

    private IcaoCountries() {
    }

    public static String of(String icao24, boolean synthetic) {
        if (synthetic) {
            return SIMULATED;
        }
        if (icao24 == null || icao24.startsWith("~")) {
            return NON_ICAO;
        }
        return lookup(icao24).orElse(OTHER);
    }

    static Optional<String> lookup(String icao24) {
        int addr;
        try {
            addr = Integer.parseInt(icao24, 16);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        for (Block b : BLOCKS) {
            if (addr >= b.from && addr <= b.to) {
                return Optional.of(b.country);
            }
        }
        return Optional.empty();
    }
}
