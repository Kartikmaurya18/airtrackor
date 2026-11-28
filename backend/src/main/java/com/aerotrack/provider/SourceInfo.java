package com.aerotrack.provider;

/**
 * What the UI must show about the active source: label, whether it is simulated, and the credit the
 * provider's terms require.
 */
public record SourceInfo(
        String id,
        String label,
        boolean synthetic,
        String attribution,
        String attributionUrl,
        String usageNote) {
}
