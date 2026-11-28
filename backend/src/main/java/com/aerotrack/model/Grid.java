package com.aerotrack.model;

import java.util.function.IntConsumer;

/**
 * A fixed 1-degree latitude/longitude grid used as a spatial index: an area query only visits the cells it
 * overlaps instead of every aircraft. Cell ids are stable ints.
 */
public final class Grid {

    private static final int LON_CELLS = 360;

    private Grid() {
    }

    public static int cell(double lat, double lon) {
        int row = Math.min(179, Math.max(0, (int) Math.floor(lat + 90)));
        int col = Math.min(LON_CELLS - 1, Math.max(0, (int) Math.floor(lon + 180)));
        return row * LON_CELLS + col;
    }

    /** Calls the consumer for every cell the box overlaps. */
    public static void forEachCell(BoundingBox b, IntConsumer consumer) {
        int row0 = Math.max(0, (int) Math.floor(b.south() + 90));
        int row1 = Math.min(179, (int) Math.floor(b.north() + 90));
        int col0 = Math.max(0, (int) Math.floor(b.west() + 180));
        int col1 = Math.min(LON_CELLS - 1, (int) Math.floor(b.east() + 180));
        for (int r = row0; r <= row1; r++) {
            for (int c = col0; c <= col1; c++) {
                consumer.accept(r * LON_CELLS + c);
            }
        }
    }
}
