package com.aerotrack.provider;

import com.aerotrack.model.PositionReport;

import java.time.Duration;
import java.util.List;

/**
 * One adapter per data source. Exactly one provider is active at a time (chosen by {@code aerotrack.source}).
 * Polling sources implement {@link #poll()}; a future streaming source (e.g. gRPC) can push into the same
 * ingestion path.
 */
public interface AircraftProvider {

    /** Short id shown in data and labels, e.g. "adsb.fi" or "synthetic". */
    String id();

    SourceInfo info();

    Duration pollInterval();

    /** Fetches the current picture and converts it to the internal model. */
    List<PositionReport> poll() throws ProviderException;
}
