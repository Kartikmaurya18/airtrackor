package com.aerotrack.provider.merged;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * OpenSky's /states/all answer. Each state is a positional array (see {@link OpenSkyMapper}), so the entries are kept
 * as plain lists.
 *
 * @param time OpenSky's own clock, whole seconds
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenSkyResponse(Long time, List<List<Object>> states) {
}
