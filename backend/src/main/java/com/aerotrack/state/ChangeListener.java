package com.aerotrack.state;

/**
 * Receives the coalesced changes once per batch interval. Implementations must be quick and must not throw;
 * slow work (database writes, network sends) belongs on their own threads.
 */
public interface ChangeListener {

    void onChanges(ChangeSet changes);
}
