# WebSocket protocol, version 2

Endpoint: `ws(s)://<host>/ws/aircraft`. JSON text messages. Every server message has `"v": 2`, a `"type"` and
`"t"` (server time, epoch milliseconds). A missing value is `null`, never zero. Browsers negotiate
permessage-deflate compression automatically.

Version 2 (29 Nov 2026) replaced v1's aircraft objects with compact arrays (about 89 instead of 380 bytes per
aircraft) and added level of detail by zoom. See decision D-016 and `docs/performance.md`.

## Flow

1. The browser connects. The server checks the Origin header and the connection limit, then sends **HELLO**
   with the field list, the source table, freshness thresholds and limits.
2. The browser sends **SUBSCRIBE** with its viewport and zoom. The server replies with a **SNAPSHOT**.
3. The server sends **UPDATE**s with changed aircraft (`upserts`) and aircraft to take off the map (`removes`).
   Only the newest state of each aircraft is sent. A client zoomed in (zoom 7 or more) gets an update every
   batch (about 1 s); zoomed out, at most every 3 s (zoom 5 to 7) or 10 s (below 5). Tiers come from
   `aerotrack.realtime.lod` and are listed in HELLO.
4. On pan or zoom, the browser waits briefly and sends a new **SUBSCRIBE** with a new `subId`. It ignores any
   SNAPSHOT or UPDATE for an old `subId`, and any UPDATE whose `seq` is not greater than the last one applied.
5. Every 10 s the server sends a **HEARTBEAT** with feed status. A heartbeat shows the connection is alive; data
   age (from `positionTime`) separately shows whether positions are fresh.
6. On disconnect the browser reconnects with an increasing, randomized delay (1 s doubling to 30 s, times 0.5
   to 1.5), subscribes again and gets a fresh SNAPSHOT. Missed messages are not replayed.

## Client to server

```json
{ "type": "SUBSCRIBE", "subId": "s7", "bbox": { "north": 21, "south": 17, "east": 75, "west": 71 }, "zoom": 8.2 }
```

- `subId`: 1 to 64 characters, new for each subscription.
- `bbox`: -90 <= south <= north <= 90, -180 <= west <= east <= 180 (no antimeridian crossing); each span at most
  `limits.maxBboxSpanDeg`.
- `zoom` (optional, 0 to 24): selects the update interval. Without it the client gets every batch.
- At most `limits.maxSubscribesPer10s` SUBSCRIBE messages per 10 s. Messages over 4 KB close the connection
  (1009). After 20 invalid messages the server closes the connection (1008).

## Server to client

**HELLO**
```json
{ "v": 2, "type": "HELLO", "t": 1795875998001,
  "fields": ["icao24","callsign","lat","lon","altitudeBaroFt","onGround","groundSpeedKt","trackDeg",
             "verticalRateFpm","squawk","positionTime","version","source"],
  "sources": [ { "id": "synthetic", "label": "...", "synthetic": true, "attribution": "...", "attributionUrl": null, "usageNote": "..." } ],
  "source": { ...same as sources[0]... },
  "feed": { "status": "OK", ... },
  "freshness": { "liveForMs": 15000, "removeAfterMs": 60000 },
  "limits": { "maxBboxSpanDeg": 60.0, "maxSubscribesPer10s": 30, "maxSnapshotAircraft": 10000 },
  "lod": [ { "belowZoom": 5.0, "updateIntervalMs": 10000 }, { "belowZoom": 7.0, "updateIntervalMs": 3000 } ],
  "heartbeatIntervalMs": 10000, "batchIntervalMs": 1000 }
```

**SNAPSHOT**: replaces everything the client shows.
```json
{ "v": 2, "type": "SNAPSHOT", "t": 1795875998001, "subId": "s7", "seq": 12, "truncated": false,
  "feed": { ... }, "aircraft": [ <aircraft array>, ... ] }
```

**UPDATE**: apply upserts by `icao24` (ignore any with a lower `version` than the one shown), then removes.
```json
{ "v": 2, "type": "UPDATE", "t": 1795875999002, "subId": "s7", "seq": 13,
  "upserts": [ <aircraft array>, ... ],
  "removes": [ { "icao24": "801723", "reason": "stale" }, { "icao24": "8003b1", "reason": "left_viewport" } ] }
```

**HEARTBEAT**: `{ "v": 2, "type": "HEARTBEAT", "t": ..., "feed": { "status": "OK | DELAYED | STARTING", ... } }`

**ERROR**: `{ "v": 2, "type": "ERROR", "t": ..., "code": "BAD_BBOX", "message": "..." }`. Codes: `BAD_JSON`,
`UNKNOWN_TYPE`, `BAD_SUBSCRIPTION`, `BAD_BBOX`, `RATE_LIMITED`.

## Aircraft array

Positions follow HELLO's `fields`:

```json
["801723", "IGO552P", 19.08837, 72.85169, 500, null, 157.2, 267.5, -704, "2425", 1795875998001, 4, 0]
```

| Field | Meaning |
| --- | --- |
| icao24 | 6 lowercase hex characters; a leading `~` marks a non-ICAO address |
| callsign | trimmed, or null |
| lat, lon | degrees, rounded to 5 decimals (about 1 m) |
| altitudeBaroFt | feet, or null (null with onGround true means "ground") |
| onGround | true, false or null (unknown) |
| groundSpeedKt, trackDeg | 1 decimal, or null |
| verticalRateFpm | ft/min, or null |
| squawk | string, or null |
| positionTime | epoch milliseconds when the position was measured |
| version | increases with every visible change of this aircraft |
| source | index into HELLO `sources` (gives the source id and whether it is synthetic) |

Not streamed: registration, aircraft type, source type and receive time. Fetch them with
`GET /api/v1/aircraft/{icao24}` when an aircraft is selected.

Freshness is computed by the client from `positionTime` and the server clock offset (from `t`): LIVE up to
15 s, STALE (faded) up to 60 s; the server removes the aircraft after that.

## Changing the protocol

Clients ignore unknown message fields. Adding an aircraft field means adding it to `fields` (clients map by
name, so order changes are safe). Removing or changing the meaning of a field, or adding a message type older
clients cannot ignore, needs `v: 3`.
